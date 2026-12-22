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

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessContext;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.cpu.CpuState;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Golden test for the context switch of tasks T5.1 and T5.2: two
 * processes with separate address spaces exchange the CPU through a
 * real trap frame. Program A reads its {@code value} (11) and executes
 * {@code int 0x81}, whose Java handler switches to program B; B reads
 * the value at the same virtual address (22 — proof that the address
 * spaces are separate), writes "OK" to the console through the write
 * syscall and exits; the kernel dispatches A, which resumes after the
 * {@code int} and exits too. The event sequence of the switch step is
 * compared against the expected list.
 */
class ContextSwitchGoldenTest {

    private static final int RAM = 4 * 1024 * 1024;
    /** The switch vector used by program A. */
    private static final int SWITCH_VECTOR = 0x81;

    private static final String PROGRAM_A = String.join("\n",
            "section .text",
            "start:",
            "    mov eax, [value]",   // 0x400000
            "    int 0x81",           // 0x400010: switch to B
            "    nop",                // 0x400020: resumption point
            "    mov eax, 1",         // 0x400030: exit
            "    xor ebx, ebx",       // 0x400040
            "    int 0x80",           // 0x400050
            "section .data",
            "value:",
            "    dd 11");

    private static final String PROGRAM_B = String.join("\n",
            "section .text",
            "start:",
            "    mov edx, [value]",   // 0x400000: edx = 22
            "    mov eax, 2",         // 0x400010: write
            "    mov ebx, message",   // 0x400020
            "    mov ecx, 2",         // 0x400030
            "    int 0x80",           // 0x400040: write \"OK\"
            "    mov eax, 1",         // 0x400050: exit
            "    xor ebx, ebx",       // 0x400060
            "    int 0x80",           // 0x400070
            "section .data",
            "value:",
            "    dd 22",
            "message:",
            "    db 79, 75");         // "OK"

    @Test
    void contextSwitchThroughTrapFrameIsGolden() throws Exception {
        Assembler assembler = new Assembler();
        Loader loader = new Loader(RAM);
        Process a = loader.load(assembler.assemble(PROGRAM_A));
        Process b = loader.createProcess(assembler.assemble(PROGRAM_B));
        loader.getCpu().registerInterruptHandler(SWITCH_VECTOR, 3,
                (vector, frame, regs) -> loader.getKernel().switchTo(b, frame));

        // A starts with IF set so the flags round trip is meaningful.
        loader.getRegisters().setEflags(0x202);

        // A reads its own value.
        loader.getCpu().step();
        assertEquals(11, loader.getRegisters().getEax());

        // The switch step: the golden event window.
        List<String> events = new ArrayList<>();
        loader.getCpu().addCpuListener(event -> events.add(event.describe()));
        loader.getCpu().step();

        // The golden event sequence of the switch step: the trap frame
        // pushes onto A's kernel stack (A's ksp is 0xC0012000), the
        // handler switches without machine-visible register writes
        // (the kernel writes the register file outside the CPU's event
        // path), and the implicit iret is silent: switchTo already
        // applied B's context — including the forced IF — and redirected
        // the frame, so every restore writes the value that is already
        // live.
        // Write-before-commit order: each frame word is written before
        // esp commits to it (precise exceptions, issue #6).
        assertEquals(List.of(
                "reg ESP BFFFF000 -> C0012000",
                "write [C0011FFC] size=4 00000000 -> 00000023",
                "reg ESP C0012000 -> C0011FFC",
                "write [C0011FF8] size=4 00000000 -> BFFFF000",
                "reg ESP C0011FFC -> C0011FF8",
                "write [C0011FF4] size=4 00000000 -> 00000202",
                "reg ESP C0011FF8 -> C0011FF4",
                "write [C0011FF0] size=4 00000000 -> 0000001B",
                "reg ESP C0011FF4 -> C0011FF0",
                "write [C0011FEC] size=4 00000000 -> 00400020",
                "reg ESP C0011FF0 -> C0011FEC",
                "reg EFLAGS 00000202 -> 00000002"),
                events, "the event sequence of the switch step");

        // B runs its syscalls and exits; the kernel dispatches A, which
        // resumes after the int and exits; the machine stops.
        loader.getCpu().run(100);

        assertEquals("OK", loader.getConsole().getOutputText(),
                "B wrote through the write syscall");
        assertEquals(ProcessState.TERMINATED, b.getState());
        assertEquals(0, b.getExitCode());
        assertEquals(ProcessState.TERMINATED, a.getState());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState(),
                "the machine stops when the last process ended");

        // A's saved context: the complete state at the trap.
        ProcessContext ca = a.getContext();
        assertEquals(11, ca.getEax());
        assertEquals(0, ca.getEbx());
        assertEquals(0, ca.getEcx());
        assertEquals(0, ca.getEdx());
        assertEquals(0, ca.getEbp());
        assertEquals(Loader.STACK_TOP_VA, ca.getEsp(),
                "the user stack pointer comes from the frame");
        assertEquals(0x400020, ca.getEip(), "A resumes after the int");
        assertEquals(0x202, ca.getEflags(), "the entry flags, IF included");
        assertNotEquals(b.getContext().getCr3(), ca.getCr3(),
                "the processes have separate page directories");
    }
}