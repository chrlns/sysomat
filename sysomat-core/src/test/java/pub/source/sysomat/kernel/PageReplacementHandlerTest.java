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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.TrapFrame;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;

/** Machine-level tests for FIFO replacement and page-fault bookkeeping. */
class PageReplacementHandlerTest {

    private static final int[] REFERENCES = {1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5};
    private static final int PD = 0x3000;
    private static final int PT = 0x4000;
    private static final int POOL = 0x7000;
    private static final int PERMISSIONS = Mmu.ENTRY_RW | Mmu.ENTRY_US;

    @Test
    void requiredReferenceStringMatchesFifoCounts() {
        assertEquals(9, runReferences(3));
        assertEquals(10, runReferences(4));
    }

    @Test
    void fifoIsTheOnlyJavaStrategy() {
        assertEquals(1, ReplacementStrategy.values().length);
        assertEquals(ReplacementStrategy.FIFO, ReplacementStrategy.values()[0]);
        assertEquals(ReplacementStrategy.FIFO,
                new Harness(2).handler.getReplacementStrategy());
    }

    @Test
    void legacyHandlerStrategiesMigrateToFifo() throws Exception {
        for (String legacy : List.of("LRU", "CLOCK")) {
            Harness harness = new Harness(2);
            harness.access(1);
            harness.access(2);
            byte[] state = withHandlerStrategy(
                    harness.handler.saveState(), legacy);

            harness.handler.reset();
            harness.handler.restoreState(state);

            assertEquals(ReplacementStrategy.FIFO,
                    harness.handler.getReplacementStrategy());
            harness.access(3);
            assertEquals(-1, harness.handler.getFrameOf(PD, 1),
                    "the nonzero legacy Clock hand does not change FIFO");
            assertEquals(POOL, harness.handler.getFrameOf(PD, 3));
            assertEquals(POOL + Mmu.PAGE_SIZE,
                    harness.handler.getFrameOf(PD, 2));
        }
    }

    @Test
    void unknownHandlerStrategyIsRejected() throws Exception {
        Harness harness = new Harness(2);
        byte[] state = withHandlerStrategy(
                harness.handler.saveState(), "UNKNOWN");
        assertThrows(IllegalArgumentException.class,
                () -> harness.handler.restoreState(state));
    }

    @Test
    void lowCr3BitsAreNormalizedEverywhere() {
        Harness harness = new Harness(2);
        int unaligned = PD | 0xFFF;
        List<Integer> observedCr3 = new ArrayList<>();
        harness.handler.addStatisticsListener(
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageAccess(int cr3, int virtualPage,
                            long logicalTime) {
                        observedCr3.add(cr3);
                    }

                    @Override
                    public void onPageFault(int cr3, int virtualPage,
                            long logicalTime) {
                        observedCr3.add(cr3);
                    }
                });

        harness.handler.pinPage(unaligned, 0x42, 0x9000, PERMISSIONS);
        assertEquals(0x9000, harness.handler.getFrameOf(PD, 0x42));

        harness.registers.setCr3(unaligned);
        harness.registers.setCr2((1 << 12) + 0x10);
        harness.handler.handle(PageFaultHandler.PAGE_FAULT_VECTOR,
                harness.frame, harness.registers);
        harness.tlb.reload(unaligned);
        harness.handler.onTlbHit(1);

        assertEquals(List.of(PD, PD), observedCr3);
        assertEquals(1L, harness.handler.getPageFaultCount(PD));
        assertEquals(1L, harness.handler.getPageFaultCount(unaligned));
        assertEquals(1L, harness.handler.getServedFaultCount(PD));
        assertEquals(1L, harness.handler.getServedFaultCount(unaligned));
        assertEquals(POOL, harness.handler.getFrameOf(unaligned, 1));
        assertEquals(1L, harness.handler.getPageFaultCounts().get(PD));

        byte[] state = harness.handler.saveState();
        harness.handler.reset();
        harness.handler.restoreState(state);
        assertEquals(POOL, harness.handler.getFrameOf(unaligned, 1));
        assertEquals(1L, harness.handler.getPageFaultCount(PD));
        assertEquals(1L, harness.handler.getServedFaultCount(unaligned));
    }

    @Test
    void equalVirtualPagesInTwoAddressSpacesStayIndependent() {
        Harness harness = new Harness(2);
        int pd2 = 0x9000;
        int pt2 = 0xA000;
        harness.memory.writeWord(pd2, pt2 | Mmu.ENTRY_PRESENT);
        harness.mapSwapped(pd2, pt2, 1, 1);
        harness.handler.defineSwappedPage(pd2, 1, 1, PERMISSIONS);

        harness.access(1);
        harness.registers.setCr3(pd2);
        harness.tlb.reload(pd2);
        harness.access(1);

        assertEquals(POOL, harness.handler.getFrameOf(PD, 1));
        assertEquals(POOL + Mmu.PAGE_SIZE, harness.handler.getFrameOf(pd2, 1));
        assertEquals(1, harness.handler.getPageFaultCount(PD));
        assertEquals(1, harness.handler.getPageFaultCount(pd2));
        assertEquals(2, harness.handler.getPageFaultCount());
        assertThrows(IllegalStateException.class,
                () -> harness.handler.getFrameOf(1),
                "the legacy API rejects an ambiguous virtual page");
    }

    @Test
    void statisticsListenerReceivesAccessAndFaultEvents() {
        Harness harness = new Harness(2);
        List<String> events = new ArrayList<>();
        PageFaultHandler.StatisticsListener listener =
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageAccess(int cr3, int virtualPage,
                            long logicalTime) {
                        events.add("access:" + cr3 + ":" + virtualPage
                                + ":" + logicalTime);
                    }

                    @Override
                    public void onPageFault(int cr3, int virtualPage,
                            long logicalTime) {
                        events.add("fault:" + cr3 + ":" + virtualPage
                                + ":" + logicalTime);
                    }
                };
        harness.handler.addStatisticsListener(listener);
        assertThrows(IllegalArgumentException.class,
                () -> harness.handler.addStatisticsListener(listener));

        harness.handler.onTlbMiss(1);
        harness.access(1);
        harness.handler.onTlbHit(1);

        assertEquals(3, events.size());
        assertTrue(events.get(0).startsWith("access:" + PD + ":1:"));
        assertTrue(events.get(1).startsWith("fault:" + PD + ":1:"));
        assertTrue(events.get(2).startsWith("access:" + PD + ":1:"));
        harness.handler.removeStatisticsListener(listener);
        assertThrows(IllegalArgumentException.class,
                () -> harness.handler.removeStatisticsListener(listener));
    }

    @Test
    void statisticsListenerReceivesPageTransferEvents() {
        Harness harness = new Harness(1);
        List<String> events = new ArrayList<>();
        harness.handler.addStatisticsListener(
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageIn(int cr3, int virtualPage, int frame,
                            int swapSlot, long logicalTime) {
                        events.add("in:" + virtualPage + ":" + frame + ":"
                                + swapSlot);
                    }

                    @Override
                    public void onPageOut(int cr3, int virtualPage, int frame,
                            int swapSlot, long logicalTime) {
                        events.add("out:" + virtualPage + ":" + frame + ":"
                                + swapSlot);
                    }
                });

        harness.access(1);
        harness.access(2);

        assertEquals(List.of(
                "in:1:" + POOL + ":0",
                "out:1:" + POOL + ":0",
                "in:2:" + POOL + ":1"), events);
    }

    @Test
    void statisticsListenerSnapshotSurvivesRegistrationChanges() {
        Harness harness = new Harness(2);
        int[] calls = {0, 0};
        PageFaultHandler.StatisticsListener removing =
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageAccess(int cr3, int virtualPage,
                            long logicalTime) {
                        calls[0]++;
                        harness.handler.removeStatisticsListener(this);
                    }
                };
        PageFaultHandler.StatisticsListener witness =
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageAccess(int cr3, int virtualPage,
                            long logicalTime) {
                        calls[1]++;
                    }
                };
        harness.handler.addStatisticsListener(removing);
        harness.handler.addStatisticsListener(witness);

        assertDoesNotThrow(() -> harness.handler.onTlbMiss(1));
        assertEquals(1, calls[0]);
        assertEquals(1, calls[1],
                "the current notification keeps its stable snapshot");
        harness.handler.onTlbMiss(1);
        assertEquals(1, calls[0], "the removed listener is not called again");
        assertEquals(2, calls[1]);
    }

    @Test
    void tlbListenerIgnoresWildAccessInsteadOfThrowingOrMisattributing() {
        Harness harness = new Harness(2);
        int pd2 = 0x9000;
        int pt2 = 0xA000;
        harness.memory.writeWord(pd2, pt2 | Mmu.ENTRY_PRESENT);
        harness.mapSwapped(pd2, pt2, 1, 1);
        harness.handler.defineSwappedPage(pd2, 1, 1, PERMISSIONS);
        int wildCr3 = 0xB000;
        harness.registers.setCr3(wildCr3);
        harness.tlb.reload(wildCr3);

        assertDoesNotThrow(() -> harness.handler.onTlbMiss(1),
                "a listener must not throw into the CPU");
        harness.registers.setCr2(0x1010);
        UnservedPageFaultException fault = assertThrows(
                UnservedPageFaultException.class,
                () -> harness.handler.handle(PageFaultHandler.PAGE_FAULT_VECTOR,
                        harness.frame, harness.registers));
        assertEquals(UnservedPageFaultException.Cause.PAGE_NOT_KNOWN,
                fault.getReason());
    }

    @Test
    void globalPoolEvictionUsesTheVictimsOwnAddressSpace() {
        Harness harness = new Harness(1);
        int pd2 = 0x9000;
        int pt2 = 0xA000;
        harness.memory.writeWord(pd2, pt2 | Mmu.ENTRY_PRESENT);
        harness.mapSwapped(pd2, pt2, 1, 1);
        harness.handler.defineSwappedPage(pd2, 1, 1, PERMISSIONS);

        harness.access(1);
        harness.registers.setCr3(pd2);
        harness.tlb.reload(pd2);
        harness.access(1);

        assertEquals(-1, harness.handler.getFrameOf(PD, 1),
                "the first address space is the FIFO victim");
        assertEquals(POOL, harness.handler.getFrameOf(pd2, 1),
                "the second address space takes the freed frame");
        assertTrue((harness.memory.readWord(PT + 4)
                & Mmu.ENTRY_SWAPPED) != 0,
                "the victim's own leaf was made swapped");
        assertTrue((harness.memory.readWord(pt2 + 4)
                & Mmu.ENTRY_PRESENT) != 0,
                "the faulting leaf in the second directory is present");
        assertEquals(1, harness.handler.getPageFaultCount(PD));
        assertEquals(1, harness.handler.getPageFaultCount(pd2));
    }

    /**
     * Replaces the strategy UTF and sets a nonzero legacy Clock hand in a
     * version-1 handler state.
     */
    private static byte[] withHandlerStrategy(byte[] state, String strategy)
            throws Exception {
        // After the strategy UTF come three longs, the legacy Clock-hand
        // integer and the nullable-fallback boolean: 29 bytes in total.
        int suffixLength = 3 * Long.BYTES + Integer.BYTES + 1;
        int offset = state.length - suffixLength - 2
                - ReplacementStrategy.FIFO.name().length();
        int oldLength = ((state[offset] & 0xFF) << 8)
                | (state[offset + 1] & 0xFF);
        assertEquals(ReplacementStrategy.FIFO.name().length(), oldLength);
        int oldEnd = offset + 2 + oldLength;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(state, 0, offset);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeUTF(strategy);
        out.flush();
        int newStrategyEnd = bytes.size();
        bytes.write(state, oldEnd, state.length - oldEnd);
        byte[] migrated = bytes.toByteArray();
        putInt(migrated, newStrategyEnd + 3 * Long.BYTES, 1);
        return migrated;
    }

    /** Writes one big-endian integer used by DataOutputStream. */
    private static void putInt(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }

    private static long runReferences(int frames) {
        Harness harness = new Harness(frames);
        for (int page : REFERENCES) {
            harness.access(page);
        }
        return harness.handler.getPageFaultCount();
    }

    private static final class Harness {
        private final PhysicalMemory memory = new PhysicalMemory(64 * 1024);
        private final SwapDevice swap = new SwapDevice(8, memory);
        private final Tlb tlb = new Tlb(16);
        private final PageFaultHandler handler;
        private final Registers registers = new Registers();
        private final TrapFrame frame;
        private long clock;
        private long faultsBefore;

        private Harness(int frames) {
            memory.writeWord(PD, PT | Mmu.ENTRY_PRESENT);
            for (int page = 1; page <= 5; page++) {
                mapSwapped(PD, PT, page, page - 1);
                byte[] content = new byte[Mmu.PAGE_SIZE];
                content[0] = (byte) page;
                memory.writeByte(0x5000, content[0]);
                assertEquals(SwapDevice.STATUS_OK,
                        swap.pageOut(page - 1, 0x5000));
            }
            handler = new PageFaultHandler(memory, tlb, swap,
                    new FramePool(POOL, frames));
            handler.setClock(() -> clock++);
            for (int page = 1; page <= 5; page++) {
                handler.defineSwappedPage(PD, page, page - 1, PERMISSIONS);
            }
            registers.setCr3(PD);
            tlb.reload(PD);
            frame = new TrapFrame(memory, 0x6000,
                    PageFaultHandler.PAGE_FAULT_VECTOR, true, 0);
        }

        private void mapSwapped(int pd, int pt, int page, int slot) {
            memory.writeWord(pt + page * 4,
                    (slot << 12) | Mmu.ENTRY_SWAPPED | PERMISSIONS);
        }

        private void access(int page) {
            faultsBefore = handler.getPageFaultCount();
            int leaf = leaf(page);
            if ((leaf & Mmu.ENTRY_PRESENT) != 0) {
                memory.writeWord(PT + page * 4, leaf | Mmu.ENTRY_ACCESSED);
                handler.onTlbHit(page);
                assertEquals(faultsBefore, handler.getPageFaultCount());
                return;
            }
            registers.setCr2((page << 12) + 0x10);
            handler.handle(PageFaultHandler.PAGE_FAULT_VECTOR, frame, registers);
            assertEquals(faultsBefore + 1, handler.getPageFaultCount());
        }

        private int leaf(int page) {
            int directory = memory.readWord(registers.getCr3()
                    + ((page >>> 10) & 0x3FF) * 4);
            int table = directory & Mmu.FRAME_MASK;
            return memory.readWord(table + page * 4);
        }
    }
}
