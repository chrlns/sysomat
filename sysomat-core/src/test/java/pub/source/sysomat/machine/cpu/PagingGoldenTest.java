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
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.TimerDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.MmuBus;
import pub.source.sysomat.machine.mmu.Tlb;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Golden tests for the paging integration of task T3.1 (AGENTS.md
 * sections 4.3, 4.4 and 4.6): paged code and data, #PF with error code
 * and {@code cr2}, U/S and R/W including the ring-0 behaviour, the A/D
 * bits, straddling accesses without partial effect, MMIO protection
 * (console from ring 3, timer not) and the control register
 * instructions.
 *
 * <p>Virtual layout of these tests: code at 0x00400000 (physical
 * 0x1000), data at 0x00401000 (physical 0x2000), user stack at
 * 0x00402000 (physical 0x5000), the IDT at 0x00403000 (physical
 * 0x6000) and the kernel stack at 0xC0002000 (physical 0x7000). The
 * page directory sits at physical 0x3000, the page table at physical
 * 0x4000. The IDT page is mapped user-accessible: Teneon T386-SX reads gate
 * entries at the current privilege level (see {@code docs/ISA.md}).</p>
 */
class PagingGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;
    private static final int EBX = 1;

    private static final int PD = 0x3000;
    private static final int PT = 0x4000;
    /** Second page table, for the MMIO device pages. */
    private static final int PT2 = 0x8000;
    /** Third page table, for the identity pages of the cr0 test. */
    private static final int PT3 = 0x9000;
    private static final int CODE_V = 0x00400000;
    private static final int DATA_V = 0x00401000;
    private static final int STACK_V = 0x00402000;
    private static final int STACK_TOP = 0x00402F00;
    private static final int IDT_V = 0x00403000;
    private static final int KSTACK_V = 0xC0002000;
    private static final int KSTACK_TOP = 0xC0002F00;
    private static final int TIMER_MMIO = 0xF0000000;
    private static final int CONSOLE_MMIO = 0xF0001000;

    private static final int CR0_CODE = 12;
    private static final int CR3_CODE = 14;

    private DeviceSpace deviceSpace;
    private TimerDevice timer;
    private ConsoleDevice console;
    private MmuBus mmuBus;

    @BeforeEach
    @Override
    void setUpMachine() {
        super.setUpMachine();
        deviceSpace = new DeviceSpace();
        timer = new TimerDevice();
        console = new ConsoleDevice();
        deviceSpace.addDevice(timer);
        deviceSpace.addDevice(console);
        Registers registers = new Registers();
        DeviceBus deviceBus = new DeviceBus(memory, deviceSpace);
        mmuBus = new MmuBus(deviceBus, registers);
        cpu = new T386SxCpu(mmuBus, deviceSpace, registers);
        cpu.addCpuListener(event -> events.add(event.describe()));
    }

    // --- basic paged access ---

    @Test
    void pagedCodeAndDataWork() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        memory.writeWord(0x2000, 0x2A);
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        assertEquals(0x2A, cpu.getRegisters().getEax());
        assertEquals(CODE_V + 0x10, cpu.getRegisters().getEip());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void unmappedAccessCrashesMachine() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        // reads DATA_V, which is not mapped
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals(DATA_V, cpu.getRegisters().getCr2(), "cr2 names the address");
        assertEquals(CODE_V, cpu.getRegisters().getEip(),
                "eip still points at the faulting instruction");
    }

    @Test
    void unmappedCodePageFaultsOnFetch() {
        // nothing is mapped: the instruction fetch itself faults
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);

        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals(CODE_V, cpu.getRegisters().getCr2(),
                "cr2 names the fetch address");
        assertEquals(CODE_V, cpu.getRegisters().getEip(),
                "the fetch fault is precise");
    }

    // --- #PF error codes and cr2 through a Java handler ---

    @Test
    void javaHandlerSeesPageFaultErrorCodeAndCr2() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        // DATA_V stays unmapped: the write below faults
        mapPage(STACK_V, 0x5000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setEsp(STACK_TOP);

        List<Integer> errorCodes = new ArrayList<>();
        List<Integer> cr2Values = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) -> {
            errorCodes.add(frame.getErrorCode());
            cr2Values.add(registers.getCr2());
            frame.setEip(frame.getEip() + 0x10); // skip the faulting instruction
        });

        // write to the unmapped DATA_V from ring 0
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(DATA_V).build());
        load(0x1010, InstrBuilder.of(OpCodes.NOP).build());
        cpu.step();

        assertEquals(List.of(2), errorCodes, "write, ring 0, not present");
        assertEquals(List.of(DATA_V), cr2Values, "cr2 was set before delivery");
        assertEquals(CODE_V + 0x10, cpu.getRegisters().getEip(),
                "the handler skipped the faulting instruction");
        assertEquals(CpuState.RUNNING, cpu.getState());
        // Issue #45: cr2 is written first, then the delivery event,
        // then the trap frame writes on the stack.
        assertTrue(events.get(0).startsWith("reg CR2"),
                "cr2 is written before the delivery event");
        assertEquals("exception vector=14 error=00000002 returnEIP=00400000",
                events.get(1), "the delivery event precedes the trap frame");
        assertTrue(events.get(2).startsWith("write [00402EFC]"),
                "the first trap frame write follows the delivery event");
    }

    // --- U/S and R/W ---

    @Test
    void ring3ReadsUserPage() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        memory.writeWord(0x2000, 0x2A);
        enablePaging(PD);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        assertEquals(0x2A, cpu.getRegisters().getEax());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void ring3KernelPageFaultsAsProtectionViolation() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        // DATA_V is a kernel page (no U/S)
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);

        List<Integer> errorCodes = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) ->
                errorCodes.add(frame.getErrorCode()));

        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());
        cpu.step();

        assertEquals(List.of(5), errorCodes,
                "read from ring 3: protection (bit 0) and ring (bit 2)");
        assertEquals(DATA_V, cpu.getRegisters().getCr2());
        assertEquals(CpuState.RUNNING, cpu.getState(),
                "the Java handler rescued the machine");
        assertEquals(3, cpu.getRegisters().getCpl(),
                "the ring switch of the delivery is undone by the restore");
    }

    @Test
    void ring3WriteToReadOnlyPageFaultsButReadWorks() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US); // no R/W
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);

        List<Integer> errorCodes = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) ->
                errorCodes.add(frame.getErrorCode()));

        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE_V);
        // read first: a read-only user page may be read
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());
        cpu.step();
        assertEquals(CpuState.RUNNING, cpu.getState());

        // now the write faults
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(DATA_V).build());
        cpu.step();
        assertEquals(List.of(7), errorCodes,
                "write from ring 3: protection, write and ring bits");
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void ring0IgnoresReadWriteBit() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US); // no R/W
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        cpu.getRegisters().setEax(0x33);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        assertEquals(0x33, memory.readWord(0x2000),
                "ring 0 writes the read-only page, like the 80386");
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    // --- A/D bits ---

    @Test
    void cpuAccessSetsAccessedAndDirtyBits() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());
        load(0x1010, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step(); // read: sets A on the data page
        int dataLeaf = leafEntry(DATA_V);
        assertTrue((dataLeaf & Mmu.ENTRY_ACCESSED) != 0, "A set by the read");
        assertTrue((dataLeaf & Mmu.ENTRY_DIRTY) == 0, "D untouched by the read");
        assertTrue((directoryEntry(DATA_V) & Mmu.ENTRY_ACCESSED) != 0,
                "directory A set by the data access");
        assertTrue((directoryEntry(DATA_V) & Mmu.ENTRY_DIRTY) == 0,
                "directory D untouched by the read");

        cpu.step(); // write: sets A and D
        dataLeaf = leafEntry(DATA_V);
        assertTrue((dataLeaf & Mmu.ENTRY_ACCESSED) != 0, "A still set");
        assertTrue((dataLeaf & Mmu.ENTRY_DIRTY) != 0, "D set by the write");
        assertTrue((directoryEntry(DATA_V) & Mmu.ENTRY_DIRTY) == 0,
                "directory D remains untouched by the write");
        // the code page was fetched: its A bit is set too
        assertTrue((leafEntry(CODE_V) & Mmu.ENTRY_ACCESSED) != 0,
                "instruction fetch sets A");
        assertTrue((directoryEntry(CODE_V) & Mmu.ENTRY_ACCESSED) != 0,
                "instruction fetch sets directory A");
    }

    // --- straddling accesses ---

    @Test
    void straddlingWriteReachesBothPages() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag()
                .imm(0x11223344).build());
        // the write at the last bytes of the code page straddles into DATA_V
        load(0x1010, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(CODE_V + 0xFFE).build());

        cpu.step();
        cpu.step();
        // little endian: 44 33 land at the end of the code page's frame,
        // 22 11 at the start of the data page's frame
        assertEquals(0x44, memory.readByte(0x1FFE), "byte 0 in the first page");
        assertEquals(0x33, memory.readByte(0x1FFF), "byte 1 in the first page");
        assertEquals(0x22, memory.readByte(0x2000), "byte 2 in the second page");
        assertEquals(0x11, memory.readByte(0x2001), "byte 3 in the second page");
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void straddlingFaultHasNoPartialEffect() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        // DATA_V unmapped: the straddling write must not touch the first page
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag()
                .imm(0x11223344).build());
        load(0x1010, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(CODE_V + 0xFFE).build());

        cpu.step();
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals(0, memory.readWord(0x1FFE),
                "no partial write into the first page");
    }

    // --- MMIO protection ---

    @Test
    void ring3WritesTheConsoleThroughPagedMmio() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        // the console page maps to its device address and is user-accessible
        mapPageIn(CONSOLE_MMIO, CONSOLE_MMIO, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW
                | Mmu.ENTRY_US, PT2);
        enablePaging(PD);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag().imm('!')
                .build());
        load(0x1010, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(CONSOLE_MMIO).build());

        cpu.step();
        cpu.step();
        assertEquals("!", console.getOutputText());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void ring3TimerMmioFaultsAsProtectionViolation() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        // the timer page maps to its device address and is kernel-only
        mapPageIn(TIMER_MMIO, TIMER_MMIO, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW, PT2);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);

        List<Integer> errorCodes = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) ->
                errorCodes.add(frame.getErrorCode()));

        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(TIMER_MMIO).build());
        cpu.step();

        assertEquals(List.of(5), errorCodes,
                "timer MMIO from ring 3 is a protection violation");
        assertEquals(TIMER_MMIO, cpu.getRegisters().getCr2());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    // --- illegal bus accesses ---

    @Test
    void ring3ByteMmioStoreRaisesGeneralProtection() {
        List<Integer> vectors = new ArrayList<>();
        List<Integer> errorCodes = new ArrayList<>();
        List<Integer> faultingEips = new ArrayList<>();
        prepareRing3GeneralProtectionHandler(vectors, errorCodes, faultingEips);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_RM_R).reg(8).mode(1)
                .disp(CONSOLE_MMIO).build());

        cpu.step();

        assertEquals(List.of(13), vectors);
        assertEquals(List.of(0), errorCodes);
        assertEquals(List.of(CODE_V), faultingEips,
                "the byte store faults at its original eip");
        assertEquals(CODE_V + 0x10, cpu.getRegisters().getEip(),
                "the test handler skips the faulting instruction");
        assertEquals(CpuState.RUNNING, cpu.getState());
        assertEquals("", console.getOutputText(),
                "the illegal byte store does not reach the console");
    }

    @Test
    void unalignedMmioWordAccessesRaiseGeneralProtection() {
        List<Integer> vectors = new ArrayList<>();
        List<Integer> errorCodes = new ArrayList<>();
        List<Integer> faultingEips = new ArrayList<>();
        prepareRing3GeneralProtectionHandler(vectors, errorCodes, faultingEips);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(CONSOLE_MMIO + 2).build());
        load(0x1010, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(CONSOLE_MMIO + 2).build());

        cpu.step();
        cpu.step();

        assertEquals(List.of(13, 13), vectors,
                "both the read and the write are #GP");
        assertEquals(List.of(0, 0), errorCodes);
        assertEquals(List.of(CODE_V, CODE_V + 0x10), faultingEips,
                "each unaligned access is precise");
        assertEquals(CODE_V + 0x20, cpu.getRegisters().getEip());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    // --- paging infrastructure failures (issue #7) ---

    @Test
    void missingFrameDeliversDoubleFaultNotPageFault() {
        prepareMissingFrameFault();
        List<Integer> doubleFaultVectors = new ArrayList<>();
        List<Integer> errorCodes = new ArrayList<>();
        List<Integer> faultingEips = new ArrayList<>();
        List<Integer> pageFaultVectors = new ArrayList<>();
        cpu.registerInterruptHandler(8, 0, (vector, frame, registers) -> {
            doubleFaultVectors.add(vector);
            errorCodes.add(frame.getErrorCode());
            faultingEips.add(frame.getEip());
        });
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) ->
                pageFaultVectors.add(vector));

        cpu.step();

        assertEquals(List.of(8), doubleFaultVectors);
        assertEquals(List.of(0), errorCodes);
        assertEquals(List.of(CODE_V), faultingEips,
                "the infrastructure fault is precise");
        assertEquals(List.of(), pageFaultVectors,
                "the ordinary page-fault handler must not diagnose this as P=0");
        assertEquals(0x12345678, cpu.getRegisters().getCr2(),
                "#DF does not overwrite the #PF fault address");
        assertEquals(CpuState.CRASHED, cpu.getState(),
                "the existing terminal #DF behavior is preserved");
    }

    @Test
    void missingFrameWithoutDoubleFaultHandlerCrashesMachine() {
        prepareMissingFrameFault();

        cpu.step();

        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals(CODE_V, cpu.getRegisters().getEip());
        assertEquals(0x12345678, cpu.getRegisters().getCr2());
    }

    // --- control register instructions ---

    @Test
    void movControlRegistersRoundTripInRing0() {
        cpu.getRegisters().setEax(PD);
        cpu.getRegisters().setEip(CODE);
        // mov cr3, eax
        load(CODE, InstrBuilder.of(OpCodes.MOV_R_RM).reg(CR3_CODE).mode(0)
                .base(0).build());
        // mov eax, 0
        load(CODE + 0x10, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag()
                .imm(0).build());
        // mov eax, cr3
        load(CODE + 0x20, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(0)
                .base(CR3_CODE).build());

        cpu.step();
        assertEquals(PD, cpu.getRegisters().getCr3());
        cpu.step();
        assertEquals(0, cpu.getRegisters().getEax());
        cpu.step();
        assertEquals(PD, cpu.getRegisters().getEax());
        assertEvents(
                "reg CR3 00000000 -> 00003000",
                "reg EIP 00001000 -> 00001010",
                "reg EAX 00003000 -> 00000000",
                "reg EIP 00001010 -> 00001020",
                "reg EAX 00000000 -> 00003000",
                "reg EIP 00001020 -> 00001030");
    }

    @Test
    void movCr0EnablesPagingForFollowingFetches() {
        // The instructions run with PG still off, so the first page is
        // identity-mapped: after the cr0 write the register-indirect
        // jump reaches the paged code at 0x00400000 (physical 0x1000).
        mapPageIn(0x00000000, 0x00000000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW, PT3);
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        memory.writeWord(0x2000, 0x2A);
        cpu.getRegisters().setCr3(PD);
        cpu.getRegisters().setEip(0x00000000);
        // mov eax, CR0_PG
        load(0x0000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag()
                .imm(Registers.CR0_PG).build());
        // mov cr0, eax
        load(0x0010, InstrBuilder.of(OpCodes.MOV_R_RM).reg(CR0_CODE).mode(0)
                .base(EAX).build());
        // mov ebx, CODE_V
        load(0x0020, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EBX).immFlag()
                .imm(CODE_V).build());
        // jmp ebx
        load(0x0030, InstrBuilder.of(OpCodes.JMP).reg(EBX).build());
        // mov eax, [DATA_V]
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        cpu.step();
        assertEquals(Registers.CR0_PG, cpu.getRegisters().getCr0());
        cpu.step(); // load the jump target
        cpu.step(); // the jump, now through the MMU
        cpu.step(); // the paged fetch and the paged read
        assertEquals(0x2A, cpu.getRegisters().getEax(),
                "the fetch after the cr0 write goes through the MMU");
        assertEquals(CpuState.RUNNING, cpu.getState());
        assertEvents(
                "reg EAX 00000000 -> 80000000",
                "reg EIP 00000000 -> 00000010",
                "reg CR0 00000000 -> 80000000",
                "reg EIP 00000010 -> 00000020",
                "reg EBX 00000000 -> 00400000",
                "reg EIP 00000020 -> 00000030",
                "reg EIP 00000030 -> 00400000",
                "read [00401000] size=4 value=0000002A",
                "reg EAX 80000000 -> 0000002A",
                "reg EIP 00400000 -> 00400010");
    }

    @Test
    void movControlRegisterInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.MOV_R_RM).reg(CR3_CODE).mode(0)
                .base(0).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    @Test
    void controlRegisterCannotBeAnAddressBase() {
        cpu.getRegisters().setEip(CODE);
        // mov eax, [cr3 + 0]: invalid base register code
        load(CODE, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(2)
                .base(CR3_CODE).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    // --- TLB (task T3.2) ---

    @Test
    void repeatedPagedAccessHitsTheTlb() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        memory.writeWord(0x2000, 0x2A);
        enablePaging(PD);
        cpu.getRegisters().setEip(CODE_V);
        // mov eax, [DATA_V]
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());
        // mov ebx, [DATA_V]
        load(0x1010, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EBX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        cpu.step();
        // Per instruction, the fetch reads four words of the code page:
        // the first is a miss, the next three hit. The data access adds
        // one miss (step 1) or one hit (step 2).
        Tlb tlb = mmuBus.getMmu().getTlb();
        assertEquals(2, tlb.getMissCount(), "code page and data page");
        assertEquals(8, tlb.getHitCount(),
                "3 fetch hits + 4 fetch hits + 1 data hit");
        assertEquals(0x2A, cpu.getRegisters().getEax());
        assertEquals(0x2A, cpu.getRegisters().getEbx());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    // --- nested fault guard ---

    @Test
    void faultDuringFramePushCrashesMachine() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        // the stack page stays unmapped: building the trap frame faults
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setEsp(STACK_TOP); // unmapped!

        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) -> {
            throw new IllegalStateException("must not run");
        });
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());

        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState(),
                "the nested fault cascades to #DF and crashes");
    }

    // --- precise exceptions on faulting writes (issue #6) ---

    @Test
    void faultingPushLeavesNoPartialStateAndRestarts() {
        // A ring-3 push onto an unmapped user stack page faults. The
        // frame goes to the mapped kernel stack; the handler demands
        // the user stack page. esp must not have moved, so the
        // restarted push writes to the correct address (issue #6).
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPageIn(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW, PT2);
        // STACK_V stays unmapped: the user stack page is demanded
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(STACK_TOP);
        cpu.getRegisters().setEax(0x1234);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.PUSH).reg(EAX).build());
        load(0x1010, InstrBuilder.of(OpCodes.NOP).build());

        List<Integer> faultAddresses = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) -> {
            faultAddresses.add(registers.getCr2());
            // Serve the fault: map the demanded page, leave the frame
            // untouched so the push restarts.
            mapPage(STACK_V, 0x5000,
                    Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        });

        cpu.step();
        assertEquals(List.of(STACK_TOP - 4), faultAddresses,
                "cr2 names the faulting stack write");
        assertEquals(STACK_TOP, cpu.getRegisters().getEsp(),
                "esp is not committed by the faulting push");
        assertEquals(CODE_V, cpu.getRegisters().getEip(), "eip points at the push");
        assertEquals(3, cpu.getRegisters().getCpl());

        cpu.step(); // the restarted push now succeeds
        assertEquals(STACK_TOP - 4, cpu.getRegisters().getEsp());
        assertEquals(0x1234, memory.readWord(0x5000 + (STACK_TOP - 4 - STACK_V)),
                "the restarted push writes to the correct address");
        assertEquals(CODE_V + 0x10, cpu.getRegisters().getEip());
    }

    @Test
    void faultingCallLeavesNoPartialStateAndRestartsAfterIret() {
        // The call pushes its return address onto an unmapped user
        // stack. The Java handler serves the #PF and performs the same
        // implicit iret as a guest handler: esp and eip must still describe
        // the original call, so the next step repeats the complete call.
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPageIn(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW, PT2);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(STACK_TOP);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.CALL).immFlag().imm(0x10).build());
        load(0x1020, InstrBuilder.of(OpCodes.NOP).build());

        List<Integer> faultAddresses = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) -> {
            faultAddresses.add(registers.getCr2());
            mapPage(STACK_V, 0x5000,
                    Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        });

        cpu.step();
        assertEquals(List.of(STACK_TOP - 4), faultAddresses);
        assertEquals(STACK_TOP, cpu.getRegisters().getEsp(),
                "the faulting return-address push does not commit esp");
        assertEquals(CODE_V, cpu.getRegisters().getEip());
        assertEquals(3, cpu.getRegisters().getCpl());

        cpu.step(); // the restarted call pushes and jumps to CODE_V + 0x20
        assertEquals(STACK_TOP - 4, cpu.getRegisters().getEsp());
        assertEquals(CODE_V + 0x10,
                memory.readWord(0x5000 + (STACK_TOP - 4 - STACK_V)),
                "the repeated call writes its return address");
        assertEquals(CODE_V + 0x20, cpu.getRegisters().getEip());
    }

    @Test
    void faultingAluWriteBackKeepsEntryFlags() {
        // add [DATA_V], eax on a read-only user page: the read
        // succeeds, the write-back faults. The flags must still show
        // the entry values, not post-instruction ones (issue #6).
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x2000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPageIn(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW, PT2);
        memory.writeWord(0x2000, 5);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(STACK_TOP);
        cpu.getRegisters().setEax(7);
        cpu.getRegisters().setEflags(Registers.FLAG_ZF);
        cpu.getRegisters().setEip(CODE_V);
        load(0x1000, InstrBuilder.of(OpCodes.ADD).reg(EAX).mode(1)
                .disp(DATA_V).build());

        List<Integer> errorCodes = new ArrayList<>();
        cpu.registerInterruptHandler(14, 0, (vector, frame, registers) ->
                errorCodes.add(frame.getErrorCode()));

        cpu.step();
        assertEquals(List.of(7), errorCodes, "protection, write, ring 3");
        assertEquals(DATA_V, cpu.getRegisters().getCr2());
        assertEquals(Registers.FLAG_ZF, cpu.getRegisters().getEflags(),
                "the entry flags survive the faulting write-back");
        assertEquals(CODE_V, cpu.getRegisters().getEip(), "eip points at the add");
        assertEquals(5, memory.readWord(0x2000), "the destination is unchanged");
    }

    // --- helpers ---

    /**
     * Maps a working code page, IDT and stack, but maps DATA_V to a
     * physical frame outside the 64 KiB RAM. The first data access thus
     * reaches the physical-backing classification of MmuBus.
     */
    private void prepareMissingFrameFault() {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(DATA_V, 0x20000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(STACK_V, 0x5000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setEsp(STACK_TOP);
        cpu.getRegisters().setEip(CODE_V);
        cpu.getRegisters().setCr2(0x12345678);
        load(0x1000, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(DATA_V).build());
    }

    /**
     * Maps a minimal ring-3 machine and records #GP deliveries. The
     * handler skips each faulting instruction so a test can execute a
     * following instruction after the first fault.
     */
    private void prepareRing3GeneralProtectionHandler(
            List<Integer> vectors, List<Integer> errorCodes,
            List<Integer> faultingEips) {
        mapPage(CODE_V, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPageIn(CONSOLE_MMIO, CONSOLE_MMIO, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW
                | Mmu.ENTRY_US, PT2);
        mapPage(IDT_V, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapPage(KSTACK_V, 0x7000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        enablePaging(PD);
        cpu.getRegisters().setIdtr(IDT_V);
        cpu.getRegisters().setKsp(KSTACK_TOP);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE_V);
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) -> {
            vectors.add(vector);
            errorCodes.add(frame.getErrorCode());
            faultingEips.add(frame.getEip());
            frame.setEip(frame.getEip() + 0x10);
        });
    }

    private void mapPage(int virtualBase, int physicalBase, int leafFlags) {
        mapPageIn(virtualBase, physicalBase, leafFlags, PT);
    }

    /**
     * Maps a virtual page through an explicit page table. Pages of
     * different regions (user, MMIO, identity) use different tables so
     * their leaf slots cannot collide.
     */
    private void mapPageIn(int virtualBase, int physicalBase, int leafFlags,
            int tableBase) {
        memory.writeWord(PD + ((virtualBase >>> 22) & 0x3FF) * 4,
                tableBase | Mmu.ENTRY_PRESENT);
        memory.writeWord(tableBase + ((virtualBase >>> 12) & 0x3FF) * 4,
                physicalBase | leafFlags);
    }

    private void enablePaging(int cr3) {
        cpu.getRegisters().setCr3(cr3);
        cpu.getRegisters().setCr0(Registers.CR0_PG);
    }

    private int directoryEntry(int virtualBase) {
        return memory.readWord(PD + ((virtualBase >>> 22) & 0x3FF) * 4);
    }

    private int leafEntry(int virtualBase) {
        return memory.readWord(PT + ((virtualBase >>> 12) & 0x3FF) * 4);
    }
}