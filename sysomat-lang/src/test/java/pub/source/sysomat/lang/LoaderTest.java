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
package pub.source.sysomat.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.devices.KeyboardEvent;
import org.junit.jupiter.api.Test;

/**
 * Tests for the loader of tasks T4.2 and T5.2 (AGENTS.md sections 4.4
 * and 4.6): the initial state is correct, a ring-3 program runs its
 * syscalls (write, exit), the segment contents arrive in memory
 * unchanged, and the page permissions hold — a faulting process ends
 * with a visible cause and the machine stops when the last process is
 * gone.
 */
class LoaderTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int TIMER_MMIO = 0xF0000000;
    private static final int KERNEL_MAP = 0xC0000000;

    private final Assembler assembler = new Assembler();

    private Loader loaderWith(Program program) {
        Loader loader = new Loader(RAM);
        loader.load(program);
        return loader;
    }

    /** Runs until the machine stops (all processes ended) or faults. */
    private void runToEnd(Loader loader) {
        loader.getCpu().run(1000);
    }

    // --- initial state ---

    @Test
    void defaultLoaderUses4MebibytesOfRam() {
        assertEquals(4 * 1024 * 1024, new Loader().getMemory().size());
    }

    @Test
    void initialStateIsCorrect() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    nop",
                "    int 0x80"));
        Loader loader = new Loader(RAM);
        Process first = loader.load(program);

        assertEquals(3, loader.getRegisters().getCpl(), "the program starts in ring 3");
        assertEquals(ProcessState.RUNNING, first.getState());
        assertEquals(loader.getStackTopVirtual(), loader.getRegisters().getEsp());
        assertEquals(first.getContext().getKsp(), loader.getRegisters().getKsp());
        assertEquals(first.getContext().getCr3(), loader.getRegisters().getCr3());
        assertEquals(Loader.IDT_VA, loader.getRegisters().getIdtr());
        assertEquals(program.getEntryAddress(), loader.getRegisters().getEip());
        assertTrue((loader.getRegisters().getCr0() & Registers.CR0_PG) != 0,
                "paging is enabled");
        assertTrue(first.getContext().getKsp() >= Loader.KERNEL_MAP_VA,
                "the kernel stack lives in the kernel direct map");
    }

    // --- syscalls from ring 3 ---

    @Test
    void ring3ProgramWritesAndExits() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 2",       // write
                "    mov ebx, msg",
                "    mov ecx, 1",
                "    int 0x80",
                "    mov eax, 1",       // exit
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "msg:",
                "    db 65"));
        Loader loader = loaderWith(program);
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        assertEquals("A", loader.getConsole().getOutputText(),
                "the write syscall reached the console");
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0, first.getExitCode());
        assertEquals(0, first.getFaultVector(), "a clean exit has no cause");
        assertEquals(CpuState.STOPPED, loader.getCpu().getState(),
                "the machine stops when the last process ended");
    }

    @Test
    void unknownSyscallEndsTheProcessWithACause() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 99",
                "    int 0x80"));
        Loader loader = loaderWith(program);
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0xFF, first.getExitCode());
        assertEquals(Kernel.SYSCALL_VECTOR, first.getFaultVector(),
                "the syscall vector is the visible cause");
    }

    @Test
    void segmentContentsReachMemory() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    nop",
                "    int 0x80",
                "section .data",
                "value:",
                "    dd 0xDEADBEEF"));
        Loader loader = loaderWith(program);

        int valueVa = program.getSymbols().get("value");
        int physical = loader.getMmu().translateAddress(valueVa, 3,
                loader.getKernel().getRunning().getContext().getCr3(), false);
        assertEquals(0xDEADBEEF, loader.getMemory().readWord(physical),
                "the data segment was copied verbatim");
    }

    // --- page permissions ---

    @Test
    void textIsReadOnlyFromRing3() throws Exception {
        Loader loader = loaderWith(assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 5",
                "    mov [0x400000], eax",
                "    int 0x80")));
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        assertEquals(Loader.TEXT_VA, loader.getRegisters().getCr2());
        assertEquals(ProcessState.TERMINATED, first.getState(),
                "a write to read-only text ends the process");
        assertEquals(14, first.getFaultVector(), "#PF is the visible cause");
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    @Test
    void kernelPageIsProtectedFromRing3() throws Exception {
        Loader loader = loaderWith(assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, [0xC0000000]",
                "    int 0x80")));
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        assertEquals(KERNEL_MAP, loader.getRegisters().getCr2());
        assertEquals(ProcessState.TERMINATED, first.getState(),
                "a ring-3 read of a kernel page ends the process");
        assertEquals(14, first.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    @Test
    void timerIsNotReachableFromRing3() throws Exception {
        Loader loader = loaderWith(assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, [0xF0000000]",
                "    int 0x80")));
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        assertEquals(TIMER_MMIO, loader.getRegisters().getCr2());
        assertEquals(ProcessState.TERMINATED, first.getState(),
                "the timer MMIO page is kernel-only");
        assertEquals(14, first.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    @Test
    void ring3ReadsAndAcknowledgesKeyboardThroughMmio() throws Exception {
        Loader loader = loaderWith(assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, [0xF0003000]",
                "    mov [0xF0001000], eax",
                "    mov eax, 1",
                "    mov [0xF0003018], eax",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80")));
        loader.getKeyboard().enqueue(new KeyboardEvent(0x41, 'A', 0));

        runToEnd(loader);

        assertEquals("A", loader.getConsole().getOutputText());
        assertEquals(0, loader.getKeyboard().getPendingCount());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    @Test
    void dataSegmentIsWritableFromRing3() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 99",
                "    mov [value], eax",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "value:",
                "    dd 0"));
        Loader loader = loaderWith(program);
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        int valueVa = program.getSymbols().get("value");
        int physical = loader.getMmu().translateAddress(valueVa, 3,
                first.getContext().getCr3(), false);
        assertEquals(99, loader.getMemory().readWord(physical),
                "the writable data page accepted the store");
    }

    @Test
    void stackPagesAreMappedUserWritable() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 0x11111111",
                "    push eax",
                "    pop ebx",
                "    push ebx",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80"));
        Loader loader = loaderWith(program);
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        // the pushed value sits on the user stack below the top
        int physical = loader.getMmu().translateAddress(
                Loader.STACK_TOP_VA - 4, 3, first.getContext().getCr3(), false);
        assertEquals(0x11111111, loader.getMemory().readWord(physical),
                "the user stack works from ring 3");
    }

    @Test
    void clearIdtHandlerRemovesTheGuestGate() throws Exception {
        Loader loader = loaderWith(assembler.assemble(String.join("\n",
                "section .text", "start:", "    nop")));
        loader.setIdtHandler(32, 0xE0000000, 0);
        int entry = loader.getIdtFrame() + 32 * 8;
        assertEquals(0xE0000000, loader.getMemory().readWord(entry));
        assertEquals(1, loader.getMemory().readWord(entry + 4));

        loader.clearIdtHandler(32);

        assertEquals(0, loader.getMemory().readWord(entry));
        assertEquals(0, loader.getMemory().readWord(entry + 4));
        assertThrows(IllegalArgumentException.class,
                () -> loader.clearIdtHandler(256));
        Loader fresh = new Loader(RAM);
        assertThrows(IllegalStateException.class,
                () -> fresh.clearIdtHandler(0));
    }

    @Test
    void binaryImageLoads() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 7",
                "    int 0x80"));
        byte[] image = BinaryFormat.write(program);
        Loader loader = new Loader(RAM);
        loader.loadBinary(image);
        Process first = loader.getKernel().getRunning();
        runToEnd(loader);

        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(Kernel.SYSCALL_VECTOR, first.getFaultVector(),
                "7 is no known syscall number");
    }

    @Test
    void processesGetSeparateDirectories() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    int 0x80"));
        Loader loader = new Loader(RAM);
        Process first = loader.load(program);
        Process second = loader.createProcess(program);

        assertEquals(1, first.getPid());
        assertEquals(2, second.getPid());
        assertEquals(ProcessState.READY, second.getState(),
                "a new process waits for the scheduler");
        assertNotEquals(first.getContext().getCr3(), second.getContext().getCr3(),
                "each process has its own page directory");
        assertNotEquals(first.getContext().getKsp(), second.getContext().getKsp(),
                "each process has its own kernel stack");
        assertEquals(first, loader.getKernel().getRunning(),
                "the first process keeps the CPU");
        assertEquals(first.getContext().getCr3(),
                loader.getKernel().getBootInfo().getCr3(1));
        assertEquals(second.getContext().getCr3(),
                loader.getKernel().getBootInfo().getCr3(2));
    }
}