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
package pub.source.sysomat.ui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.mmu.Mmu;

/**
 * Headless model of the physical-page-frame map in the memory laboratory.
 * One refresh walks the current page tables without translating through the
 * MMU, so observing the map does not set A/D bits, fill the TLB or cause
 * page faults. Shared kernel tables are walked once; private tables are
 * walked per process and retain their PID and CR3 ownership.
 *
 * <p>The kernel direct map is reported separately from resident mappings.
 * It aliases every RAM frame by design and therefore must not make every
 * frame look allocated. A frame is {@link FrameState#LOADED} when a
 * non-direct-map present leaf points to it, {@link FrameState#FREE} when
 * the loader/pool considers it unused, and {@link FrameState#RESERVED}
 * for allocated infrastructure or an allocated pool frame without a
 * current non-direct-map leaf.</p>
 *
 * <p>Page transfers are recorded in logical time. The Java page-fault
 * handler supplies exact page-in/page-out callbacks; in addition,
 * differences between successive locked snapshots expose mapping changes
 * made by guest handlers. Changes within one unobserved run batch can thus
 * be coalesced for guest handlers, but never use wall-clock time.</p>
 */
public final class PageFrameMapModel
        implements PageFaultHandler.StatisticsListener {

    /** Maximum number of transfer markers retained for the view. */
    public static final int MAX_RECENT_TRANSITIONS = 256;

    private Loader loader;
    private boolean listening;
    private Capture previous;
    private Snapshot snapshot;
    private long refreshCount;
    private final ArrayDeque<Transition> recentTransitions =
            new ArrayDeque<>();
    private final List<PendingTransition> pendingTransitions =
            new ArrayList<>();

    /**
     * Creates a model and captures the initial machine state.
     *
     * @param loader the machine to inspect, not {@code null}
     */
    public PageFrameMapModel(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        this.loader = loader;
        attach();
        refresh();
    }

    /**
     * Binds a different machine and clears all observed transfer history.
     *
     * @param newLoader the new machine, not {@code null}
     */
    public synchronized void setLoader(Loader newLoader) {
        if (newLoader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        detach();
        loader = newLoader;
        previous = null;
        snapshot = null;
        recentTransitions.clear();
        pendingTransitions.clear();
        attach();
        refresh();
    }

    private void attach() {
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler != null) {
            handler.addStatisticsListener(this);
            listening = true;
        }
    }

    private void detach() {
        if (listening) {
            PageFaultHandler handler = loader.getPageFaultHandler();
            if (handler != null) {
                handler.removeStatisticsListener(this);
            }
            listening = false;
        }
    }

    /**
     * Records an exact Java-handler page-in notification.
     *
     * @param cr3         the page-directory base of the address space
     * @param virtualPage the virtual page number that was loaded
     * @param frame       the physical frame base that received the page
     * @param swapSlot    the swap slot the page came from
     * @param logicalTime the simulator logical time of the transfer
     */
    @Override
    public synchronized void onPageIn(int cr3, int virtualPage, int frame,
            int swapSlot, long logicalTime) {
        pendingTransitions.add(new PendingTransition(Transition.Kind.PAGE_IN,
                cr3, virtualPage, frame, swapSlot, logicalTime));
    }

    /**
     * Records an exact Java-handler page-out notification.
     *
     * @param cr3         the page-directory base of the address space
     * @param virtualPage the virtual page number that was evicted
     * @param frame       the physical frame base that was released
     * @param swapSlot    the swap slot now holding the page
     * @param logicalTime the simulator logical time of the transfer
     */
    @Override
    public synchronized void onPageOut(int cr3, int virtualPage, int frame,
            int swapSlot, long logicalTime) {
        pendingTransitions.add(new PendingTransition(Transition.Kind.PAGE_OUT,
                cr3, virtualPage, frame, swapSlot, logicalTime));
    }

    /**
     * Captures a fresh consistent map and publishes transfer markers.
     * The caller holds the machine controller's read lock.
     */
    public synchronized void refresh() {
        long logicalTime = loader.getCpu().getLogicalTime();
        Capture current = capture(loader);
        List<Transition> exact = new ArrayList<>();
        for (PendingTransition pending : pendingTransitions) {
            exact.add(new Transition(pending.kind,
                    pidForCr3(loader, pending.cr3), pending.cr3,
                    pending.virtualPage << 12, pending.frame,
                    pending.swapSlot, pending.logicalTime));
        }
        pendingTransitions.clear();
        List<Transition> latest = new ArrayList<>(exact);
        if (previous != null) {
            for (Transition observed : observeTransitions(previous, current,
                    logicalTime)) {
                // Exact callbacks and snapshot observation can describe the
                // same transfer with different observation timestamps. Keep
                // the exact marker, but retain repeated real callbacks.
                boolean alreadyReported = false;
                for (Transition reported : exact) {
                    if (sameTransfer(reported, observed)) {
                        alreadyReported = true;
                        break;
                    }
                }
                if (!alreadyReported) {
                    latest.add(observed);
                }
            }
        }
        for (Transition transition : latest) {
            recentTransitions.addLast(transition);
            while (recentTransitions.size() > MAX_RECENT_TRANSITIONS) {
                recentTransitions.removeFirst();
            }
        }
        snapshot = new Snapshot(current, latest,
                List.copyOf(recentTransitions), logicalTime);
        previous = current;
        refreshCount++;
    }

    /**
     * Returns the last published immutable snapshot.
     *
     * @return the current map snapshot
     */
    public synchronized Snapshot getSnapshot() {
        return snapshot;
    }

    /**
     * Counts snapshot captures, including the initial one.
     *
     * @return the number of refreshes
     */
    public synchronized long getRefreshCount() {
        return refreshCount;
    }

    private static int pidForCr3(Loader loader, int cr3) {
        int normalized = cr3 & Mmu.FRAME_MASK;
        for (Process process : loader.getKernel().getTable().getAll()) {
            if ((process.getContext().getCr3() & Mmu.FRAME_MASK)
                    == normalized) {
                return process.getPid();
            }
        }
        return 0;
    }

    private static List<Transition> observeTransitions(Capture previous,
            Capture current, long logicalTime) {
        List<Transition> result = new ArrayList<>();
        for (Map.Entry<PageKey, Integer> entry
                : current.residentFrames.entrySet()) {
            PageKey key = entry.getKey();
            Integer oldSlot = previous.swappedSlots.get(key);
            if (oldSlot != null
                    && !previous.residentFrames.containsKey(key)) {
                result.add(new Transition(Transition.Kind.PAGE_IN,
                        key.pid, key.cr3, key.virtualAddress,
                        entry.getValue(), oldSlot, logicalTime));
            }
        }
        for (Map.Entry<PageKey, Integer> entry
                : current.swappedSlots.entrySet()) {
            PageKey key = entry.getKey();
            Integer oldFrame = previous.residentFrames.get(key);
            if (oldFrame != null) {
                result.add(new Transition(Transition.Kind.PAGE_OUT,
                        key.pid, key.cr3, key.virtualAddress,
                        oldFrame, entry.getValue(), logicalTime));
            }
        }
        return result;
    }

    private static boolean sameTransfer(Transition first,
            Transition second) {
        return first.getKind() == second.getKind()
                && first.getPid() == second.getPid()
                && first.getCr3() == second.getCr3()
                && first.getVirtualAddress() == second.getVirtualAddress()
                && first.getFrameAddress() == second.getFrameAddress()
                && first.getSwapSlot() == second.getSwapSlot();
    }

    private static Capture capture(Loader loader) {
        int ramSize = loader.getRamSize();
        int frameCount = (ramSize + Mmu.PAGE_SIZE - 1) / Mmu.PAGE_SIZE;
        Map<Integer, List<MappingRow>> mappings = new HashMap<>();
        boolean[] directMap = new boolean[frameCount];
        TreeMap<PageKey, Integer> residentFrames = new TreeMap<>();
        TreeMap<PageKey, Integer> swappedSlots = new TreeMap<>();
        Map<Integer, Integer> sharedTables =
                new TreeMap<>(loader.getSharedTablesCopy());

        // Machine-wide tables have the same virtual meaning in every
        // address space. Walk them once with the shared-owner sentinel.
        for (Map.Entry<Integer, Integer> entry : sharedTables.entrySet()) {
            scanTable(loader.getMemory(), entry.getKey(), entry.getValue(),
                    0, 0, true, ramSize, mappings, directMap,
                    residentFrames, swappedSlots);
        }

        for (Process process : loader.getKernel().getTable().getAll()) {
            int pid = process.getPid();
            int cr3 = process.getContext().getCr3() & Mmu.FRAME_MASK;
            for (int directory = 0; directory < 1024; directory++) {
                int directoryEntry = readWord(loader.getMemory(),
                        cr3 + directory * 4);
                if ((directoryEntry & Mmu.ENTRY_PRESENT) == 0) {
                    continue;
                }
                int table = directoryEntry & Mmu.FRAME_MASK;
                Integer sharedTable = sharedTables.get(directory);
                if (sharedTable != null
                        && (sharedTable & Mmu.FRAME_MASK) == table) {
                    continue;
                }
                scanTable(loader.getMemory(), directory, table,
                        pid, cr3, false, ramSize, mappings, directMap,
                        residentFrames, swappedSlots);
            }
        }

        FramePool pool = loader.getFramePool();
        Set<Integer> poolFree = pool == null
                ? Set.of() : new HashSet<>(pool.getFreeFrames());
        int allocatorNext = loader.getAllocatorNext();
        List<FrameRow> frames = new ArrayList<>(frameCount);
        for (int index = 0; index < frameCount; index++) {
            int address = index * Mmu.PAGE_SIZE;
            List<MappingRow> frameMappings = mappings.getOrDefault(
                    index, List.of());
            boolean poolFrame = pool != null && pool.isPoolFrame(address);
            FrameState state;
            if (!frameMappings.isEmpty()) {
                state = FrameState.LOADED;
            } else if (poolFrame) {
                state = poolFree.contains(address)
                        ? FrameState.FREE : FrameState.RESERVED;
            } else {
                state = address < allocatorNext
                        ? FrameState.RESERVED : FrameState.FREE;
            }
            frames.add(new FrameRow(index, address, state,
                    directMap[index], poolFrame, frameMappings));
        }
        return new Capture(frames, swappedSlots, residentFrames);
    }

    private static void scanTable(PhysicalMemory memory, int directory,
            int tableBase, int pid, int cr3, boolean shared, int ramSize,
            Map<Integer, List<MappingRow>> mappings, boolean[] directMap,
            TreeMap<PageKey, Integer> residentFrames,
            TreeMap<PageKey, Integer> swappedSlots) {
        for (int table = 0; table < 1024; table++) {
            int leaf = readWord(memory, tableBase + table * 4);
            int virtualAddress = (directory << 22) | (table << 12);
            PageKey key = new PageKey(pid, cr3, virtualAddress);
            if ((leaf & Mmu.ENTRY_PRESENT) != 0) {
                int frame = leaf & Mmu.FRAME_MASK;
                if (frame < 0 || frame >= ramSize) {
                    // MMIO and other non-RAM mappings have no physical
                    // RAM rectangle in this view.
                    continue;
                }
                int frameIndex = frame / Mmu.PAGE_SIZE;
                if (isDirectMap(virtualAddress, ramSize)) {
                    directMap[frameIndex] = true;
                    continue;
                }
                mappings.computeIfAbsent(frameIndex,
                        ignored -> new ArrayList<>()).add(
                                new MappingRow(pid, cr3, virtualAddress,
                                        shared));
                residentFrames.put(key, frame);
            } else if ((leaf & Mmu.ENTRY_SWAPPED) != 0) {
                swappedSlots.put(key, (leaf >>> 12) & 0xFFFFF);
            }
        }
    }

    private static boolean isDirectMap(int virtualAddress, int ramSize) {
        long address = Integer.toUnsignedLong(virtualAddress);
        long base = Integer.toUnsignedLong(Loader.KERNEL_MAP_VA);
        return address >= base && address < base + ramSize;
    }

    private static int readWord(PhysicalMemory memory, int address) {
        if (address < 0 || address > memory.size() - 4) {
            return 0;
        }
        return memory.readWord(address);
    }

    /** The occupancy state of one physical RAM frame. */
    public enum FrameState {
        /** No current resident mapping and available for allocation. */
        FREE,
        /** At least one non-direct-map present leaf maps to the frame. */
        LOADED,
        /** Allocated infrastructure or an allocated pool frame. */
        RESERVED
    }

    /** One virtual-page mapping shown in a frame's details. */
    public static final class MappingRow {
        private final int pid;
        private final int cr3;
        private final int virtualAddress;
        private final boolean shared;

        private MappingRow(int pid, int cr3, int virtualAddress,
                boolean shared) {
            this.pid = pid;
            this.cr3 = cr3;
            this.virtualAddress = virtualAddress;
            this.shared = shared;
        }

        /**
         * Returns the owning PID, or 0 for a machine-wide mapping.
         *
         * @return the owning PID, or 0 for a machine-wide mapping
         */
        public int getPid() {
            return pid;
        }

        /**
         * Returns the page-directory base of the mapping.
         *
         * @return the page-directory base of the mapping
         */
        public int getCr3() {
            return cr3;
        }

        /**
         * Returns the virtual page base address.
         *
         * @return the virtual page base address
         */
        public int getVirtualAddress() {
            return virtualAddress;
        }

        /**
         * Returns whether this is a machine-wide shared mapping.
         *
         * @return whether this is a machine-wide shared mapping
         */
        public boolean isShared() {
            return shared;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof MappingRow)) {
                return false;
            }
            MappingRow row = (MappingRow) other;
            return pid == row.pid && cr3 == row.cr3
                    && virtualAddress == row.virtualAddress
                    && shared == row.shared;
        }

        @Override
        public int hashCode() {
            return Objects.hash(pid, cr3, virtualAddress, shared);
        }
    }

    /** One immutable physical-frame row. */
    public static final class FrameRow {
        private final int index;
        private final int address;
        private final FrameState state;
        private final boolean directMapMapped;
        private final boolean poolFrame;
        private final List<MappingRow> mappings;

        private FrameRow(int index, int address, FrameState state,
                boolean directMapMapped, boolean poolFrame,
                List<MappingRow> mappings) {
            this.index = index;
            this.address = address;
            this.state = state;
            this.directMapMapped = directMapMapped;
            this.poolFrame = poolFrame;
            this.mappings = List.copyOf(mappings);
        }

        /**
         * Returns the zero-based physical frame index.
         *
         * @return the zero-based physical frame index
         */
        public int getIndex() {
            return index;
        }

        /**
         * Returns the physical frame base address.
         *
         * @return the physical frame base address
         */
        public int getAddress() {
            return address;
        }

        /**
         * Returns the current occupancy state.
         *
         * @return the current occupancy state
         */
        public FrameState getState() {
            return state;
        }

        /**
         * Returns whether the kernel direct map currently aliases the frame.
         *
         * @return whether the kernel direct map currently aliases the frame
         */
        public boolean isDirectMapMapped() {
            return directMapMapped;
        }

        /**
         * Returns whether the frame belongs to the managed frame pool.
         *
         * @return whether the frame belongs to the managed frame pool
         */
        public boolean isPoolFrame() {
            return poolFrame;
        }

        /**
         * Returns Non-direct-map virtual mappings of this frame.
         *
         * @return non-direct-map virtual mappings of this frame
         */
        public List<MappingRow> getMappings() {
            return mappings;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof FrameRow)) {
                return false;
            }
            FrameRow row = (FrameRow) other;
            return index == row.index && address == row.address
                    && state == row.state
                    && directMapMapped == row.directMapMapped
                    && poolFrame == row.poolFrame
                    && mappings.equals(row.mappings);
        }

        @Override
        public int hashCode() {
            return Objects.hash(index, address, state, directMapMapped,
                    poolFrame, mappings);
        }
    }

    /** One virtual page currently held in a swap slot. */
    public static final class SwappedPageRow {
        private final int pid;
        private final int cr3;
        private final int virtualAddress;
        private final int swapSlot;
        private final boolean shared;

        private SwappedPageRow(PageKey key, int swapSlot) {
            this.pid = key.pid;
            this.cr3 = key.cr3;
            this.virtualAddress = key.virtualAddress;
            this.swapSlot = swapSlot;
            this.shared = key.pid == 0;
        }

        /**
         * Returns the owning PID, or 0 for a machine-wide mapping.
         *
         * @return the owning PID, or 0 for a machine-wide mapping
         */
        public int getPid() {
            return pid;
        }

        /**
         * Returns the page-directory base of the address space.
         *
         * @return the page-directory base of the address space
         */
        public int getCr3() {
            return cr3;
        }

        /**
         * Returns the virtual page base address.
         *
         * @return the virtual page base address
         */
        public int getVirtualAddress() {
            return virtualAddress;
        }

        /**
         * Returns the swap slot containing the page.
         *
         * @return the swap slot containing the page
         */
        public int getSwapSlot() {
            return swapSlot;
        }

        /**
         * Returns whether this is a machine-wide shared mapping.
         *
         * @return whether this is a machine-wide shared mapping
         */
        public boolean isShared() {
            return shared;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof SwappedPageRow)) {
                return false;
            }
            SwappedPageRow row = (SwappedPageRow) other;
            return pid == row.pid && cr3 == row.cr3
                    && virtualAddress == row.virtualAddress
                    && swapSlot == row.swapSlot && shared == row.shared;
        }

        @Override
        public int hashCode() {
            return Objects.hash(pid, cr3, virtualAddress, swapSlot, shared);
        }
    }

    /** One observed page transfer, stamped with logical simulator time. */
    public static final class Transition {
        /** The direction of a page transfer. */
        public enum Kind {
            /** A swapped page became resident in a physical frame. */
            PAGE_IN,
            /** A resident page became swapped and released its frame. */
            PAGE_OUT
        }

        private final Kind kind;
        private final int pid;
        private final int cr3;
        private final int virtualAddress;
        private final int frameAddress;
        private final int swapSlot;
        private final long logicalTime;

        private Transition(Kind kind, int pid, int cr3, int virtualAddress,
                int frameAddress, int swapSlot, long logicalTime) {
            this.kind = kind;
            this.pid = pid;
            this.cr3 = cr3;
            this.virtualAddress = virtualAddress;
            this.frameAddress = frameAddress;
            this.swapSlot = swapSlot;
            this.logicalTime = logicalTime;
        }

        /**
         * Returns the transfer direction.
         *
         * @return the transfer direction
         */
        public Kind getKind() {
            return kind;
        }

        /**
         * Returns the owning PID, or 0 if no process owns the CR3.
         *
         * @return the owning PID, or 0 if no process owns the CR3
         */
        public int getPid() {
            return pid;
        }

        /**
         * Returns the address-space page-directory base.
         *
         * @return the address-space page-directory base
         */
        public int getCr3() {
            return cr3;
        }

        /**
         * Returns the virtual page base address.
         *
         * @return the virtual page base address
         */
        public int getVirtualAddress() {
            return virtualAddress;
        }

        /**
         * Returns the physical frame involved in the transfer.
         *
         * @return the physical frame involved in the transfer
         */
        public int getFrameAddress() {
            return frameAddress;
        }

        /**
         * Returns the swap slot involved in the transfer.
         *
         * @return the swap slot involved in the transfer
         */
        public int getSwapSlot() {
            return swapSlot;
        }

        /**
         * Returns the logical simulator time of the observation.
         *
         * @return the logical simulator time of the observation
         */
        public long getLogicalTime() {
            return logicalTime;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Transition)) {
                return false;
            }
            Transition transition = (Transition) other;
            return kind == transition.kind && pid == transition.pid
                    && cr3 == transition.cr3
                    && virtualAddress == transition.virtualAddress
                    && frameAddress == transition.frameAddress
                    && swapSlot == transition.swapSlot
                    && logicalTime == transition.logicalTime;
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, pid, cr3, virtualAddress,
                    frameAddress, swapSlot, logicalTime);
        }
    }

    /** A complete immutable page-frame map snapshot. */
    public static final class Snapshot {
        private final List<FrameRow> frames;
        private final List<SwappedPageRow> swappedPages;
        private final List<Transition> latestTransitions;
        private final List<Transition> recentTransitions;
        private final long logicalTime;
        private final int loadedFrames;
        private final int freeFrames;
        private final int reservedFrames;

        private Snapshot(Capture capture, List<Transition> latest,
                List<Transition> recent, long logicalTime) {
            frames = List.copyOf(capture.frames);
            List<SwappedPageRow> swapped = new ArrayList<>();
            for (Map.Entry<PageKey, Integer> entry
                    : capture.swappedSlots.entrySet()) {
                swapped.add(new SwappedPageRow(entry.getKey(),
                        entry.getValue()));
            }
            swappedPages = List.copyOf(swapped);
            latestTransitions = List.copyOf(latest);
            recentTransitions = List.copyOf(recent);
            this.logicalTime = logicalTime;
            int loaded = 0;
            int free = 0;
            int reserved = 0;
            for (FrameRow frame : frames) {
                switch (frame.state) {
                    case LOADED -> loaded++;
                    case FREE -> free++;
                    case RESERVED -> reserved++;
                    default -> throw new IllegalArgumentException(
                            "unknown frame state " + frame.state);
                }
            }
            loadedFrames = loaded;
            freeFrames = free;
            reservedFrames = reserved;
        }

        /**
         * Returns every physical RAM frame in ascending address order.
         *
         * @return every physical RAM frame in ascending address order
         */
        public List<FrameRow> getFrames() {
            return frames;
        }

        /**
         * Returns all currently swapped virtual pages, sorted by owner/VA.
         *
         * @return all currently swapped virtual pages, sorted by owner/VA
         */
        public List<SwappedPageRow> getSwappedPages() {
            return swappedPages;
        }

        /**
         * Returns Transfers observed since the previous refresh.
         *
         * @return transfers observed since the previous refresh
         */
        public List<Transition> getLatestTransitions() {
            return latestTransitions;
        }

        /**
         * Returns the bounded transfer history, oldest first.
         *
         * @return the bounded transfer history, oldest first
         */
        public List<Transition> getRecentTransitions() {
            return recentTransitions;
        }

        /**
         * Returns the logical time at which this snapshot was captured.
         *
         * @return the logical time at which this snapshot was captured
         */
        public long getLogicalTime() {
            return logicalTime;
        }

        /**
         * Returns the number of frames with resident mappings.
         *
         * @return the number of frames with resident mappings
         */
        public int getLoadedFrames() {
            return loadedFrames;
        }

        /**
         * Returns the number of available frames.
         *
         * @return the number of available frames
         */
        public int getFreeFrames() {
            return freeFrames;
        }

        /**
         * Returns the number of reserved/allocated frames without a mapping.
         *
         * @return the number of reserved/allocated frames without a mapping
         */
        public int getReservedFrames() {
            return reservedFrames;
        }

        /**
         * Returns the total number of physical RAM frames.
         *
         * @return the total number of physical RAM frames
         */
        public int getFrameCount() {
            return frames.size();
        }
    }

    /** Internal capture data used to compare successive snapshots. */
    private static final class Capture {
        private final List<FrameRow> frames;
        private final TreeMap<PageKey, Integer> swappedSlots;
        private final TreeMap<PageKey, Integer> residentFrames;

        private Capture(List<FrameRow> frames,
                TreeMap<PageKey, Integer> swappedSlots,
                TreeMap<PageKey, Integer> residentFrames) {
            this.frames = frames;
            this.swappedSlots = swappedSlots;
            this.residentFrames = residentFrames;
        }
    }

    /** Internal event received before the next locked view refresh. */
    private static final class PendingTransition {
        private final Transition.Kind kind;
        private final int cr3;
        private final int virtualPage;
        private final int frame;
        private final int swapSlot;
        private final long logicalTime;

        private PendingTransition(Transition.Kind kind, int cr3,
                int virtualPage, int frame, int swapSlot, long logicalTime) {
            this.kind = kind;
            this.cr3 = cr3;
            this.virtualPage = virtualPage;
            this.frame = frame;
            this.swapSlot = swapSlot;
            this.logicalTime = logicalTime;
        }
    }

    /** Stable address-space/page key used for deterministic comparisons. */
    private static final class PageKey implements Comparable<PageKey> {
        private final int pid;
        private final int cr3;
        private final int virtualAddress;

        private PageKey(int pid, int cr3, int virtualAddress) {
            this.pid = pid;
            this.cr3 = cr3 & Mmu.FRAME_MASK;
            this.virtualAddress = virtualAddress;
        }

        @Override
        public int compareTo(PageKey other) {
            int result = Integer.compare(pid, other.pid);
            if (result == 0) {
                result = Integer.compareUnsigned(cr3, other.cr3);
            }
            if (result == 0) {
                result = Integer.compareUnsigned(virtualAddress,
                        other.virtualAddress);
            }
            return result;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof PageKey)) {
                return false;
            }
            PageKey key = (PageKey) other;
            return pid == key.pid && cr3 == key.cr3
                    && virtualAddress == key.virtualAddress;
        }

        @Override
        public int hashCode() {
            return Objects.hash(pid, cr3, virtualAddress);
        }
    }
}
