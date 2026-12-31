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
package pub.source.sysomat.machine.mmu;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The translation lookaside buffer of task T3.2 (AGENTS.md section
 * 4.4): a fully associative cache of recent virtual-to-physical
 * translations with FIFO replacement and a configurable capacity
 * (default 16 entries).
 *
 * <p>The TLB caches the leaf entry, so a hit answers the protection
 * check and the translation without a page walk. The cached A bit is
 * always set (the walk that filled the entry set it), so a page whose
 * A bit software cleared keeps serving from the stale entry until the
 * TLB is flushed; a write to a page whose cached D bit is clear writes
 * the D bit back to the page table. Non-present pages are never
 * cached.</p>
 *
 * <p>Invalidation follows the 80386: the CPU drops all entries on any
 * write of {@code cr3}, the same value included (see {@link
 * #reload(int)}), and the lookup additionally drops the entries when
 * it sees a {@code cr3} the entries were not loaded for. There is no
 * other invalidation path, no {@code invlpg}; writing {@code cr3} is
 * how guest code invalidates, which a guest page-fault handler needs
 * after it evicts a page (AGENTS.md sections 3.3 and 4.4, {@code
 * docs/ISA.md} section 7.2).</p>
 *
 * <p>For teaching, lookup failures can be injected: at chosen lookup
 * ordinals or with a seeded probability, a lookup reports a miss even
 * when a matching entry exists. The page walk then answers anyway, so
 * the machine stays correct and the miss path becomes observable. The
 * injection is deterministic: the same sequence of lookups with the
 * same seed produces the same misses (AGENTS.md section 4.7).</p>
 *
 * <p>TLB activity is reported to {@link TlbListener}s on a separate
 * channel; the deterministic CPU event stream of AGENTS.md section 6
 * stays untouched, because golden tests compare it exactly.</p>
 */
public class Tlb {

    /** The default number of entries (AGENTS.md section 4.4). */
    public static final int DEFAULT_CAPACITY = 16;

    /**
     * Receives the TLB activity of one machine. Implementations must
     * be cheap and must not call back into the TLB.
     */
    public interface TlbListener {

        /**
         * A lookup found a matching valid entry.
         *
         * @param virtualPage the virtual page number that was looked up
         */
        default void onTlbHit(int virtualPage) {
        }

        /**
         * A lookup found no usable entry, the page walk answers.
         *
         * @param virtualPage the virtual page number that was looked up
         */
        default void onTlbMiss(int virtualPage) {
        }

        /** All entries were dropped, because the cr3 changed. */
        default void onTlbFlush() {
        }

        /**
         * A valid entry was dropped to make room for a new one.
         *
         * @param virtualPage the virtual page number of the evicted entry
         */
        default void onTlbEvict(int virtualPage) {
        }
    }

    /**
     * One cached translation. The leaf entry is the cached page table
     * entry (permissions and A/D bits as loaded), the leaf address is
     * where the D bit is written back to.
     */
    public static final class Entry {

        private int vpn;
        private int frame;
        private int leafEntry;
        private int leafAddress;
        private boolean valid;

        private Entry() {
        }

        /**
         * Copies another entry. Snapshots must hold independent copies,
         * never aliases of the live entries, so that later TLB mutations
         * do not change what a snapshot shows.
         *
         * @param source the entry to copy
         */
        private Entry(Entry source) {
            this.vpn = source.vpn;
            this.frame = source.frame;
            this.leafEntry = source.leafEntry;
            this.leafAddress = source.leafAddress;
            this.valid = source.valid;
        }

        /**
         * The virtual page number of this entry.
         *
         * @return the virtual page number (virtual address &gt;&gt;&gt; 12)
         */
        public int getVirtualPage() {
            return vpn;
        }

        /**
         * The cached physical frame address.
         *
         * @return the cached physical frame address
         */
        public int getFrame() {
            return frame;
        }

        /**
         * The cached leaf entry value.
         *
         * @return the cached leaf entry value
         */
        public int getLeafEntry() {
            return leafEntry;
        }

        /**
         * The address of the cached leaf entry.
         *
         * @return the address of the cached leaf entry
         */
        public int getLeafAddress() {
            return leafAddress;
        }

        /**
         * Whether the entry holds a valid translation.
         *
         * @return whether the entry holds a valid translation
         */
        public boolean isValid() {
            return valid;
        }

        /**
         * Updates the cached leaf entry; used by the MMU on a D-bit
         * write-back.
         *
         * @param leafEntry the new leaf entry value
         */
        void setLeafEntry(int leafEntry) {
            this.leafEntry = leafEntry;
        }

        private void load(int vpn, int frame, int leafEntry, int leafAddress) {
            this.vpn = vpn;
            this.frame = frame;
            this.leafEntry = leafEntry;
            this.leafAddress = leafAddress;
            this.valid = true;
        }
    }

    private final int capacity;
    private final Entry[] entries;
    private final List<TlbListener> listeners = new ArrayList<>();
    private int nextInsert;
    private int currentCr3;
    private boolean cr3Loaded;
    private long lookupOrdinal;
    private long hits;
    private long misses;
    private long flushes;
    private long evictions;
    private long[] failureOrdinals;
    private Random failureRandom;
    private int failurePercent;

    /**
     * Creates a TLB with the given number of entries.
     *
     * @param capacity the number of entries, at least 1
     * @throws IllegalArgumentException if the capacity is not positive
     */
    public Tlb(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("TLB capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.entries = new Entry[capacity];
        for (int i = 0; i < capacity; i++) {
            entries[i] = new Entry();
        }
    }

    /**
     * Looks up one virtual page for the given cr3. A different cr3
     * drops all entries first.
     *
     * @param virtualPage the virtual page number
     * @param cr3         the current page directory base
     * @return the matching entry, or {@code null} on a miss
     */
    Entry lookup(int virtualPage, int cr3) {
        if (!cr3Loaded) {
            currentCr3 = cr3;
            cr3Loaded = true;
        } else if (cr3 != currentCr3) {
            flushLocked();
            currentCr3 = cr3;
        }
        lookupOrdinal++;
        if (injectedFailure()) {
            misses++;
            for (TlbListener listener : listeners) {
                listener.onTlbMiss(virtualPage);
            }
            return null;
        }
        for (Entry entry : entries) {
            if (entry.valid && entry.vpn == virtualPage) {
                hits++;
                for (TlbListener listener : listeners) {
                    listener.onTlbHit(virtualPage);
                }
                return entry;
            }
        }
        misses++;
        for (TlbListener listener : listeners) {
            listener.onTlbMiss(virtualPage);
        }
        return null;
    }

    /**
     * Caches one translation. A matching entry is refreshed in place;
     * otherwise the entry at the FIFO cursor is overwritten, which
     * evicts it when it was valid.
     *
     * @param virtualPage the virtual page number
     * @param frame       the physical frame address
     * @param leafEntry   the leaf entry after the A/D updates
     * @param leafAddress the address of the leaf entry
     */
    void insert(int virtualPage, int frame, int leafEntry, int leafAddress) {
        for (Entry entry : entries) {
            if (entry.valid && entry.vpn == virtualPage) {
                entry.load(virtualPage, frame, leafEntry, leafAddress);
                return;
            }
        }
        Entry slot = entries[nextInsert];
        if (slot.valid) {
            evictions++;
            int evictedVpn = slot.vpn;
            for (TlbListener listener : listeners) {
                listener.onTlbEvict(evictedVpn);
            }
        }
        slot.load(virtualPage, frame, leafEntry, leafAddress);
        nextInsert = (nextInsert + 1) % capacity;
    }

    /** Drops all entries without counting it as a cr3 flush. */
    private void flushLocked() {
        for (Entry entry : entries) {
            entry.valid = false;
        }
        nextInsert = 0;
        flushes++;
        for (TlbListener listener : listeners) {
            listener.onTlbFlush();
        }
    }

    /**
     * Drops all entries. Guest code has no invalidation instruction
     * and can only flush by writing a different {@code cr3}; this
     * method exists for the Java kernel, which changes mappings
     * directly and must drop stale entries the way a real operating
     * system reloads {@code cr3} after remapping (AGENTS.md sections
     * 3.3 and 4.4, {@code docs/ISA.md} section 7.2.1).
     */
    public void flush() {
        flushLocked();
    }

    /**
     * Records a {@code cr3} reload performed by the machine: drops all
     * entries — an 80386 flushes the TLB on any write of {@code cr3},
     * the same value included — and adopts the new {@code cr3}, so the
     * lazy change check in {@link #lookup} does not flush a second
     * time (AGENTS.md section 4.4, {@code docs/ISA.md} section 7.2).
     * Guest code reaches this path through {@code mov cr3, reg}; it is
     * its only invalidation mechanism, which is why a guest page-fault
     * handler can evict a page safely (AGENTS.md section 3.3).
     *
     * @param cr3 the value written to {@code cr3}
     */
    public void reload(int cr3) {
        flushLocked();
        currentCr3 = cr3;
        cr3Loaded = true;
    }

    /**
     * Forces misses at the given 1-based lookup ordinals; the first
     * lookup of the TLB is ordinal 1. A lookup at one of those ordinals
     * reports a miss even when a matching entry exists. Replaces any
     * probability injection.
     *
     * @param ordinals the 1-based lookup ordinals at which a lookup
     *        fails
     */
    public void injectMissAtLookup(long... ordinals) {
        failureOrdinals = ordinals.clone();
        failureRandom = null;
    }

    /**
     * Forces misses with the given probability, drawn from a seeded
     * generator: the same seed and the same number of lookups produce
     * the same miss sequence.
     *
     * @param percent the miss probability, 0 to 100
     * @param seed    the seed of the deterministic generator
     * @throws IllegalArgumentException if the percent is out of range
     */
    public void setMissProbability(int percent, long seed) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("probability out of range: " + percent);
        }
        failureOrdinals = null;
        failurePercent = percent;
        failureRandom = percent == 0 ? null : new Random(seed);
    }

    /** Removes any miss injection. */
    public void clearMissInjection() {
        failureOrdinals = null;
        failureRandom = null;
        failurePercent = 0;
    }

    private boolean injectedFailure() {
        if (failureOrdinals != null) {
            for (long ordinal : failureOrdinals) {
                if (ordinal == lookupOrdinal) {
                    return true;
                }
            }
        }
        return failureRandom != null && failureRandom.nextInt(100) < failurePercent;
    }

    /**
     * Registers a listener; the same instance twice is rejected.
     *
     * @param listener the listener
     */
    public void addTlbListener(TlbListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        if (listeners.contains(listener)) {
            throw new IllegalArgumentException("listener already registered");
        }
        listeners.add(listener);
    }

    /**
     * Removes a listener.
     *
     * @param listener the listener
     */
    public void removeTlbListener(TlbListener listener) {
        if (!listeners.remove(listener)) {
            throw new IllegalArgumentException("listener not registered");
        }
    }

    /**
     * The number of entries of this TLB.
     *
     * @return the number of entries
     */
    public int getCapacity() {
        return capacity;
    }

    /**
     * The number of lookups answered from the cache.
     *
     * @return the number of lookups answered from the cache
     */
    public long getHitCount() {
        return hits;
    }

    /**
     * The number of lookups without a usable entry.
     *
     * @return the number of lookups without a usable entry
     */
    public long getMissCount() {
        return misses;
    }

    /**
     * The number of flushes.
     *
     * @return the number of flushes, from {@code cr3} reloads and drops
     */
    public long getFlushCount() {
        return flushes;
    }

    /**
     * The number of entries dropped to make room for new ones.
     *
     * @return the number of entries dropped to make room
     */
    public long getEvictionCount() {
        return evictions;
    }

    /**
     * The entry at one index.
     *
     * @param index the entry index
     * @return the entry at that index, valid or not (snapshot save,
     *         task T5.4)
     */
    public Entry getEntry(int index) {
        return entries[index];
    }

    /**
     * The FIFO insertion cursor.
     *
     * @return the FIFO insertion cursor (snapshot save, task T5.4)
     */
    public int getNextInsert() {
        return nextInsert;
    }

    /**
     * The {@code cr3} the cache currently belongs to.
     *
     * @return the cr3 the cache currently belongs to (snapshot save)
     */
    public int getCurrentCr3() {
        return currentCr3;
    }

    /**
     * Whether a {@code cr3} has been loaded.
     *
     * @return whether {@link #getCurrentCr3()} names a loaded directory
     */
    public boolean isCr3Loaded() {
        return cr3Loaded;
    }

    /**
     * Restores one entry directly (snapshot restore, task T5.4).
     *
     * @param index      the entry index
     * @param vpn        the virtual page number
     * @param frame      the physical frame address
     * @param leafEntry  the cached leaf entry value
     * @param leafAddress the address of the leaf entry
     * @param valid      whether the entry holds a valid translation
     */
    public void restoreEntry(int index, int vpn, int frame, int leafEntry,
            int leafAddress, boolean valid) {
        if (index < 0 || index >= entries.length) {
            throw new IllegalArgumentException(
                    "TLB entry index out of range: " + index);
        }
        entries[index].load(vpn, frame, leafEntry, leafAddress);
        entries[index].valid = valid;
    }

    /**
     * Restores the insertion cursor, the cache generation and the
     * statistics (snapshot restore, task T5.4).
     *
     * @param restoredNextInsert   the FIFO insertion cursor
     * @param restoredCr3          the {@code cr3} the cache belongs to
     * @param restoredCr3Loaded    whether the {@code cr3} names a loaded
     *                             directory
     * @param restoredHits         the hit counter
     * @param restoredMisses       the miss counter
     * @param restoredFlushes      the flush counter
     * @param restoredEvictions    the eviction counter
     */
    public void restoreCounters(int restoredNextInsert, int restoredCr3,
            boolean restoredCr3Loaded, long restoredHits, long restoredMisses,
            long restoredFlushes, long restoredEvictions) {
        if (restoredNextInsert < 0 || restoredNextInsert >= entries.length) {
            throw new IllegalArgumentException(
                    "TLB nextInsert out of range: " + restoredNextInsert
                            + " (capacity " + entries.length + ")");
        }
        nextInsert = restoredNextInsert;
        currentCr3 = restoredCr3;
        cr3Loaded = restoredCr3Loaded;
        hits = restoredHits;
        misses = restoredMisses;
        flushes = restoredFlushes;
        evictions = restoredEvictions;
    }

    /**
     * A snapshot of the valid entries. Every returned entry is an
     * independent copy: later TLB mutations (inserts, evictions, D-bit
     * write-backs, flushes) do not change what the snapshot shows, so
     * debugging and UI views can hold it across steps.
     *
     * @return independent copies of the valid entries, for debugging
     *         and the UI
     */
    public List<Entry> snapshot() {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.valid) {
                result.add(new Entry(entry));
            }
        }
        return result;
    }
}