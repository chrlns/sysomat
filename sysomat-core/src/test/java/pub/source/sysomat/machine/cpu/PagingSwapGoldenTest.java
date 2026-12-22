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
package pub.source.sysomat.machine.cpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.UnservedPageFaultException;
import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.MmuBus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Golden tests for the frame pool, the swap device and the Java
 * page-fault handler (AGENTS.md sections 3.3 and 4.4):
 * more virtual pages than frames run without data loss, frames are
 * reused, dirty pages are swapped out, pinned pages survive, the
 * faulting instruction is repeated and unserved faults carry a typed
 * cause.
 *
 * <p>Virtual layout: code at 0x00400000 (physical 0x1000, pinned),
 * stack at 0x00402000 (physical 0x5000, pinned), the IDT at
 * 0x00403000 (physical 0x6000, empty), three data pages at
 * 0x00401000, 0x00411000 and 0x00421000 that start in swap slots 0
 * to 2. The page directory sits at physical 0x3000, the page table at
 * physical 0x4000, the frame pool holds physical 0x7000 and 0x8000.</p>
 */
class PagingSwapGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;

    private static final int PD = 0x3000;
    private static final int PT = 0x4000;
    private static final int CODE_V = 0x00400000;
    private static final int STACK_V = 0x00402000;
    private static final int STACK_TOP = 0x00402F00;
    private static final int IDT_V = 0x00403000;
    private static final int DATA0_V = 0x00401000;
    private static final int DATA1_V = 0x00411000;
    private static final int DATA2_V = 0x00421000;
    private static final int DATA3_V = 0x00431000;
    private static final int DATA4_V = 0x00441000;
    private static final int DATA5_V = 0x00800000;

    private static final int CODE_PHYS = 0x1000;
    private static final int CODE_P = CODE_V >>> 12;
    private static final int STACK_P = STACK_V >>> 12;
    private static final int DATA0_P = DATA0_V >>> 12;
    private static final int DATA1_P = DATA1_V >>> 12;
    private static final int DATA2_P = DATA2_V >>> 12;
    private static final int DATA3_P = DATA3_V >>> 12;

    private SwapDevice swap;
    private FramePool pool;
    private PageFaultHandler handler;

    @BeforeEach
    @Override
    void setUpMachine() {
        super.setUpMachine();
        DeviceSpace deviceSpace = new DeviceSpace();
        Registers registers = new Registers();
        DeviceBus deviceBus = new DeviceBus(memory, deviceSpace);
        MmuBus mmuBus = new MmuBus(deviceBus, registers);
        cpu = new T386SxCpu(mmuBus, deviceSpace, registers);
        cpu.addCpuListener(event -> events.add(event.describe()));

        swap = new SwapDevice(4, memory);
        deviceSpace.addDevice(swap);
        pool = new FramePool(0x7000, 2);
        handler = new PageFaultHandler(memory, mmuBus.getMmu().getTlb(), swap, pool);
        cpu.registerInterruptHandler(PageFaultHandler.PAGE_FAULT_VECTOR, 0, handler);

        // One directory entry (index 1) covers 0x004xxxxx; one page
        // table holds all its leaves.
        memory.writeWord(PD + 4, PT | Mmu.ENTRY_PRESENT);
        int userPage = Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US;
        mapLeaf(0x00, 0x1000 | userPage);
        mapLeaf(0x02, 0x5000 | userPage);
        mapLeaf(0x03, 0x6000 | userPage);
        mapLeafSwapped(0x01, 0);
        mapLeafSwapped(0x11, 1);
        mapLeafSwapped(0x21, 2);
        handler.pinPage(CODE_P, 0x1000, Mmu.ENTRY_RW | Mmu.ENTRY_US);
        handler.pinPage(STACK_P, 0x5000, Mmu.ENTRY_RW | Mmu.ENTRY_US);
        handler.defineSwappedPage(DATA0_P, 0, Mmu.ENTRY_RW | Mmu.ENTRY_US);
        handler.defineSwappedPage(DATA1_P, 1, Mmu.ENTRY_RW | Mmu.ENTRY_US);
        handler.defineSwappedPage(DATA2_P, 2, Mmu.ENTRY_RW | Mmu.ENTRY_US);

        registers.setIdtr(IDT_V);
        registers.setEsp(STACK_TOP);
        registers.setCr3(PD);
        registers.setCr0(Registers.CR0_PG);
    }

    // --- the basics: fault, load, repeat ---

    @Test
    void swappedPageIsLoadedAndTheInstructionIsRepeated() {
        memory.writeWord(0x2000, 0xBEEF);
        assertEquals(SwapDevice.STATUS_OK, swap.pageOut(0, 0x2000));
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA0_V).build());
        cpu.getRegisters().setEip(CODE_V);

        cpu.step();
        assertEquals(CpuState.RUNNING, cpu.getState());
        assertEquals(CODE_V, cpu.getRegisters().getEip(),
                "eip still points at the faulting instruction");
        assertTrue(handler.isLoaded(DATA0_P), "the handler loaded the page");
        int leaf = memory.readWord(PT + 0x01 * 4);
        assertTrue((leaf & Mmu.ENTRY_PRESENT) != 0, "the leaf is present now");
        assertEquals(0x7000, leaf & Mmu.FRAME_MASK, "the first pool frame");
        assertEventsContain("reg CR2 00000000 -> 00401000");

        cpu.step();
        assertEquals(0xBEEF, cpu.getRegisters().getEax(),
                "the repeated instruction reads the loaded page");
        assertEquals(CODE_V + 0x10, cpu.getRegisters().getEip());
    }

    // --- more pages than frames ---

    @Test
    void moreVirtualPagesThanFramesRunWithoutDataLoss() {
        fillSwapSlot(0, 0xBEEF);
        fillSwapSlot(1, 0x11110000);
        fillSwapSlot(2, 0x22220000);

        // Store into page 0: fault, load, repeat, store sets the D bit.
        cpu.getRegisters().setEax(0x1234);
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(DATA0_V).build());
        cpu.getRegisters().setEip(CODE_V);
        cpu.step();
        cpu.step();
        assertEquals(0x1234, memory.readWord(0x7000));

        // Page 1 faults: the pool is full, the dirty page 0 is swapped
        // out and the frame is reused.
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA1_V).build());
        cpu.getRegisters().setEip(CODE_V);
        cpu.step();
        cpu.step();
        assertEquals(0x11110000, cpu.getRegisters().getEax());

        // Page 2 faults: the clean page 1 is evicted without a swap out.
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA2_V).build());
        cpu.getRegisters().setEip(CODE_V);
        cpu.step();
        cpu.step();
        assertEquals(0x22220000, cpu.getRegisters().getEax());

        // Page 0 faults again: its written value survived in the swap.
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA0_V).build());
        cpu.getRegisters().setEip(CODE_V);
        cpu.step();
        cpu.step();
        assertEquals(0x1234, cpu.getRegisters().getEax(), "no data loss");
        // Page 2 had taken the frame page 0 left behind, so this reload
        // evicts page 1 and reuses its frame; the pool must not hand
        // out the frame page 2 occupies (see the page-fault handler tests).
        assertEquals(0x8000, handler.getFrameOf(DATA0_P),
                "the frame of the page evicted for this reload was reused");

        // The swap storage holds exactly what was written.
        assertEquals(SwapDevice.STATUS_OK, swap.pageIn(0, 0x9000));
        assertEquals(0x1234, memory.readWord(0x9000));
        assertEquals(SwapDevice.STATUS_OK, swap.pageIn(1, 0x9000));
        assertEquals(0x11110000, memory.readWord(0x9000),
                "the clean page was never written back, its slot is untouched");
    }

    @Test
    void pinnedPagesSurviveEviction() {
        memory.writeWord(0x5100, 0xCAFE);
        fillSwapSlot(0, 0xBEEF);
        fillSwapSlot(1, 0x11110000);
        fillSwapSlot(2, 0x22220000);
        for (int data : new int[] {DATA0_V, DATA1_V, DATA2_V, DATA0_V}) {
            load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                    .disp(data).build());
            cpu.getRegisters().setEip(CODE_V);
            cpu.step();
            cpu.step();
        }
        assertEquals(0x1000, handler.getFrameOf(CODE_P),
                "the code page still sits in its pinned frame");
        assertEquals(0x5000, handler.getFrameOf(STACK_P));
        assertEquals(0xCAFE, memory.readWord(0x5100), "the stack content survived");
        int codeLeaf = memory.readWord(PT + 0x00 * 4);
        assertTrue((codeLeaf & Mmu.ENTRY_PRESENT) != 0, "the code page is still mapped");
        int stackLeaf = memory.readWord(PT + 0x02 * 4);
        assertEquals(0x5000, stackLeaf & Mmu.FRAME_MASK,
                "the stack page is still mapped to its pinned frame");
        assertEquals(Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US,
                stackLeaf & (Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US),
                "the stack permissions are untouched (A/D may be set)");
    }

    // --- typed causes ---

    @Test
    void unknownPageGivesATypedCause() {
        // The leaf says swapped, but the handler never saw the page.
        mapLeafSwapped(0x41, 3);
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA4_V).build());
        cpu.getRegisters().setEip(CODE_V);
        UnservedPageFaultException fault = assertThrows(
                UnservedPageFaultException.class, cpu::step);
        assertEquals(UnservedPageFaultException.Cause.PAGE_NOT_KNOWN,
                fault.getReason());
        assertEquals(DATA4_V, fault.getFaultAddress());
        assertSame(fault, handler.getLastUnservedFault());
    }

    @Test
    void leafWithoutSwappedBitGivesATypedCause() {
        // Registered as swapped, but the leaf is plain zero.
        handler.defineSwappedPage(DATA3_P, 3, Mmu.ENTRY_RW | Mmu.ENTRY_US);
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA3_V).build());
        cpu.getRegisters().setEip(CODE_V);
        UnservedPageFaultException fault = assertThrows(
                UnservedPageFaultException.class, cpu::step);
        assertEquals(UnservedPageFaultException.Cause.PAGE_NOT_MAPPED,
                fault.getReason());
    }

    @Test
    void missingDirectoryEntryGivesATypedCause() {
        // Directory index 2 (0x00800000) is not present; the page is
        // registered, so the handler reaches the directory check.
        handler.defineSwappedPage(DATA5_V >>> 12, 3,
                Mmu.ENTRY_RW | Mmu.ENTRY_US);
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA5_V).build());
        cpu.getRegisters().setEip(CODE_V);
        UnservedPageFaultException fault = assertThrows(
                UnservedPageFaultException.class, cpu::step);
        assertEquals(UnservedPageFaultException.Cause.DIRECTORY_NOT_PRESENT,
                fault.getReason());
    }

    @Test
    void inconsistentBookkeepingGivesATypedCause() {
        // The handler knows the page as pinned, the leaf says swapped.
        handler.pinPage(DATA3_P, 0x9000, Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapLeafSwapped(0x31, 3);
        load(CODE_PHYS, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA3_V).build());
        cpu.getRegisters().setEip(CODE_V);
        UnservedPageFaultException fault = assertThrows(
                UnservedPageFaultException.class, cpu::step);
        assertEquals(UnservedPageFaultException.Cause.STATE_INCONSISTENT,
                fault.getReason());
    }

    @Test
    void handlerRejectsForeignVectorsAndBadPages() {
        assertThrows(IllegalArgumentException.class,
                () -> handler.handle(0, null, cpu.getRegisters()));
        assertThrows(IllegalArgumentException.class,
                () -> handler.pinPage(0x42, 0x9001, 0), "unaligned frame");
        assertThrows(IllegalArgumentException.class,
                () -> handler.defineSwappedPage(0x42, 9, 0), "slot out of range");
        assertFalse(handler.isLoaded(0x42), "nothing was registered");
        assertEquals(-2, handler.getFrameOf(0x42), "unknown page");
    }

    // --- helpers ---

    private void mapLeaf(int leafIndex, int value) {
        memory.writeWord(PT + leafIndex * 4, value);
    }

    /** A swapped leaf: P=0, bit 9 set, the slot in bits 31-12. */
    private void mapLeafSwapped(int leafIndex, int slot) {
        memory.writeWord(PT + leafIndex * 4,
                (slot << 12) | Mmu.ENTRY_SWAPPED
                        | Mmu.ENTRY_RW | Mmu.ENTRY_US);
    }

    /** Puts a word of content into a swap slot through the device. */
    private void fillSwapSlot(int slot, int value) {
        memory.writeWord(0x2000, value);
        assertEquals(SwapDevice.STATUS_OK, swap.pageOut(slot, 0x2000));
    }
}