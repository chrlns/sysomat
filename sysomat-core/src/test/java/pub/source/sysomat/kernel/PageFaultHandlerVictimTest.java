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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.TrapFrame;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for task T6.6: the {@link PageFaultHandler} offers its eviction
 * candidates to a {@link VictimSelector} when the pool is full, falls
 * back to its FIFO order when the selector fails and keeps the reason
 * for the kernel's event report (AGENTS.md section 3.3). The faults are
 * delivered directly through {@code handle}; no CPU runs.
 *
 * <p>Layout, mirroring the paging golden test: the page directory sits
 * at physical 0x3000, the page table at 0x4000; the data pages at
 * 0x00401000, 0x00411000 and 0x00421000 start in swap slots 0 to 2;
 * the frame pool holds physical 0x7000 and 0x8000.</p>
 */
class PageFaultHandlerVictimTest {

    private static final int PD = 0x3000;
    private static final int PT = 0x4000;
    private static final int DATA0_V = 0x00401000;
    private static final int DATA1_V = 0x00411000;
    private static final int DATA2_V = 0x00421000;
    private static final int DATA0_P = DATA0_V >>> 12;
    private static final int DATA1_P = DATA1_V >>> 12;
    private static final int DATA2_P = DATA2_V >>> 12;
    /** The frame whose content fills the swap slots. */
    private static final int SRC = 0x5000;

    private PhysicalMemory memory;
    private SwapDevice swap;
    private Tlb tlb;
    private PageFaultHandler handler;
    private Registers registers;
    private TrapFrame frame;
    private long clock;

    @BeforeEach
    void setUp() {
        memory = new PhysicalMemory(64 * 1024);
        DeviceSpace deviceSpace = new DeviceSpace();
        swap = new SwapDevice(4, memory);
        deviceSpace.addDevice(swap);

        memory.writeWord(PD + 4, PT | Mmu.ENTRY_PRESENT);
        int userPage = Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US;
        mapSwapped(0x01, 0);
        mapSwapped(0x11, 1);
        mapSwapped(0x21, 2);

        // The slot content: a known pattern, so a page in and out again
        // keeps its data.
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(SRC + i, (i * 7) & 0xFF);
        }
        assertEquals(SwapDevice.STATUS_OK, swap.pageOut(0, SRC));
        assertEquals(SwapDevice.STATUS_OK, swap.pageOut(1, SRC));
        assertEquals(SwapDevice.STATUS_OK, swap.pageOut(2, SRC));

        FramePool pool = new FramePool(0x7000, 2);
        tlb = new Tlb(16);
        tlb.reload(PD);
        handler = new PageFaultHandler(memory, tlb, swap, pool);
        handler.setClock(() -> clock++);
        handler.pinPage(0x400, 0x1000, userPage);
        handler.defineSwappedPage(DATA0_P, 0, userPage);
        handler.defineSwappedPage(DATA1_P, 1, userPage);
        handler.defineSwappedPage(DATA2_P, 2, userPage);

        registers = new Registers();
        registers.setCr3(PD);
        frame = new TrapFrame(memory, 0x6000,
                PageFaultHandler.PAGE_FAULT_VECTOR, true, 0);
        clock = 100;
    }

    private void mapSwapped(int leafIndex, int slot) {
        int leaf = (slot << 12) | Mmu.ENTRY_SWAPPED
                | (Mmu.ENTRY_RW | Mmu.ENTRY_US);
        memory.writeWord(PT + leafIndex * 4, leaf);
    }

    /** Delivers a page fault on the page holding {@code virtual}. */
    private void fault(int virtual) {
        registers.setCr2(virtual + 0x10);
        handler.handle(PageFaultHandler.PAGE_FAULT_VECTOR, frame, registers);
    }

    /** Loads the first two data pages; the pool is then full. */
    private void fillPool() {
        fault(DATA0_V);
        fault(DATA1_V);
    }

    /** A selector that records what it saw and answers with a fixed index. */
    private static final class RecordingSelector implements VictimSelector {
        private int result;
        private RuntimeException failure;
        private int calls;
        private int n = -1;
        private int[] page;
        private int[] loadedAt;
        private int[] lastAccess;
        private int[] accessed;

        @Override
        public int select(int n, int[] page, int[] loadedAt,
                int[] lastAccess, int[] accessed) {
            calls++;
            this.n = n;
            this.page = page;
            this.loadedAt = loadedAt;
            this.lastAccess = lastAccess;
            this.accessed = accessed;
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    @Test
    void theSelectorSeesTheCandidatesAndPicksOne() {
        RecordingSelector selector = new RecordingSelector();
        selector.result = 1;
        handler.setVictimSelector(selector);
        fillPool();

        fault(DATA2_V);

        assertEquals(1, selector.calls);
        assertEquals(2, selector.n);
        assertEquals(DATA0_P, selector.page[0]);
        assertEquals(DATA1_P, selector.page[1]);
        assertTrue(selector.loadedAt[0] < selector.loadedAt[1],
                "the candidates carry their load times");
        assertEquals(1, selector.accessed[0], "the A bit is offered");
        assertEquals(1, selector.accessed[1]);
        // The chosen candidate (index 1) is evicted, the other stays.
        assertEquals(-1, handler.getFrameOf(DATA1_P),
                "the chosen page is swapped out again");
        assertEquals(0x7000, handler.getFrameOf(DATA0_P));
        assertEquals(0x8000, handler.getFrameOf(DATA2_P),
                "the faulting page took the freed frame");
        assertEquals(3, handler.getServedFaultCount());
        assertEquals(1, handler.getEvictionCount());
        assertNull(handler.takeLastVictimFallback(),
                "a valid choice has no fallback");
    }

    @Test
    void aFailingSelectorFallsBackToTheFifoOrder() {
        RecordingSelector selector = new RecordingSelector();
        selector.failure = new VictimSelectorException("boom");
        handler.setVictimSelector(selector);
        fillPool();

        fault(DATA2_V);

        // FIFO takes the oldest candidate (index 0): DATA0 goes.
        assertEquals(-1, handler.getFrameOf(DATA0_P));
        assertEquals(0x8000, handler.getFrameOf(DATA1_P),
                "the newer page keeps its frame");
        assertEquals(0x7000, handler.getFrameOf(DATA2_P),
                "the faulting page took the freed frame");
        assertEquals("boom", handler.takeLastVictimFallback());
        assertNull(handler.takeLastVictimFallback(),
                "the reason is reported once");
    }

    @Test
    void anInvalidSelectorResultFallsBackToTheFifoOrder() {
        RecordingSelector selector = new RecordingSelector();
        selector.result = 5;
        handler.setVictimSelector(selector);
        fillPool();

        fault(DATA2_V);

        assertEquals(-1, handler.getFrameOf(DATA0_P));
        assertTrue(handler.takeLastVictimFallback()
                .contains("invalid page_victim result: 5"));
    }

    @Test
    void theAccessTimeFollowsTlbHits() {
        RecordingSelector selector = new RecordingSelector();
        selector.result = 1;
        handler.setVictimSelector(selector);
        fillPool();
        long before = clock;

        handler.onTlbHit(DATA0_P);
        assertTrue(clock > before, "the hit observed a time");

        fault(DATA2_V);
        assertTrue(selector.lastAccess[0] >= selector.loadedAt[0],
                "the last access is not before the load");
        // DATA0 was hit after it loaded: its access time is the hit's.
        assertTrue(selector.lastAccess[0] > selector.loadedAt[0],
                "the TLB hit refreshed the access time");
    }

    @Test
    void hitsOnUnknownOrPinnedPagesAreIgnored() {
        handler.onTlbHit(0x999);
        handler.onTlbHit(0x400);
        fillPool();
        fault(DATA2_V);
        assertEquals(0x7000, handler.getFrameOf(DATA2_P));
    }

    @Test
    void withoutASelectorTheFifoOrderDecides() {
        fillPool();
        fault(DATA2_V);
        assertEquals(-1, handler.getFrameOf(DATA0_P),
                "the oldest loaded page goes");
        assertEquals(0x8000, handler.getFrameOf(DATA1_P));
        assertEquals(0x7000, handler.getFrameOf(DATA2_P));
    }

    @Test
    void aFaultAfterAnEvictionGetsItsOwnFrame() {
        // DATA0 and DATA1 fill the pool; DATA2 evicts DATA0; the fault
        // on DATA0 again must take the other frame, not the one DATA2
        // occupies: the frame evictPage released has to come back
        // through the pool, or the next acquire hands it out twice.
        fillPool();
        fault(DATA2_V);
        fault(DATA0_V);

        assertEquals(0x8000, handler.getFrameOf(DATA0_P),
                "the reloaded page takes the frame the eviction freed");
        assertEquals(0x7000, handler.getFrameOf(DATA2_P),
                "the page loaded at the eviction keeps its frame");
        assertEquals(-1, handler.getFrameOf(DATA1_P));
        assertEquals(4, handler.getServedFaultCount());
        assertEquals(2, handler.getEvictionCount());
    }

    @Test
    void resetClearsTheRegistrationsAndCounters() {
        fillPool();
        fault(DATA2_V);
        handler.reset();
        assertEquals(0, handler.getServedFaultCount());
        assertEquals(0, handler.getEvictionCount());
        assertEquals(-2, handler.getFrameOf(DATA0_P),
                "the pages are unregistered again");
    }

    @Test
    void presentLeafOnLoadedPageReportsProtectionViolation() {
        // Load a page into the pool, then make its leaf present.
        // A fault on the loaded page with a present leaf is a
        // protection violation, not a state inconsistency (issue #196).
        fault(DATA0_V);
        assertEquals(0x7000, handler.getFrameOf(DATA0_P));
        // Mark the leaf present (simulating a loaded page)
        int leafIndex = DATA0_P & 0x3FF;
        int presentLeaf = (0x7000) | Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US;
        memory.writeWord(PT + leafIndex * 4, presentLeaf);

        try {
            fault(DATA0_V);
        } catch (UnservedPageFaultException e) {
            assertEquals(UnservedPageFaultException.Cause.PROTECTION_VIOLATION,
                    e.getReason());
            return;
        }
        throw new AssertionError("expected UnservedPageFaultException");
    }

    @Test
    void pinnedPageWithoutPresentLeafReportsStateInconsistent() {
        // A pinned page whose leaf is not present is a genuine
        // state inconsistency.
        int pinnedVirtual = 0x00500000;
        int pinnedPage = pinnedVirtual >>> 12;
        handler.pinPage(pinnedPage, 0x9000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        // Do NOT map a leaf for this page - it stays not present

        try {
            fault(pinnedVirtual);
        } catch (UnservedPageFaultException e) {
            assertEquals(UnservedPageFaultException.Cause.STATE_INCONSISTENT,
                    e.getReason());
            return;
        }
        throw new AssertionError("expected UnservedPageFaultException");
    }
}