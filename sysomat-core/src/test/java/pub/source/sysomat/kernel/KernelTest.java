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
import static org.junit.jupiter.api.Assertions.assertThrows;

import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.T386SxCpu;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.TrapFrame;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for the kernel of tasks T5.1 and T5.2: the boot-info page, the
 * process table, the process states and the context switch — both the
 * plain form and the form driven through a trap frame.
 */
class KernelTest {

    private static final int POOL_START = 0x2000;
    private static final int POOL_SIZE = 0x100000;
    private static final int SWAP_SLOTS = 32;
    private static final int MAX_PROCESSES = 4;

    private PhysicalMemory memory;
    private Registers registers;
    private Mmu mmu;
    private T386SxCpu cpu;
    private Tlb tlb;
    private Kernel kernel;

    @BeforeEach
    void setUp() {
        memory = new PhysicalMemory(64 * 1024);
        registers = new Registers();
        mmu = new Mmu(memory);
        cpu = new T386SxCpu(memory);
        tlb = mmu.getTlb();
        kernel = newKernel(MAX_PROCESSES);
    }

    private Kernel newKernel(int maxProcesses) {
        return new Kernel(registers, memory, mmu, cpu, new ConsoleDevice(),
                new pub.source.sysomat.scheduler.RoundRobinScheduler(),
                POOL_START, POOL_SIZE, SWAP_SLOTS, maxProcesses);
    }

    private static ProcessContext context(int cr3, int ksp, int eip, int esp) {
        ProcessContext context = new ProcessContext();
        context.setCr3(cr3);
        context.setKsp(ksp);
        context.setEip(eip);
        context.setEsp(esp);
        return context;
    }

    // --- boot info ---

    @Test
    void bootInfoCarriesTheMachineShape() {
        BootInfo info = kernel.getBootInfo();
        assertEquals(POOL_START, info.getPoolStart());
        assertEquals(POOL_SIZE, info.getPoolSize());
        assertEquals(SWAP_SLOTS, info.getSwapSlots());
        assertEquals(MAX_PROCESSES, info.getMaxProcesses());
        assertEquals(1, info.getFirstPid());
        // the header sits in the physical boot-info frame
        assertEquals(POOL_START, memory.readWord(BootInfo.FRAME + BootInfo.POOL_START));
    }

    @Test
    void processCreationRecordsCr3PerPid() {
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x1000, 0x8000));
        assertEquals(1, a.getPid());
        assertEquals(2, b.getPid());
        assertEquals(0x3000, kernel.getBootInfo().getCr3(1));
        assertEquals(0x5000, kernel.getBootInfo().getCr3(2));
        assertEquals(0, kernel.getBootInfo().getCr3(3), "no process yet");
    }

    @Test
    void terminateClearsCr3Entry() {
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x1000, 0x8000));
        assertEquals(0x3000, kernel.getBootInfo().getCr3(1));
        assertEquals(0x5000, kernel.getBootInfo().getCr3(2));
        kernel.terminate(a, 0, 0);
        assertEquals(0, kernel.getBootInfo().getCr3(1),
                "cr3 cleared after terminate");
        assertEquals(0x5000, kernel.getBootInfo().getCr3(2),
                "other process cr3 unchanged");
    }

    @Test
    void processTableEnforcesTheLimit() {
        assertThrows(IllegalStateException.class,
                () -> {
                    for (int i = 0; i <= MAX_PROCESSES; i++) {
                        kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
                    }
                },
                "the (max+1)-th process is refused");
        assertThrows(IllegalArgumentException.class,
                () -> kernel.getBootInfo().setCr3(MAX_PROCESSES + 1, 0x3000));
    }

    // --- context switch ---

    @Test
    void contextSwitchSavesAndRestoresTheFullState() {
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));

        kernel.switchTo(a);
        assertEquals(a, kernel.getRunning());
        assertEquals(ProcessState.RUNNING, a.getState());

        // process a runs and touches the register file
        registers.setEax(11);
        registers.setEbx(22);
        registers.setEcx(33);
        registers.setEdx(44);
        registers.setEbp(55);
        registers.setEip(0x1050);
        registers.setEflags(0x202);

        kernel.switchTo(b);
        assertEquals(b, kernel.getRunning());
        assertEquals(ProcessState.READY, a.getState());
        assertEquals(ProcessState.RUNNING, b.getState());
        // b's context is live, a's is saved
        assertEquals(0x5000, registers.getCr3());
        assertEquals(0x6000, registers.getKsp());
        assertEquals(0x2000, registers.getEip());
        assertEquals(0x9000, registers.getEsp());
        assertEquals(0, registers.getEax());

        kernel.switchTo(a);
        assertEquals(a, kernel.getRunning());
        assertEquals(11, registers.getEax());
        assertEquals(22, registers.getEbx());
        assertEquals(33, registers.getEcx());
        assertEquals(44, registers.getEdx());
        assertEquals(55, registers.getEbp());
        assertEquals(0x1050, registers.getEip());
        assertEquals(0x8000, registers.getEsp());
        assertEquals(0x202, registers.getEflags());
        assertEquals(0x3000, registers.getCr3());
        assertEquals(0x4000, registers.getKsp());
    }

    @Test
    void cr3ChangeFlushesTheTlb() {
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));
        kernel.switchTo(a);
        long before = tlb.getFlushCount();

        kernel.switchTo(b);
        assertEquals(before + 1, tlb.getFlushCount(),
                "the page-directory change flushes the TLB");

        kernel.switchTo(b);
        assertEquals(before + 1, tlb.getFlushCount(),
                "the same directory does not flush again");
    }

    /**
     * Maps virtual address {@code 0x00400000} (directory index 1,
     * table index 0) to {@code frame} in the address space whose page
     * directory is at {@code directory}, with the page table at
     * {@code table}.
     */
    private static void mapFirstPage(PhysicalMemory memory, int directory,
            int table, int frame) {
        memory.writeWord(directory + 4, table | Mmu.ENTRY_PRESENT);
        memory.writeWord(table, frame | Mmu.ENTRY_PRESENT);
    }

    @Test
    void switchToReloadsTheTlbSoTheNextTranslationDoesNotFlushAgain() {
        // Two address spaces that both map 0x00400000, so a translation
        // can prime the TLB under each cr3.
        mapFirstPage(memory, 0x3000, 0x7000, 0x9000);
        mapFirstPage(memory, 0x5000, 0x8000, 0xA000);
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));

        kernel.switchTo(a);
        assertEquals(0x9000, mmu.translateAddress(0x00400000, 0,
                registers.getCr3(), false), "priming translation under a");
        long flushesAfterPriming = tlb.getFlushCount();

        kernel.switchTo(b);
        assertEquals(flushesAfterPriming + 1, tlb.getFlushCount(),
                "the switch reloads cr3 with exactly one flush");

        assertEquals(0xA000, mmu.translateAddress(0x00400000, 0,
                registers.getCr3(), false), "translation under b");
        assertEquals(flushesAfterPriming + 1, tlb.getFlushCount(),
                "the reloaded cr3 is adopted; the next lookup must not"
                        + " count a second, lazy flush");
    }

    @Test
    void switchThroughTrapFrameTakesUserStateFromTheFrame() {
        // A ring-switch trap frame of process a at a kernel-stack base:
        // the live esp/eflags are the kernel-side values, the
        // interrupted user state sits in the frame.
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));
        kernel.switchTo(a);

        int frameBase = 0x3F00;
        memory.writeWord(frameBase, 0x1020);        // eip: after the int
        memory.writeWord(frameBase + 4, Registers.USER_CS);
        memory.writeWord(frameBase + 8, 0x200);     // eflags at entry (no IF)
        memory.writeWord(frameBase + 12, 0x7FF0);   // saved user esp
        memory.writeWord(frameBase + 16, Registers.USER_SS);
        TrapFrame frame = new TrapFrame(memory, frameBase, 0x81, true, -1);

        // live state during delivery: the continuation eip (as the int
        // leaves it) plus the kernel-side esp/eflags
        registers.setEip(0x1020);
        registers.setEsp(0x3EEC);
        registers.setEflags(0x2);

        kernel.switchTo(b, frame);

        // a's context took the user state from the frame; the entry
        // flags carry no IF (interrupts are off on delivery)
        assertEquals(0x7FF0, a.getContext().getEsp());
        assertEquals(0x200, a.getContext().getEflags());
        assertEquals(0x1020, a.getContext().getEip());
        // the frame now resumes b after the implicit iret; b's context
        // has default flags, so the resumed value carries only IF — the
        // kernel does the sti ring 3 cannot (T5.2)
        assertEquals(0x2000, frame.getEip());
        assertEquals(0x9000, frame.getSavedEsp());
        assertEquals(0x200, frame.getEflags());
    }

    @Test
    void terminatedProcessesRefuseSwitchesAndClearRunning() {
        Process a = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process b = kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));
        kernel.switchTo(a);

        kernel.terminate(a);
        assertEquals(ProcessState.TERMINATED, a.getState());
        assertNull(kernel.getRunning(), "the terminated process is not running");

        assertThrows(IllegalStateException.class, () -> kernel.switchTo(a),
                "a terminated process cannot run");
        assertThrows(IllegalArgumentException.class, () -> kernel.switchTo(null));

        kernel.switchTo(b);
        assertEquals(b, kernel.getRunning());
    }

    @Test
    void resetClearsTheTableAndTheCr3Entries() {
        kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));
        assertEquals(2, kernel.getTable().size());

        kernel.reset();
        assertEquals(0, kernel.getTable().size());
        assertNull(kernel.getRunning());
        assertEquals(0, kernel.getBootInfo().getCr3(1));
        assertEquals(0, kernel.getBootInfo().getCr3(2));
        assertEquals(POOL_START, kernel.getBootInfo().getPoolStart(),
                "the header survives the reset");

        Process fresh = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        assertEquals(1, fresh.getPid(), "identifiers start over");
    }

    @Test
    void constructorAndProcessValidateArguments() {
        pub.source.sysomat.scheduler.RoundRobinScheduler sched =
                new pub.source.sysomat.scheduler.RoundRobinScheduler();
        assertThrows(IllegalArgumentException.class,
                () -> new Kernel(null, memory, mmu, cpu, new ConsoleDevice(),
                        sched, POOL_START, POOL_SIZE, SWAP_SLOTS,
                        MAX_PROCESSES));
        assertThrows(IllegalArgumentException.class,
                () -> new Kernel(registers, memory, mmu, null,
                        new ConsoleDevice(), sched, POOL_START, POOL_SIZE,
                        SWAP_SLOTS, MAX_PROCESSES));
        assertThrows(IllegalArgumentException.class,
                () -> new Kernel(registers, memory, mmu, cpu, null,
                        sched, POOL_START, POOL_SIZE, SWAP_SLOTS,
                        MAX_PROCESSES));
        assertThrows(IllegalArgumentException.class,
                () -> new Kernel(registers, memory, mmu, cpu,
                        new ConsoleDevice(), null, POOL_START, POOL_SIZE,
                        SWAP_SLOTS, MAX_PROCESSES));
        assertThrows(IllegalArgumentException.class,
                () -> newKernel(0));
        assertThrows(IllegalArgumentException.class,
                () -> new Process(0, new ProcessContext()));
        assertThrows(IllegalArgumentException.class,
                () -> new Process(1, null));
    }

    @Test
    void sameRingFrameSwitchedToRing3TargetNormalizesCsAndSavedEsp() {
        // Issue #197: A same-ring trap frame (ringSwitch=false, cs=KERNEL_CS)
        // dispatched to a ring-3 target must be normalized so that
        // restoreFromFrame resumes with CPL 3 and the user esp.
        Process ring0Source = kernel.addProcess(context(0x3000, 0x4000, 0x1000, 0x8000));
        Process ring3Target = kernel.addProcess(context(0x5000, 0x6000, 0x2000, 0x9000));
        kernel.switchTo(ring0Source);

        // Simulate a same-ring delivery: ringSwitch=false, cs=KERNEL_CS
        int frameBase = 0x3F00;
        memory.writeWord(frameBase, 0x1020);        // eip
        memory.writeWord(frameBase + 4, Registers.KERNEL_CS); // cs = ring 0
        memory.writeWord(frameBase + 8, 0x200);     // eflags
        // same-ring frame has NO savedEsp/savedSs fields
        TrapFrame frame = new TrapFrame(memory, frameBase, 0x81, false, -1);

        registers.setEip(0x1020);
        registers.setEsp(0x3EEC);
        registers.setEflags(0x2);
        registers.setCpl(0); // ring 0 source

        kernel.switchTo(ring3Target, frame);

        // The frame must be normalized for the ring-3 target:
        // cs should be USER_CS and the frame should provide the user esp
        assertEquals(Registers.USER_CS, frame.getCs(),
                "cs must be normalized to USER_CS for ring-3 target");
        assertEquals(0x9000, frame.getTargetEsp(),
                "target esp must be stored in the frame");
        assertEquals(0x2000, frame.getEip(),
                "eip must be the target's eip");
    }
}