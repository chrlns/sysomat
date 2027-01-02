/*
 * This file is part of Sys-O-Mat.
 *
 * Sys-O-Mat is free software: you can redistribute it and/or modify it
 * under the terms of the European Union Public Licence (EUPL) v1.2.
 * You may obtain a copy of the Licence at
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package pub.source.sysomat.kernel;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

import pub.source.sysomat.machine.MemoryBus;
import pub.source.sysomat.machine.MemoryRangeException;
import pub.source.sysomat.machine.cpu.InterruptHandler;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.TrapFrame;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;

/**
 * The Java page-fault handler (AGENTS.md sections 3.3 and 4.4). It
 * loads swapped pages through the shared {@link FramePool}, evicts a
 * loaded non-pinned page when the pool is full and retries the faulting
 * instruction after the trap returns.
 *
 * <p>Pages are registered per address space ({@code cr3}, virtual page
 * number), while the physical pool and its eviction order are global.
 * Every CR3 value is normalized with {@link Mmu#FRAME_MASK} on entry, so
 * low flag bits never create distinct address-space keys; restored legacy
 * state is normalized as well. The original single-argument registration
 * and inspection methods
 * remain as compatibility helpers for one address space; new code uses
 * the overloads with an explicit {@code cr3}.</p>
 *
 * <p>FIFO is the only Java eviction strategy and preserves the original
 * load order. A guest {@link VictimSelector} takes precedence over it;
 * a failed or invalid guest selection falls back to FIFO and reports the
 * reason. LRU and Clock are intentionally guest SysC exercises. The
 * handler still records logical load/access times and reads A bits to
 * supply the guest selector's {@code loaded_at}, {@code last_access} and
 * {@code accessed} arguments.</p>
 *
 * <p>Pinned pages live outside the pool and are never evicted. Faults
 * the handler cannot serve raise {@link UnservedPageFaultException}.
 * Total and served counters cover faults delivered to this Java handler
 * (a guest IDT handler bypasses them) and are available globally and per
 * cr3; the UI maps cr3 values to process identifiers. TLB listeners
 * record times only for a current-cr3 registration or the documented
 * legacy single-space key, never for a wild access to another address
 * space.</p>
 */
public class PageFaultHandler implements InterruptHandler, Tlb.TlbListener {

    /** The exception vector the handler serves. */
    public static final int PAGE_FAULT_VECTOR = 14;

    /**
     * Receives logical-time access, fault and page-transfer events for
     * live statistics and memory visualizations (tasks T8.3 and #43).
     * Implementations must be cheap and must not throw.
     * Registration changes are safe during a notification; each
     * notification uses a stable listener snapshot. Guest IDT handlers
     * bypass these events.
     */
    public interface StatisticsListener {
        /**
         * A TLB lookup accessed a virtual page in an address space.
         *
         * @param cr3         the page-directory base of the address space
         * @param virtualPage the virtual page number that was accessed
         * @param logicalTime the simulator logical time of the access
         */
        default void onPageAccess(int cr3, int virtualPage, long logicalTime) {
        }

        /**
         * Vector 14 was delivered to this Java handler.
         *
         * @param cr3         the page-directory base of the address space
         * @param virtualPage the virtual page number that caused the fault
         * @param logicalTime the simulator logical time of the fault
         */
        default void onPageFault(int cr3, int virtualPage, long logicalTime) {
        }

        /**
         * A swapped page was loaded into a physical frame successfully.
         *
         * @param cr3         the page-directory base of the address space
         * @param virtualPage the virtual page number that was loaded
         * @param frame       the physical frame base that received the page
         * @param swapSlot    the swap slot the page came from
         * @param logicalTime the simulator logical time of the transfer
         */
        default void onPageIn(int cr3, int virtualPage, int frame,
                int swapSlot, long logicalTime) {
        }

        /**
         * A loaded page was evicted from a physical frame successfully.
         *
         * @param cr3         the page-directory base of the address space
         * @param virtualPage the virtual page number that was evicted
         * @param frame       the physical frame base that was released
         * @param swapSlot    the swap slot now holding the page
         * @param logicalTime the simulator logical time of the transfer
         */
        default void onPageOut(int cr3, int virtualPage, int frame,
                int swapSlot, long logicalTime) {
        }
    }

    private static final int LEGACY_CR3 = 0;

    /** The MMU and this handler use the same page-directory invariant. */
    private static int normalizeCr3(int cr3) {
        return cr3 & Mmu.FRAME_MASK;
    }

    private final MemoryBus ram;
    private final Tlb tlb;
    private final SwapDevice swap;
    private final FramePool pool;
    private final Map<PageKey, PageInfo> pages = new HashMap<>();
    private final ArrayDeque<PageKey> loadedOrder = new ArrayDeque<>();
    private final Map<PageKey, Long> loadTimes = new HashMap<>();
    private final Map<PageKey, Long> accessTimes = new HashMap<>();
    private final Map<Integer, PageKey> frameOwners = new HashMap<>();
    // Issue #103: counters are mutated on the simulation thread but read
    // from the UI thread. Use synchronized maps for cross-thread visibility
    // (java.util.concurrent is forbidden in core for TeaVM compatibility).
    private final Map<Integer, Long> faultCounts =
            Collections.synchronizedMap(new HashMap<>());
    private final Map<Integer, Long> servedFaultCounts =
            Collections.synchronizedMap(new HashMap<>());
    private volatile List<StatisticsListener> statisticsListeners = List.of();
    private volatile UnservedPageFaultException lastUnserved;
    private VictimSelector victimSelector;
    private ReplacementStrategy replacementStrategy = ReplacementStrategy.FIFO;
    private LongSupplier clock = () -> 0L;
    private volatile long totalFaults;
    private volatile long servedFaults;
    private volatile long evictions;
    private volatile String lastVictimFallback;

    /**
     * Creates the handler over the given machine structures; it starts
     * with the FIFO strategy and no victim selector.
     *
     * @param ram  the RAM bus for page tables and page copies; never null
     * @param tlb  the TLB to flush after eviction or an A-bit clear
     * @param swap the swap device; never {@code null}
     * @param pool the frame pool; never {@code null}
     * @throws IllegalArgumentException if an argument is {@code null}
     */
    public PageFaultHandler(MemoryBus ram, Tlb tlb, SwapDevice swap,
            FramePool pool) {
        if (ram == null || tlb == null || swap == null || pool == null) {
            throw new IllegalArgumentException("no argument may be null");
        }
        this.ram = ram;
        this.tlb = tlb;
        this.swap = swap;
        this.pool = pool;
    }

    /**
     * Registers a pinned page in one address space.
     *
     * @param cr3         the page-directory base
     * @param virtualPage the virtual page number
     * @param frame       the physical frame, page aligned
     * @param permissions the leaf permission bits to keep, R/W and U/S
     */
    public void pinPage(int cr3, int virtualPage, int frame, int permissions) {
        if ((frame & 0xFFF) != 0) {
            throw new IllegalArgumentException(
                    "frame must be page aligned: " + frame);
        }
        PageInfo info = new PageInfo();
        info.frame = frame;
        info.pinned = true;
        info.permissions = permissions;
        pages.put(new PageKey(cr3, virtualPage), info);
    }

    /**
     * Registers a pinned page in the legacy single-address-space
     * compatibility form of {@link #pinPage(int, int, int, int)}.
     *
     * @param virtualPage the virtual page number
     * @param frame       the physical frame, page aligned
     * @param permissions the leaf permission bits to keep, R/W and U/S
     */
    public void pinPage(int virtualPage, int frame, int permissions) {
        pinPage(LEGACY_CR3, virtualPage, frame, permissions);
    }

    /**
     * Registers a page that starts in the swap of one address space.
     *
     * @param cr3         the page-directory base
     * @param virtualPage the virtual page number
     * @param swapSlot    the swap slot holding the page's content
     * @param permissions the leaf permission bits to install, R/W and U/S
     */
    public void defineSwappedPage(int cr3, int virtualPage, int swapSlot,
            int permissions) {
        if (swapSlot < 0 || swapSlot >= swap.getSlotCount()) {
            throw new IllegalArgumentException(
                    "swap slot out of range: " + swapSlot);
        }
        PageInfo info = new PageInfo();
        info.frame = -1;
        info.swapSlot = swapSlot;
        info.permissions = permissions;
        pages.put(new PageKey(cr3, virtualPage), info);
    }

    /**
     * Registers a swapped page in the legacy single-address-space
     * compatibility form of {@link #defineSwappedPage(int, int, int, int)}.
     *
     * @param virtualPage the virtual page number
     * @param swapSlot    the swap slot holding the page's content
     * @param permissions the leaf permission bits to install, R/W and U/S
     */
    public void defineSwappedPage(int virtualPage, int swapSlot,
            int permissions) {
        defineSwappedPage(LEGACY_CR3, virtualPage, swapSlot, permissions);
    }

    /**
     * Sets the guest victim selector. A non-null selector takes
     * precedence over Java FIFO.
     *
     * @param selector the selector, or {@code null} for Java FIFO
     */
    public void setVictimSelector(VictimSelector selector) {
        victimSelector = selector;
    }

    /**
     * Returns the active guest victim selector.
     *
     * @return the installed selector, or {@code null} while Java FIFO is
     *         in charge
     */
    public VictimSelector getVictimSelector() {
        return victimSelector;
    }

    /**
     * Selects the Java eviction strategy. FIFO is the only available
     * strategy; the setter remains for API and snapshot compatibility.
     *
     * @param strategy {@link ReplacementStrategy#FIFO}, not {@code null}
     */
    public void setReplacementStrategy(ReplacementStrategy strategy) {
        if (strategy == null) {
            throw new IllegalArgumentException("strategy must not be null");
        }
        replacementStrategy = strategy;
    }

    /**
     * Returns the strategy used for Java eviction.
     *
     * @return {@link ReplacementStrategy#FIFO}
     */
    public ReplacementStrategy getReplacementStrategy() {
        return replacementStrategy;
    }

    /**
     * Sets the logical-time source for load and access times.
     *
     * @param clock the logical time, not {@code null}
     */
    public void setClock(LongSupplier clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    /**
     * Registers a live-statistics listener using an immutable snapshot.
     * Registration may run concurrently with machine execution.
     *
     * @param listener the listener, not {@code null} and not already present
     */
    public synchronized void addStatisticsListener(
            StatisticsListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        List<StatisticsListener> current = statisticsListeners;
        if (current.contains(listener)) {
            throw new IllegalArgumentException("listener already registered");
        }
        List<StatisticsListener> updated = new ArrayList<>(current);
        updated.add(listener);
        statisticsListeners = List.copyOf(updated);
    }

    /**
     * Removes a live-statistics listener using an immutable snapshot.
     * Registration may run concurrently with machine execution.
     *
     * @param listener the listener, which must be registered
     */
    public synchronized void removeStatisticsListener(
            StatisticsListener listener) {
        List<StatisticsListener> current = statisticsListeners;
        if (!current.contains(listener)) {
            throw new IllegalArgumentException("listener not registered");
        }
        List<StatisticsListener> updated = new ArrayList<>(current);
        updated.remove(listener);
        statisticsListeners = List.copyOf(updated);
    }

    /**
     * Records an observed access on a TLB hit.
     *
     * @param virtualPage the virtual page number that was looked up
     */
    @Override
    public void onTlbHit(int virtualPage) {
        recordAccess(virtualPage);
    }

    /**
     * Records an observed access on a TLB miss.
     *
     * @param virtualPage the virtual page number that was looked up
     */
    @Override
    public void onTlbMiss(int virtualPage) {
        recordAccess(virtualPage);
    }

    private void recordAccess(int virtualPage) {
        List<StatisticsListener> listeners = statisticsListeners;
        int cr3 = normalizeCr3(tlb.getCurrentCr3());
        if (!listeners.isEmpty()) {
            long logicalTime = clock.getAsLong();
            for (StatisticsListener listener : listeners) {
                listener.onPageAccess(cr3, virtualPage, logicalTime);
            }
        }
        PageKey key = findPage(cr3, virtualPage);
        if (key == null) {
            // A listener must never attribute another address space's
            // page to the current one or throw into the CPU. Unknown and
            // wild accesses are left for the subsequent page walk/#PF.
            return;
        }
        PageInfo info = pages.get(key);
        if (info != null && !info.pinned && info.frame >= 0) {
            accessTimes.put(key, clock.getAsLong());
        }
    }

    /**
     * Returns the total number of vector-14 faults delivered to this
     * Java handler, whether they were served or not. Guest IDT handlers
     * bypass this counter.
     *
     * @return vector-14 faults delivered to this Java handler, served or
     *         not; guest IDT handlers bypass this counter
     */
    public long getPageFaultCount() {
        return totalFaults;
    }

    /**
     * Returns the fault count of one address space.
     *
     * @param cr3 the address space
     * @return its vector-14 faults delivered to this Java handler
     */
    public long getPageFaultCount(int cr3) {
        return faultCounts.getOrDefault(normalizeCr3(cr3), 0L);
    }

    /**
     * Returns the per-address-space fault counters.
     *
     * @return an immutable snapshot of total faults by cr3
     */
    public Map<Integer, Long> getPageFaultCounts() {
        Map<Integer, Long> normalized = new HashMap<>();
        faultCounts.forEach((cr3, count) -> normalized.merge(
                normalizeCr3(cr3), count, Long::sum));
        return Collections.unmodifiableMap(normalized);
    }

    /**
     * Returns how many faults the handler served successfully.
     *
     * @return the number of page faults the handler served
     */
    public long getServedFaultCount() {
        return servedFaults;
    }

    /**
     * Returns the served fault count of one address space.
     *
     * @param cr3 the address space
     * @return its served fault count
     */
    public long getServedFaultCount(int cr3) {
        return servedFaultCounts.getOrDefault(normalizeCr3(cr3), 0L);
    }

    /**
     * Returns how many pages the handler evicted to make room.
     *
     * @return the number of pages the handler evicted
     */
    public long getEvictionCount() {
        return evictions;
    }

    /**
     * Reads and clears the fallback reason of the last failed guest
     * victim selection.
     *
     * @return the last guest-selector fallback reason; reading clears it
     */
    public synchronized String takeLastVictimFallback() {
        String reason = lastVictimFallback;
        lastVictimFallback = null;
        return reason;
    }

    /**
     * Clears page registrations, frame owners, the guest victim selector and
     * fault counters. Statistics listeners remain registered for a reload.
     */
    public void reset() {
        pages.clear();
        loadedOrder.clear();
        loadTimes.clear();
        accessTimes.clear();
        frameOwners.clear();
        victimSelector = null;
        faultCounts.clear();
        servedFaultCounts.clear();
        totalFaults = 0;
        servedFaults = 0;
        evictions = 0;
        lastUnserved = null;
        lastVictimFallback = null;
    }

    /**
     * Serves a vector-14 fault by loading the page from the swap device
     * into a pool frame, evicting a loaded page first when the pool is
     * full. A fault the handler cannot serve raises
     * {@link UnservedPageFaultException}.
     *
     * @param vector     the delivered vector; must be 14
     * @param frame      the trap frame of the fault
     * @param registers  the live register file, including {@code cr2} and
     *                   {@code cr3}
     * @throws IllegalArgumentException if the vector is not 14
     * @throws UnservedPageFaultException if the fault cannot be served
     */
    @Override
    public void handle(int vector, TrapFrame frame, Registers registers) {
        if (vector != PAGE_FAULT_VECTOR) {
            throw new IllegalArgumentException(
                    "page fault handler serves vector " + PAGE_FAULT_VECTOR
                            + ", not " + vector);
        }
        handleFault(frame.getErrorCode(), registers);
    }

    /**
     * Serves a fault detected by Java kernel setup code without building a
     * CPU trap frame. The caller has already written {@code cr2} and supplies
     * the error code. This path deliberately bypasses IDT/guest dispatch; it
     * is used for the upcall-setup contract documented in {@code upcalls.md}.
     *
     * @param errorCode the #PF error code of the detected access
     * @param registers the live register file, including {@code cr2} and
     *                  {@code cr3}
     * @throws UnservedPageFaultException if the fault cannot be served
     */
    void handleKernelFault(int errorCode, Registers registers) {
        handleFault(errorCode, registers);
    }

    private void handleFault(int errorCode, Registers registers) {
        int cr3 = normalizeCr3(registers.getCr3());
        totalFaults++;
        faultCounts.merge(cr3, 1L, Long::sum);
        int faultAddress = registers.getCr2();
        int virtualPage = faultAddress >>> 12;
        List<StatisticsListener> listeners = statisticsListeners;
        if (!listeners.isEmpty()) {
            long logicalTime = clock.getAsLong();
            for (StatisticsListener listener : listeners) {
                listener.onPageFault(cr3, virtualPage, logicalTime);
            }
        }
        PageKey key = new PageKey(cr3, virtualPage);
        PageInfo info = pages.get(key);
        if (info == null && cr3 != LEGACY_CR3) {
            PageKey legacy = new PageKey(LEGACY_CR3, virtualPage);
            info = pages.get(legacy);
            if (info != null) {
                migrateLegacyKey(legacy, key);
            }
        }
        if (info == null) {
            unserved(UnservedPageFaultException.Cause.PAGE_NOT_KNOWN,
                    faultAddress, errorCode);
            return;
        }
        if (info.pinned || info.frame >= 0) {
            // A present leaf means this is a protection violation (e.g.
            // ring-3 write to a read-only loaded page), not a state
            // inconsistency. Read the leaf first to classify correctly
            // (issue #196).
            UnservedPageFaultException.Cause cause = leafPresent(key)
                    ? UnservedPageFaultException.Cause.PROTECTION_VIOLATION
                    : UnservedPageFaultException.Cause.STATE_INCONSISTENT;
            unserved(cause, faultAddress, errorCode);
            return;
        }
        serve(key, info, faultAddress, errorCode);
    }

    private void migrateLegacyKey(PageKey legacy, PageKey exact) {
        PageInfo info = pages.remove(legacy);
        pages.put(exact, info);
        if (loadedOrder.remove(legacy)) {
            loadedOrder.addLast(exact);
        }
        Long loadedAt = loadTimes.remove(legacy);
        if (loadedAt != null) {
            loadTimes.put(exact, loadedAt);
        }
        Long accessedAt = accessTimes.remove(legacy);
        if (accessedAt != null) {
            accessTimes.put(exact, accessedAt);
        }
        int frame = info.frame;
        if (frame >= 0 && legacy.equals(frameOwners.get(frame))) {
            frameOwners.put(frame, exact);
        }
    }

    /**
     * Returns the most recent fault the handler could not serve.
     *
     * @return the last fault the handler could not serve, or {@code null}
     */
    public UnservedPageFaultException getLastUnservedFault() {
        return lastUnserved;
    }

    /**
     * Looks up the frame of a registered page.
     *
     * @param cr3         the page-directory base
     * @param virtualPage the virtual page number
     * @return the frame, {@code -1} while swapped, {@code -2} when unknown
     */
    public int getFrameOf(int cr3, int virtualPage) {
        PageKey key = findPage(cr3, virtualPage);
        PageInfo info = key == null ? null : pages.get(key);
        return info == null ? -2 : info.frame;
    }

    /**
     * Looks up the frame of a registered page in the legacy
     * single-address-space compatibility form of
     * {@link #getFrameOf(int, int)}. Ambiguous multiple address spaces
     * are rejected instead of returning a random process's frame.
     *
     * @param virtualPage the virtual page number
     * @return the frame, {@code -1} while swapped, {@code -2} when unknown
     * @throws IllegalStateException if the page exists in multiple address
     *         spaces
     */
    public int getFrameOf(int virtualPage) {
        PageKey key = findUniqueKey(virtualPage);
        PageInfo info = key == null ? null : pages.get(key);
        return info == null ? -2 : info.frame;
    }

    /**
     * Checks whether a registered page currently occupies a frame.
     *
     * @param cr3         the address space
     * @param virtualPage the virtual page number
     * @return whether the page is loaded into a frame
     */
    public boolean isLoaded(int cr3, int virtualPage) {
        return getFrameOf(cr3, virtualPage) >= 0;
    }

    /**
     * Checks whether a registered page currently occupies a frame in
     * the legacy single-address-space compatibility form of
     * {@link #isLoaded(int, int)}.
     *
     * @param virtualPage the virtual page number
     * @return whether the page is loaded into a frame
     * @throws IllegalStateException if the page exists in multiple address
     *         spaces
     */
    public boolean isLoaded(int virtualPage) {
        return getFrameOf(virtualPage) >= 0;
    }

    private void serve(PageKey key, PageInfo info, int faultAddress,
            int errorCode) {
        int virtualPage = key.virtualPage;
        int leafAddress;
        int leaf;
        try {
            int directory = ram.readWord(directoryAddress(key.cr3, virtualPage));
            if ((directory & Mmu.ENTRY_PRESENT) == 0) {
                unserved(UnservedPageFaultException.Cause.DIRECTORY_NOT_PRESENT,
                        faultAddress, errorCode);
                return;
            }
            int table = directory & Mmu.FRAME_MASK;
            leafAddress = table + (virtualPage & 0x3FF) * 4;
            leaf = ram.readWord(leafAddress);
        } catch (MemoryRangeException e) {
            unserved(UnservedPageFaultException.Cause.DIRECTORY_NOT_PRESENT,
                    faultAddress, errorCode);
            return;
        }
        if ((leaf & Mmu.ENTRY_PRESENT) != 0) {
            unserved(UnservedPageFaultException.Cause.PROTECTION_VIOLATION,
                    faultAddress, errorCode);
            return;
        }
        if ((leaf & Mmu.ENTRY_SWAPPED) == 0) {
            unserved(UnservedPageFaultException.Cause.PAGE_NOT_MAPPED,
                    faultAddress, errorCode);
            return;
        }
        int slot = (leaf >>> 12) & 0xFFFFF;
        int targetFrame = pool.acquire();
        boolean evicted = false;
        if (targetFrame < 0) {
            targetFrame = evict(faultAddress, errorCode);
            if (targetFrame < 0) {
                unserved(UnservedPageFaultException.Cause.NO_FREE_FRAMES,
                        faultAddress, errorCode);
                return;
            }
            evicted = true;
        }
        int status = swap.pageIn(slot, targetFrame);
        if (status != SwapDevice.STATUS_OK) {
            unserved(UnservedPageFaultException.Cause.SWAP_FAILURE,
                    faultAddress, errorCode);
            return;
        }
        int newLeaf = (targetFrame & Mmu.FRAME_MASK)
                | Mmu.ENTRY_PRESENT | Mmu.ENTRY_ACCESSED
                | (info.permissions & (Mmu.ENTRY_RW | Mmu.ENTRY_US));
        ram.writeWord(leafAddress, newLeaf);
        info.frame = targetFrame;
        frameOwners.put(targetFrame, key);
        loadedOrder.addLast(key);
        long now = clock.getAsLong();
        loadTimes.put(key, now);
        accessTimes.put(key, now);
        servedFaults++;
        servedFaultCounts.merge(key.cr3, 1L, Long::sum);
        if (evicted) {
            tlb.flush();
        }
        notifyPageIn(key, targetFrame, slot, now);
    }

    /** Reports a completed page-in after the handler state is consistent. */
    private void notifyPageIn(PageKey key, int frame, int swapSlot,
            long logicalTime) {
        for (StatisticsListener listener : statisticsListeners) {
            listener.onPageIn(key.cr3, key.virtualPage, frame, swapSlot,
                    logicalTime);
        }
    }

    /** Reports a completed page-out after the handler state is consistent. */
    private void notifyPageOut(PageKey key, int frame, int swapSlot,
            long logicalTime) {
        for (StatisticsListener listener : statisticsListeners) {
            listener.onPageOut(key.cr3, key.virtualPage, frame, swapSlot,
                    logicalTime);
        }
    }

    /** Evicts through the guest selector or the FIFO fallback. */
    private int evict(int faultAddress, int errorCode) {
        List<PageKey> candidates = collectCandidates();
        if (candidates.isEmpty()) {
            return -1;
        }
        int chosen = selectVictim(candidates);
        // Try all candidates with wrap-around starting at the chosen
        // index (issue #161). Remove from loadedOrder only after
        // evictPage succeeds, so a failed eviction does not leak the
        // frame out of the FIFO order.
        for (int k = 0; k < candidates.size(); k++) {
            int i = (chosen + k) % candidates.size();
            PageKey victim = candidates.get(i);
            int freed = evictPage(victim, faultAddress, errorCode);
            if (freed >= 0) {
                loadedOrder.remove(victim);
                return pool.acquire();
            }
        }
        return -1;
    }

    private int selectVictim(List<PageKey> candidates) {
        if (victimSelector == null) {
            return 0;
        }
        int n = candidates.size();
        int[] page = new int[n];
        int[] loadedAt = new int[n];
        int[] lastAccess = new int[n];
        int[] accessed = new int[n];
        for (int i = 0; i < n; i++) {
            PageKey key = candidates.get(i);
            page[i] = key.virtualPage;
            loadedAt[i] = loadTimes.getOrDefault(key, 0L).intValue();
            lastAccess[i] = (int) accessTime(key);
            accessed[i] = readAccessedBit(key);
        }
        int index;
        try {
            index = victimSelector.select(n, page, loadedAt, lastAccess, accessed);
        } catch (VictimSelectorException e) {
            lastVictimFallback = e.getMessage();
            return 0;
        }
        if (index < 0 || index >= n) {
            lastVictimFallback = "invalid page_victim result: " + index;
            return 0;
        }
        return index;
    }

    private long accessTime(PageKey key) {
        return accessTimes.getOrDefault(key, loadTimes.getOrDefault(key, 0L));
    }

    private List<PageKey> collectCandidates() {
        List<PageKey> candidates = new ArrayList<>();
        loadedOrder.removeIf(key -> {
            PageInfo info = pages.get(key);
            return info == null || info.pinned || info.frame < 0;
        });
        candidates.addAll(loadedOrder);
        return candidates;
    }

    private int readAccessedBit(PageKey key) {
        try {
            int directory = ram.readWord(directoryAddress(key.cr3, key.virtualPage));
            if ((directory & Mmu.ENTRY_PRESENT) == 0) {
                return 0;
            }
            int leaf = ram.readWord((directory & Mmu.FRAME_MASK)
                    + (key.virtualPage & 0x3FF) * 4);
            return (leaf & Mmu.ENTRY_ACCESSED) != 0 ? 1 : 0;
        } catch (MemoryRangeException e) {
            return 0;
        }
    }

    private int evictPage(PageKey key, int faultAddress, int errorCode) {
        PageInfo victim = pages.get(key);
        if (victim == null || victim.pinned || victim.frame < 0) {
            return -1;
        }
        int victimLeafAddress;
        int victimLeaf;
        try {
            int directory = ram.readWord(directoryAddress(key.cr3, key.virtualPage));
            if ((directory & Mmu.ENTRY_PRESENT) == 0) {
                return -1;
            }
            victimLeafAddress = (directory & Mmu.FRAME_MASK)
                    + (key.virtualPage & 0x3FF) * 4;
            victimLeaf = ram.readWord(victimLeafAddress);
        } catch (MemoryRangeException e) {
            return -1;
        }
        if ((victimLeaf & Mmu.ENTRY_DIRTY) != 0) {
            int status = swap.pageOut(victim.swapSlot, victim.frame);
            if (status != SwapDevice.STATUS_OK) {
                unserved(UnservedPageFaultException.Cause.SWAP_FAILURE,
                        faultAddress, errorCode);
                return -1;
            }
        }
        int swappedLeaf = (victim.swapSlot << 12) | Mmu.ENTRY_SWAPPED
                | (victimLeaf & (Mmu.ENTRY_RW | Mmu.ENTRY_US));
        ram.writeWord(victimLeafAddress, swappedLeaf);
        pool.release(victim.frame);
        frameOwners.remove(victim.frame);
        int freed = victim.frame;
        victim.frame = -1;
        loadTimes.remove(key);
        accessTimes.remove(key);
        evictions++;
        notifyPageOut(key, freed, victim.swapSlot, clock.getAsLong());
        return freed;
    }

    private PageKey findPage(int cr3, int virtualPage) {
        PageKey exact = new PageKey(cr3, virtualPage);
        if (pages.containsKey(exact)) {
            return exact;
        }
        PageKey legacy = new PageKey(LEGACY_CR3, virtualPage);
        return pages.containsKey(legacy) ? legacy : null;
    }

    private PageKey findUniqueKey(int virtualPage) {
        PageKey found = null;
        for (PageKey key : pages.keySet()) {
            if (key.virtualPage == virtualPage) {
                if (found != null) {
                    throw new IllegalStateException(
                            "virtual page exists in multiple address spaces; "
                                    + "use the cr3 overload: " + virtualPage);
                }
                found = key;
            }
        }
        return found;
    }

    private void unserved(UnservedPageFaultException.Cause cause,
            int faultAddress, int errorCode) {
        lastUnserved = new UnservedPageFaultException(cause, faultAddress, errorCode);
        throw lastUnserved;
    }

    private int directoryAddress(int cr3, int virtualPage) {
        return normalizeCr3(cr3) + ((virtualPage >>> 10) & 0x3FF) * 4;
    }

    /**
     * Reads the page-table leaf for a virtual page and returns whether
     * the present bit is set. Returns {@code false} on any read error
     * (treated as not present by the caller's classification).
     */
    private boolean leafPresent(PageKey key) {
        try {
            int directory = ram.readWord(directoryAddress(key.cr3, key.virtualPage));
            if ((directory & Mmu.ENTRY_PRESENT) == 0) {
                return false;
            }
            int table = directory & Mmu.FRAME_MASK;
            int leafAddress = table + (key.virtualPage & 0x3FF) * 4;
            int leaf = ram.readWord(leafAddress);
            return (leaf & Mmu.ENTRY_PRESENT) != 0;
        } catch (MemoryRangeException e) {
            return false;
        }
    }

    /**
     * Saves the Java handler's bookkeeping for a session snapshot. Guest
     * victim selectors are deliberately not reconstructed here; the containing
     * session snapshot or the UI module records reattach them because their
     * upcall gateway belongs to the kernel.
     *
     * @return the serialized handler state
     */
    public byte[] saveState() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(0x50465331);
            out.writeInt(1);
            out.writeInt(pages.size());
            for (Map.Entry<PageKey, PageInfo> entry : pages.entrySet()) {
                writeKey(out, entry.getKey());
                PageInfo info = entry.getValue();
                out.writeInt(info.frame);
                out.writeInt(info.swapSlot);
                out.writeInt(info.permissions);
                out.writeBoolean(info.pinned);
            }
            out.writeInt(loadedOrder.size());
            for (PageKey key : loadedOrder) {
                writeKey(out, key);
            }
            writeLongMap(out, loadTimes);
            writeLongMap(out, accessTimes);
            out.writeInt(frameOwners.size());
            for (Map.Entry<Integer, PageKey> entry : frameOwners.entrySet()) {
                out.writeInt(entry.getKey());
                writeKey(out, entry.getValue());
            }
            writeLongIntMap(out, faultCounts);
            writeLongIntMap(out, servedFaultCounts);
            out.writeBoolean(lastUnserved != null);
            if (lastUnserved != null) {
                out.writeInt(lastUnserved.getReason().ordinal());
                out.writeInt(lastUnserved.getFaultAddress());
                out.writeInt(lastUnserved.getErrorCode());
            }
            out.writeUTF(replacementStrategy.name());
            out.writeLong(totalFaults);
            out.writeLong(servedFaults);
            out.writeLong(evictions);
            // Version 1 reserved this integer for the legacy Clock hand.
            out.writeInt(0);
            out.writeBoolean(lastVictimFallback != null);
            if (lastVictimFallback != null) {
                out.writeUTF(lastVictimFallback);
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("page-fault state serialization failed", e);
        }
    }

    /**
     * Restores handler bookkeeping saved by {@link #saveState()}. The pool
     * state must be restored as well. The current guest victim selector is
     * cleared; the containing snapshot or the UI restores it from the
     * session's module entry. Legacy LRU/Clock strategy names migrate to
     * FIFO and the legacy Clock-hand field is ignored.
     *
     * @param data serialized state, not {@code null}
     */
    public void restoreState(byte[] data) {
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }
        try {
            DataInputStream in = new DataInputStream(
                    new ByteArrayInputStream(data));
            if (in.readInt() != 0x50465331 || in.readInt() != 1) {
                throw new IllegalArgumentException("unknown page-fault state");
            }
            Map<PageKey, PageInfo> restoredPages = new HashMap<>();
            int pageCount = readCount(in, 21);
            for (int i = 0; i < pageCount; i++) {
                PageKey key = readKey(in);
                PageInfo info = new PageInfo();
                info.frame = in.readInt();
                info.swapSlot = in.readInt();
                info.permissions = in.readInt();
                info.pinned = in.readBoolean();
                // Issue #194: validate restored frame/swapSlot semantically.
                // frame must be -1 (swapped) or a non-negative page-aligned
                // address; swapSlot must be -1 (not swapped) or within the
                // swap device slot range.
                if (info.frame < -1 || (info.frame >= 0
                        && (info.frame & Mmu.OFFSET_MASK) != 0)) {
                    throw new IllegalArgumentException(
                            "invalid restored frame: " + info.frame);
                }
                if (info.swapSlot < -1
                        || info.swapSlot >= swap.getSlotCount()) {
                    throw new IllegalArgumentException(
                            "invalid restored swap slot: " + info.swapSlot);
                }
                restoredPages.put(key, info);
            }
            ArrayDeque<PageKey> restoredOrder = new ArrayDeque<>();
            int orderCount = readCount(in, 8);
            for (int i = 0; i < orderCount; i++) {
                restoredOrder.addLast(readKey(in));
            }
            Map<PageKey, Long> restoredLoadTimes = readLongKeyMap(in);
            Map<PageKey, Long> restoredAccessTimes = readLongKeyMap(in);
            Map<Integer, PageKey> restoredOwners = new HashMap<>();
            int ownerCount = readCount(in, 12);
            for (int i = 0; i < ownerCount; i++) {
                restoredOwners.put(in.readInt(), readKey(in));
            }
            Map<Integer, Long> restoredFaults = readLongIntMap(in);
            Map<Integer, Long> restoredServed = readLongIntMap(in);
            UnservedPageFaultException restoredLast = null;
            if (in.readBoolean()) {
                int cause = in.readInt();
                UnservedPageFaultException.Cause[] causes =
                        UnservedPageFaultException.Cause.values();
                if (cause < 0 || cause >= causes.length) {
                    throw new IllegalArgumentException("invalid fault cause");
                }
                restoredLast = new UnservedPageFaultException(causes[cause],
                        in.readInt(), in.readInt());
            }
            ReplacementStrategy restoredStrategy = readReplacementStrategy(in);
            long restoredTotal = in.readLong();
            long restoredServedTotal = in.readLong();
            long restoredEvictions = in.readLong();
            // Version 1 stored the legacy Clock hand here; FIFO ignores it.
            in.readInt();
            String restoredFallback = in.readBoolean() ? readUtf(in) : null;

            pages.clear();
            pages.putAll(restoredPages);
            loadedOrder.clear();
            loadedOrder.addAll(restoredOrder);
            loadTimes.clear();
            loadTimes.putAll(restoredLoadTimes);
            accessTimes.clear();
            accessTimes.putAll(restoredAccessTimes);
            frameOwners.clear();
            frameOwners.putAll(restoredOwners);
            faultCounts.clear();
            restoredFaults.forEach((cr3, count) -> faultCounts.merge(
                    normalizeCr3(cr3), count, Long::sum));
            servedFaultCounts.clear();
            restoredServed.forEach((cr3, count) -> servedFaultCounts.merge(
                    normalizeCr3(cr3), count, Long::sum));
            lastUnserved = restoredLast;
            replacementStrategy = restoredStrategy;
            totalFaults = restoredTotal;
            servedFaults = restoredServedTotal;
            evictions = restoredEvictions;
            lastVictimFallback = restoredFallback;
            victimSelector = null;
        } catch (IOException e) {
            throw new IllegalArgumentException("truncated page-fault state", e);
        }
    }

    private static void writeKey(DataOutputStream out, PageKey key)
            throws IOException {
        out.writeInt(key.cr3);
        out.writeInt(key.virtualPage);
    }

    private static PageKey readKey(DataInputStream in) throws IOException {
        return new PageKey(in.readInt(), in.readInt());
    }

    /**
     * Reads a current or legacy strategy name. LRU and Clock snapshots
     * remain readable but migrate to the only supported Java strategy.
     */
    private static ReplacementStrategy readReplacementStrategy(
            DataInputStream in) throws IOException {
        String name = readUtf(in);
        if (name.equals(ReplacementStrategy.FIFO.name())
                || name.equals("LRU") || name.equals("CLOCK")) {
            return ReplacementStrategy.FIFO;
        }
        throw new IllegalArgumentException(
                "unknown replacement strategy: " + name);
    }

    /** Checks a nested UTF length before readUTF allocates its buffer. */
    private static String readUtf(DataInputStream in) throws IOException {
        if (in.available() < 2) {
            throw new IOException("truncated UTF length");
        }
        in.mark(2);
        int length = in.readUnsignedShort();
        in.reset();
        if (length + 2 > in.available()) {
            throw new IllegalArgumentException("implausible UTF length");
        }
        return in.readUTF();
    }

    private static int readCount(DataInputStream in, int minimumEntryBytes)
            throws IOException {
        int count = in.readInt();
        if (minimumEntryBytes < 1 || count < 0 || count > 1_000_000
                || count > in.available() / minimumEntryBytes) {
            throw new IllegalArgumentException("implausible state count");
        }
        return count;
    }

    private static void writeLongMap(DataOutputStream out,
            Map<PageKey, Long> values) throws IOException {
        out.writeInt(values.size());
        for (Map.Entry<PageKey, Long> entry : values.entrySet()) {
            writeKey(out, entry.getKey());
            out.writeLong(entry.getValue());
        }
    }

    private static Map<PageKey, Long> readLongKeyMap(DataInputStream in)
            throws IOException {
        Map<PageKey, Long> result = new HashMap<>();
        int count = readCount(in, 16);
        for (int i = 0; i < count; i++) {
            result.put(readKey(in), in.readLong());
        }
        return result;
    }

    private static void writeLongIntMap(DataOutputStream out,
            Map<Integer, Long> values) throws IOException {
        out.writeInt(values.size());
        for (Map.Entry<Integer, Long> entry : values.entrySet()) {
            out.writeInt(entry.getKey());
            out.writeLong(entry.getValue());
        }
    }

    private static Map<Integer, Long> readLongIntMap(DataInputStream in)
            throws IOException {
        Map<Integer, Long> result = new HashMap<>();
        int count = readCount(in, 12);
        for (int i = 0; i < count; i++) {
            result.put(in.readInt(), in.readLong());
        }
        return result;
    }

    private static final class PageKey {
        private final int cr3;
        private final int virtualPage;

        private PageKey(int cr3, int virtualPage) {
            this.cr3 = normalizeCr3(cr3);
            this.virtualPage = virtualPage;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof PageKey)) {
                return false;
            }
            PageKey key = (PageKey) other;
            return cr3 == key.cr3 && virtualPage == key.virtualPage;
        }

        @Override
        public int hashCode() {
            return Objects.hash(cr3, virtualPage);
        }
    }

    private static final class PageInfo {
        private int frame = -1;
        private int swapSlot = -1;
        private int permissions;
        private boolean pinned;
    }
}
