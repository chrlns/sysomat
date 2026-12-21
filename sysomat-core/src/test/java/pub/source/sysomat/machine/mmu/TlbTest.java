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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the TLB of task T3.2 (AGENTS.md section 4.4):
 * capacity and FIFO replacement, the counters, the flush on a cr3
 * change, the listener channel and the injectable miss failures.
 */
class TlbTest {

    private static final int CR3_A = 0x3000;
    private static final int CR3_B = 0x5000;

    @Test
    void defaultCapacityIsSixteen() {
        assertEquals(16, new Tlb(Tlb.DEFAULT_CAPACITY).getCapacity());
        assertEquals(16, Tlb.DEFAULT_CAPACITY);
    }

    @Test
    void constructorRejectsInvalidCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new Tlb(0));
        assertThrows(IllegalArgumentException.class, () -> new Tlb(-3));
    }

    @Test
    void missThenHitCountsBoth() {
        Tlb tlb = new Tlb(4);
        assertNull(tlb.lookup(0x400, CR3_A), "first lookup misses");
        tlb.insert(0x400, 0x1000, 0x1023, 0x4004);
        assertNotNull(tlb.lookup(0x400, CR3_A), "second lookup hits");
        assertEquals(1, tlb.getMissCount());
        assertEquals(1, tlb.getHitCount());
    }

    @Test
    void fifoEvictsTheOldestEntry() {
        Tlb tlb = new Tlb(2);
        tlb.insert(0x100, 0x1000, 1, 0);
        tlb.insert(0x200, 0x2000, 1, 0);
        // the third page evicts the first, the oldest one
        tlb.insert(0x300, 0x3000, 1, 0);
        assertEquals(1, tlb.getEvictionCount());
        assertNull(tlb.lookup(0x100, CR3_A), "the oldest entry is gone");
        assertNotNull(tlb.lookup(0x200, CR3_A), "the second entry survives");
        assertNotNull(tlb.lookup(0x300, CR3_A), "the new entry is there");
    }

    @Test
    void insertOfACachedPageRefreshesInPlace() {
        Tlb tlb = new Tlb(2);
        tlb.insert(0x100, 0x1000, 1, 0);
        tlb.insert(0x200, 0x2000, 1, 0);
        tlb.insert(0x100, 0x9000, 1, 0); // refresh, no eviction
        assertEquals(0, tlb.getEvictionCount());
        assertEquals(2, tlb.snapshot().size());
    }

    @Test
    void snapshotReturnsIndependentCopies() {
        Tlb tlb = new Tlb(2);
        tlb.insert(0x100, 0x1000, 0x1023, 0x4004);
        List<Tlb.Entry> snapshot = tlb.snapshot();
        assertEquals(1, snapshot.size());
        Tlb.Entry saved = snapshot.get(0);
        assertEquals(0x100, saved.getVirtualPage());
        assertEquals(0x1000, saved.getFrame());
        assertEquals(0x1023, saved.getLeafEntry());
        assertEquals(0x4004, saved.getLeafAddress());
        assertTrue(saved.isValid());

        // A D-bit write-back mutates the live entry in place.
        Tlb.Entry live = tlb.lookup(0x100, CR3_A);
        assertNotNull(live);
        live.setLeafEntry(0x1063);
        assertEquals(0x1023, saved.getLeafEntry(),
                "a write-back must not change an old snapshot");

        // Eviction reuses the live slot; a flush invalidates it.
        tlb.insert(0x200, 0x2000, 1, 0);
        tlb.insert(0x300, 0x3000, 1, 0); // evicts the 0x100 entry
        tlb.flush();
        assertEquals(0x100, saved.getVirtualPage(),
                "the snapshot keeps its virtual page");
        assertEquals(0x1000, saved.getFrame(),
                "the snapshot keeps its frame");
        assertEquals(0x4004, saved.getLeafAddress(),
                "the snapshot keeps its leaf address");
        assertTrue(saved.isValid(), "the snapshot entry stays valid");
        assertTrue(tlb.snapshot().isEmpty(),
                "the live TLB is empty after the flush");
    }

    @Test
    void cr3ChangeFlushesAllEntries() {
        Tlb tlb = new Tlb(4);
        tlb.insert(0x100, 0x1000, 1, 0);
        assertNotNull(tlb.lookup(0x100, CR3_A), "hit under the first cr3");
        assertEquals(0, tlb.getFlushCount(), "the first cr3 loads without a flush");
        assertNull(tlb.lookup(0x100, CR3_B), "a new cr3 drops the entries");
        assertEquals(1, tlb.getFlushCount());
        tlb.insert(0x100, 0x1000, 1, 0);
        assertNotNull(tlb.lookup(0x100, CR3_B), "hit under the new cr3");
        assertEquals(1, tlb.getFlushCount(), "the same cr3 again does not flush");
    }

    @Test
    void fixedOrdinalsInjectMisses() {
        Tlb tlb = new Tlb(4);
        tlb.insert(0x100, 0x1000, 1, 0);
        tlb.injectMissAtLookup(2);
        assertNotNull(tlb.lookup(0x100, CR3_A), "lookup 1 hits");
        assertNull(tlb.lookup(0x100, CR3_A), "lookup 2 was injected to miss");
        assertNotNull(tlb.lookup(0x100, CR3_A), "lookup 3 hits again");
        assertEquals(2, tlb.getHitCount());
        assertEquals(1, tlb.getMissCount());
    }

    @Test
    void seededProbabilityIsDeterministic() {
        List<Boolean> first = missPattern(50, 42L);
        List<Boolean> second = missPattern(50, 42L);
        assertEquals(first, second, "the same seed gives the same misses");
        assertTrue(first.contains(Boolean.TRUE), "some lookups missed");
        assertTrue(first.contains(Boolean.FALSE), "some lookups hit");
    }

    @Test
    void clearingTheInjectionStopsIt() {
        Tlb tlb = new Tlb(4);
        tlb.insert(0x100, 0x1000, 1, 0);
        tlb.injectMissAtLookup(1);
        tlb.clearMissInjection();
        assertNotNull(tlb.lookup(0x100, CR3_A), "the injection is gone");
    }

    @Test
    void probabilityRejectsOutOfRange() {
        Tlb tlb = new Tlb(4);
        assertThrows(IllegalArgumentException.class, () -> tlb.setMissProbability(101, 1));
        assertThrows(IllegalArgumentException.class, () -> tlb.setMissProbability(-1, 1));
    }

    @Test
    void listenerSeesHitsMissesFlushesAndEvictions() {
        Tlb tlb = new Tlb(1);
        RecordingListener listener = new RecordingListener();
        tlb.addTlbListener(listener);
        tlb.lookup(0x100, CR3_A); // miss
        tlb.insert(0x100, 0x1000, 1, 0);
        tlb.lookup(0x100, CR3_A); // hit
        tlb.lookup(0x100, CR3_B); // flush + miss
        tlb.insert(0x200, 0x2000, 1, 0); // no eviction: the flush emptied the TLB
        tlb.insert(0x100, 0x1000, 1, 0); // evicts the 0x200 entry
        tlb.removeTlbListener(listener);
        assertEquals(List.of("miss", "hit", "flush", "miss", "evict"), listener.events);
    }

    @Test
    void listenerRegistrationRejectsNullAndDuplicates() {
        Tlb tlb = new Tlb(2);
        Tlb.TlbListener listener = new RecordingListener();
        assertThrows(IllegalArgumentException.class, () -> tlb.addTlbListener(null));
        tlb.addTlbListener(listener);
        assertThrows(IllegalArgumentException.class, () -> tlb.addTlbListener(listener));
        tlb.removeTlbListener(listener);
        assertThrows(IllegalArgumentException.class, () -> tlb.removeTlbListener(listener));
    }

    private static List<Boolean> missPattern(int percent, long seed) {
        Tlb tlb = new Tlb(4);
        tlb.insert(0x100, 0x1000, 1, 0);
        tlb.setMissProbability(percent, seed);
        List<Boolean> pattern = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            pattern.add(tlb.lookup(0x100, CR3_A) == null);
        }
        return pattern;
    }

    private static final class RecordingListener implements Tlb.TlbListener {

        private final List<String> events = new ArrayList<>();

        @Override
        public void onTlbHit(int virtualPage) {
            events.add("hit");
        }

        @Override
        public void onTlbMiss(int virtualPage) {
            events.add("miss");
        }

        @Override
        public void onTlbFlush() {
            events.add("flush");
        }

        @Override
        public void onTlbEvict(int virtualPage) {
            events.add("evict");
        }
    }
}