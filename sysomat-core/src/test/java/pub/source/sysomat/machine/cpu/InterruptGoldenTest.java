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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.PhysicalMemory;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Golden tests for the IDT, exception and interrupt delivery of task
 * T2.1 (AGENTS.md sections 3.3 and 4.3, {@code docs/ISA.md} section 5):
 * trap frames, ring switches, the {@code int}/{@code iret}/{@code lidt}
 * instructions, Java and guest handlers, pending interrupts, priority
 * and the crash cascade.
 */
class InterruptGoldenTest extends GoldenTestBase {

    /** Base of the simulated IDT. */
    private static final int IDT = 0x4000;
    /** Top of the kernel stack (the {@code ksp} value). */
    private static final int KSTACK = 0x3F00;
    /** User stack pointer used by ring-3 setups. */
    private static final int USTACK = 0x2F00;
    /** Address of the guest handler code. */
    private static final int HANDLER = 0x5000;

    private static final int EAX = 0;
    private static final int EBX = 1;

    // --- int / iret with a guest handler ---

    @Test
    void intFromRing3BuildsTrapFrameAndIretReturns() {
        writeIdtEntry(0x20, HANDLER, presentDpl(3));
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setKsp(KSTACK);
        cpu.getRegisters().setEflags(0x202);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x20));
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        load(HANDLER, InstrBuilder.of(OpCodes.IRET).build());

        // The int pushes the ring-switch frame onto the kernel stack
        // (ksp reload), clears IF and jumps to the handler.
        cpu.step();
        assertEvents(
                "reg ESP 00002F00 -> 00003F00",
                "write [00003EFC] size=4 00000000 -> 00000023",
                "reg ESP 00003F00 -> 00003EFC",
                "write [00003EF8] size=4 00000000 -> 00002F00",
                "reg ESP 00003EFC -> 00003EF8",
                "write [00003EF4] size=4 00000000 -> 00000202",
                "reg ESP 00003EF8 -> 00003EF4",
                "write [00003EF0] size=4 00000000 -> 0000001B",
                "reg ESP 00003EF4 -> 00003EF0",
                "write [00003EEC] size=4 00000000 -> 00001010",
                "reg ESP 00003EF0 -> 00003EEC",
                "reg EFLAGS 00000202 -> 00000002",
                "reg EIP 00001000 -> 00005000");
        assertEquals(0, cpu.getRegisters().getCpl());
        assertEquals(0x3EEC, cpu.getRegisters().getEsp());
        assertEquals(HANDLER, cpu.getRegisters().getEip());
        assertFalse(cpu.getRegisters().getFlag(Registers.FLAG_IF),
                "IF is cleared on entry");

        // The handler's iret restores eflags, the user stack and eip.
        events.clear();
        cpu.step();
        assertEvents(
                "read [00003EEC] size=4 value=00001010",
                "read [00003EF0] size=4 value=0000001B",
                "read [00003EF4] size=4 value=00000202",
                "read [00003EF8] size=4 value=00002F00",
                "reg EFLAGS 00000002 -> 00000202",
                "reg ESP 00003EEC -> 00002F00",
                "reg EIP 00005000 -> 00001010");
        assertEquals(3, cpu.getRegisters().getCpl());
        assertEquals(USTACK, cpu.getRegisters().getEsp());
        assertEquals(0x202, cpu.getRegisters().getEflags());
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
    }

    @Test
    void guestAndJavaHandlersSeeTheSameFrame() {
        // The same int from ring 3, once with a guest handler in the IDT
        // and once with a Java handler: the trap frames must be identical
        // (AGENTS.md section 3.3).
        int[] guestFrame = captureGuestFrame();
        int[] javaFrame = captureJavaFrame();
        assertEquals(java.util.Arrays.toString(guestFrame),
                java.util.Arrays.toString(javaFrame),
                "both handlers see the same frame contents");
    }

    /**
     * Delivers {@code int 0x20} to a guest handler and returns the five
     * frame words (eip, cs, eflags, savedEsp, savedSs) from memory.
     */
    private int[] captureGuestFrame() {
        writeIdtEntry(0x20, HANDLER, presentDpl(3));
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setKsp(KSTACK);
        cpu.getRegisters().setEflags(0x202);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x20));
        load(HANDLER, InstrBuilder.of(OpCodes.IRET).build());
        cpu.step();
        // The frame sits at the kernel stack: esp after the pushes.
        int base = cpu.getRegisters().getEsp();
        int[] frame = new int[5];
        for (int i = 0; i < 5; i++) {
            frame[i] = memory.readWord(base + i * 4);
        }
        return frame;
    }

    /**
     * Delivers the same {@code int 0x20} to a Java handler on a second
     * machine and returns the frame words through the {@link TrapFrame}
     * view.
     */
    private int[] captureJavaFrame() {
        PhysicalMemory mem = new PhysicalMemory(64 * 1024);
        T386SxCpu machine = new T386SxCpu(mem);
        List<Integer> eips = new ArrayList<>();
        List<Integer> css = new ArrayList<>();
        List<Integer> eflagsList = new ArrayList<>();
        List<Integer> savedEsps = new ArrayList<>();
        List<Integer> savedSss = new ArrayList<>();
        machine.registerInterruptHandler(0x20, 3, (vector, frame, registers) -> {
            eips.add(frame.getEip());
            css.add(frame.getCs());
            eflagsList.add(frame.getEflags());
            savedEsps.add(frame.getSavedEsp());
            savedSss.add(frame.getSavedSs());
        });
        machine.getRegisters().setIdtr(IDT);
        machine.getRegisters().setCpl(3);
        machine.getRegisters().setEsp(USTACK);
        machine.getRegisters().setKsp(KSTACK);
        machine.getRegisters().setEflags(0x202);
        machine.getRegisters().setEip(CODE);
        loadAt(mem, CODE, intInstruction(0x20));
        machine.step();
        return new int[] { eips.get(0), css.get(0), eflagsList.get(0),
                savedEsps.get(0), savedSss.get(0) };
    }

    private void loadAt(PhysicalMemory mem, int address, byte[] instructions) {
        for (int i = 0; i < instructions.length; i++) {
            mem.writeByte(address + i, instructions[i]);
        }
    }

    // --- DPL checks and error codes ---

    @Test
    void dplViolationFromRing3DeliversGeneralProtection() {
        // Gate for 0x20 with DPL 0; a ring-3 int must raise #GP with
        // error code vector * 8 + 2.
        writeIdtEntry(0x20, HANDLER, presentDpl(0));
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setKsp(KSTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x20));

        List<Integer> errorCodes = new ArrayList<>();
        List<Boolean> ringSwitches = new ArrayList<>();
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) -> {
            errorCodes.add(frame.getErrorCode());
            ringSwitches.add(frame.isRingSwitch());
        });

        cpu.step();
        assertEquals(List.of(0x20 * 8 + 2), errorCodes, "#GP error code");
        assertEquals(List.of(true), ringSwitches,
                "the #GP itself ring-switches from ring 3");
        assertEquals(3, cpu.getRegisters().getCpl(), "CPL restored from the frame");
        assertEquals(USTACK, cpu.getRegisters().getEsp(), "user stack restored");
        assertEquals(CODE, cpu.getRegisters().getEip(),
                "eip points at the faulting int and the fault stays precise");
    }

    // --- error-code frames follow the 80386 layout (issue #6) ---

    @Test
    void errorCodeFrameMatches80386LayoutOnRingSwitch() {
        // int 0x20 through a DPL-0 gate from ring 3 raises #GP with
        // error code vector * 8 + 2. The frame on the kernel stack must
        // match the 80386 (Programmer's Reference Manual, figure 9-5):
        // the error code sits below eip, then cs, eflags, savedEsp,
        // savedSs; the frame base (esp on handler entry) points at the
        // error code.
        writeIdtEntry(0x20, HANDLER, presentDpl(0));
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setKsp(KSTACK);
        cpu.getRegisters().setEflags(0x202);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x20));
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) -> { });

        cpu.step();

        int base = KSTACK - 24; // six frame words
        assertEquals(0x20 * 8 + 2, memory.readWord(base),
                "error code sits below eip");
        assertEquals(CODE, memory.readWord(base + 4), "eip of the faulting int");
        assertEquals(Registers.USER_CS, memory.readWord(base + 8), "cs");
        assertEquals(0x202, memory.readWord(base + 12), "entry eflags");
        assertEquals(USTACK, memory.readWord(base + 16), "saved user esp");
        assertEquals(Registers.USER_SS, memory.readWord(base + 20), "saved user ss");
        assertEquals(3, cpu.getRegisters().getCpl());
        assertEquals(USTACK, cpu.getRegisters().getEsp(), "user stack restored");
    }

    @Test
    void javaHandlerReadsErrorCodeFromFrameMemory() {
        // A missing gate for int 0x80 delivers #GP on the same ring.
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setEsp(USTACK);
        List<Integer> codes = new ArrayList<>();
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) -> {
            codes.add(frame.getErrorCode());
            frame.setErrorCode(42);
            codes.add(frame.getErrorCode());
            memory.writeWord(registers.getEsp(), 7);
            codes.add(frame.getErrorCode());
        });

        execute(intInstruction(0x80));

        assertEquals(List.of(0x80 * 8 + 2, 42, 7), codes);
        assertEquals(CODE, cpu.getRegisters().getEip());
    }

    @Test
    void sameRingJavaDeliveryResumesEspBehindWholeFrame() {
        // int 0x80 without any gate from ring 0 raises #GP (error code
        // 0x80 * 8 + 2) on the same ring. The Java delivery restores
        // esp behind the whole 16-byte frame including the error code,
        // like a guest handler that discarded the error code before
        // iret (issue #6: esp must not stay on the frame).
        int stackTop = 0x3800;
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setEsp(stackTop);
        cpu.getRegisters().setEflags(0x202);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x80));
        List<Integer> errorCodes = new ArrayList<>();
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) ->
                errorCodes.add(frame.getErrorCode()));

        cpu.step();

        assertEquals(List.of(0x80 * 8 + 2), errorCodes);
        int base = stackTop - 16; // four frame words
        assertEquals(0x80 * 8 + 2, memory.readWord(base),
                "error code sits below eip");
        assertEquals(CODE, memory.readWord(base + 4), "eip of the faulting int");
        assertEquals(Registers.KERNEL_CS, memory.readWord(base + 8), "cs");
        assertEquals(0x202, memory.readWord(base + 12), "entry eflags");
        assertEquals(stackTop, cpu.getRegisters().getEsp(),
                "esp resumes behind the whole frame including the error code");
        assertEquals(CODE, cpu.getRegisters().getEip(), "the fault stays precise");
        assertEquals(0, cpu.getRegisters().getCpl());
    }

    @Test
    void guestHandlerDiscardsErrorCodeBeforeIret() {
        // 80386 convention (docs/ISA.md section 5.4): the guest handler
        // for an error-code vector removes the error code with
        // add esp, 4 before iret; iret itself ignores it.
        int stackTop = 0x3800;
        writeIdtEntry(13, HANDLER, presentDpl(0));
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setEsp(stackTop);
        cpu.getRegisters().setEflags(0x202);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x80));
        load(HANDLER, InstrBuilder.of(OpCodes.ADD).dirFlag().immFlag()
                .reg(RegisterId.ESP.ordinal()).imm(4).build());
        load(HANDLER + 0x10, InstrBuilder.of(OpCodes.IRET).build());

        cpu.step(); // int 0x80 raises #GP and enters the guest handler
        assertEquals(HANDLER, cpu.getRegisters().getEip());
        assertEquals(stackTop - 16, cpu.getRegisters().getEsp(),
                "esp points at the error code on handler entry");

        cpu.step(); // add esp, 4 discards the error code
        assertEquals(stackTop - 12, cpu.getRegisters().getEsp(),
                "esp now points at the saved eip");

        cpu.step(); // iret returns through the frame
        assertEquals(stackTop, cpu.getRegisters().getEsp(),
                "iret resumes behind the whole frame");
        assertEquals(CODE, cpu.getRegisters().getEip(), "the faulting int resumes");
        assertEquals(0x202, cpu.getRegisters().getEflags());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void intWithoutAnyGateCrashesMachine() {
        // IDT present but the entry for 0x80 is not: no gate at all.
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x80));
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState(),
                "#GP without handler cascades to #DF and crashes");
        assertEquals(CODE, cpu.getRegisters().getEip());
    }

    @Test
    void failedIntDeliveryCascadesToDoubleFaultNotGp() {
        // issue #6: the gate for 0x20 exists (the Java registration),
        // but the delivery itself fails when the handler faults. The
        // failed delivery must cascade to #DF (ISA.md section 5.3),
        // never to #GP: the int itself was allowed.
        List<Integer> calls = new ArrayList<>();
        cpu.registerInterruptHandler(0x20, 0, (vector, frame, registers) -> {
            throw new CpuFaultException(0, "simulated handler failure");
        });
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) ->
                calls.add(13));
        cpu.registerInterruptHandler(8, 0, (vector, frame, registers) ->
                calls.add(8));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x20));

        cpu.step();

        assertEquals(List.of(8), calls,
                "the failed int delivery cascades to #DF, never to #GP");
        assertEquals(CpuState.CRASHED, cpu.getState(),
                "returning from the #DF handler crashes the machine");
    }

    // --- pending interrupts ---

    @Test
    void externalInterruptStaysPendingWithInterruptsDisabled() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());

        cpu.requestInterrupt(32);
        cpu.step();
        assertEquals(List.of(), delivered, "IF is off, nothing is delivered");
        assertTrue(cpu.isInterruptPending(32), "the interrupt stays pending");
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip(), "the nop executed");

        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.step();
        assertEquals(List.of(32), delivered, "the pending interrupt is delivered");
        assertFalse(cpu.isInterruptPending(32));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_IF),
                "the implicit iret restores the entry flags");
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip(),
                "the interrupted instruction resumes");
    }

    @Test
    void lowestPendingVectorIsDeliveredFirst() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.registerInterruptHandler(33, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());

        cpu.requestInterrupt(33);
        cpu.requestInterrupt(32);
        cpu.requestInterrupt(33);
        cpu.step();
        assertEquals(List.of(32), delivered, "the lowest vector wins");
        cpu.step();
        assertEquals(List.of(32, 33), delivered, "the other vector follows");
    }

    @Test
    void hltWakesOnPendingInterrupt() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.HLT).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();
        assertEquals(CpuState.WAITING, cpu.getState());
        assertEquals(0, cpu.run(5), "a waiting CPU with no interrupt sleeps");

        cpu.requestInterrupt(32);
        cpu.step();
        assertEquals(CpuState.RUNNING, cpu.getState(), "the interrupt wakes the CPU");
        assertEquals(List.of(32), delivered);
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());

        cpu.step();
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip(),
                "execution continues after the hlt");
    }

    @Test
    void javaHandlerCanRedirectThroughFrame() {
        cpu.registerInterruptHandler(33, 0, (vector, frame, registers) ->
                frame.setEip(CODE + 0x20));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());

        cpu.requestInterrupt(33);
        cpu.step();
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip(),
                "the handler redirected the resumption");
        cpu.step();
        assertEquals(CODE + 0x30, cpu.getRegisters().getEip());
    }

    // --- STI interrupt shadow (issue #64) ---

    @Test
    void stiDelaysPendingInterruptUntilFollowingInstruction() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.STI).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());
        cpu.requestInterrupt(32);

        cpu.step();
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
        assertTrue(cpu.isInterruptShadowActive());
        assertTrue(cpu.isInterruptPending(32));
        assertEquals(List.of(), delivered);

        cpu.step();
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
        assertFalse(cpu.isInterruptShadowActive());
        assertEquals(List.of(), delivered);

        cpu.step();
        assertEquals(List.of(32), delivered);
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
    }

    @Test
    void cliInShadowPreventsPendingInterruptDelivery() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.STI).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.CLI).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());
        cpu.requestInterrupt(32);

        cpu.step();
        cpu.step();

        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
        assertFalse(cpu.getRegisters().getFlag(Registers.FLAG_IF));
        assertFalse(cpu.isInterruptShadowActive());
        assertTrue(cpu.isInterruptPending(32));
        assertEquals(List.of(), delivered);
    }

    @Test
    void repeatedStiStartsAnotherShadow() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.STI).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.STI).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());
        cpu.requestInterrupt(32);

        cpu.step();
        cpu.step();
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
        assertTrue(cpu.isInterruptShadowActive());

        cpu.step();
        assertEquals(CODE + 0x30, cpu.getRegisters().getEip());
        assertFalse(cpu.isInterruptShadowActive());
        assertEquals(List.of(), delivered);

        cpu.step();
        assertEquals(List.of(32), delivered);
    }

    @Test
    void hltInShadowExecutesBeforePendingInterrupt() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.STI).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.HLT).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());
        cpu.requestInterrupt(32);

        cpu.step();
        cpu.step();
        assertEquals(CpuState.WAITING, cpu.getState());
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
        assertFalse(cpu.isInterruptShadowActive());
        assertEquals(List.of(), delivered);

        cpu.step();
        assertEquals(CpuState.RUNNING, cpu.getState());
        assertEquals(List.of(32), delivered);
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
    }

    @Test
    void exceptionInShadowIsDeliveredBeforeExternalInterrupt() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(0, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.registerInterruptHandler(32, 0, (vector, frame, registers) ->
                delivered.add(vector));
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.STI).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.DIV).reg(EBX).build());
        cpu.requestInterrupt(32);

        cpu.step();
        cpu.step();
        assertEquals(List.of(0), delivered,
                "the fault is not masked by the STI shadow");
        assertTrue(cpu.isInterruptPending(32));
        assertFalse(cpu.isInterruptShadowActive());

        cpu.step();
        assertEquals(List.of(0, 32), delivered);
    }

    @Test
    void resetClearsInterruptShadow() {
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.STI).build());
        cpu.step();
        assertTrue(cpu.isInterruptShadowActive());

        cpu.reset();
        assertFalse(cpu.isInterruptShadowActive());
    }

    // --- exceptions through Java handlers ---

    @Test
    void divideErrorReachesJavaHandler() {
        List<Integer> vectors = new ArrayList<>();
        List<Boolean> hadErrorCode = new ArrayList<>();
        cpu.registerInterruptHandler(0, 0, (vector, frame, registers) -> {
            vectors.add(vector);
            hadErrorCode.add(frame.hasErrorCode());
            frame.setEip(CODE + 0x10);
        });
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEax(100);
        cpu.getRegisters().setEbx(0);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.DIV).reg(EBX).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();
        assertEquals(List.of(0), vectors, "#DE has vector 0");
        assertEquals(List.of(false), hadErrorCode, "#DE has no error code");
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip(),
                "the handler skipped the faulting instruction");
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void syscallStyleGateWithDpl3ReachesJavaHandler() {
        // No IDT entry: the Java registration with DPL 3 is the gate,
        // like the int 0x80 syscall of AGENTS.md section 4.6.
        List<Boolean> ringSwitches = new ArrayList<>();
        List<Integer> savedEsps = new ArrayList<>();
        cpu.registerInterruptHandler(0x80, 3, (vector, frame, registers) -> {
            ringSwitches.add(frame.isRingSwitch());
            savedEsps.add(frame.getSavedEsp());
        });
        cpu.getRegisters().setIdtr(IDT);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setKsp(KSTACK);
        cpu.getRegisters().setEflags(0x202);
        cpu.getRegisters().setEip(CODE);
        load(CODE, intInstruction(0x80));
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();
        assertEquals(List.of(true), ringSwitches, "the syscall ring-switches");
        assertEquals(List.of(USTACK), savedEsps, "the frame saves the user stack");
        assertEquals(3, cpu.getRegisters().getCpl());
        assertEquals(USTACK, cpu.getRegisters().getEsp());
        assertEquals(0x202, cpu.getRegisters().getEflags(),
                "the implicit iret restores the entry flags");
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
    }

    // --- lidt ---

    @Test
    void lidtLoadsIdtrFromMemory() {
        // The memory operand holds the table base (Teneon T386-SX has no
        // 6-byte descriptor, docs/ISA.md section 5).
        memory.writeWord(DATA, IDT);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.LIDT).mode(1).disp(DATA).build());
        cpu.step();
        assertEquals(IDT, cpu.getRegisters().getIdtr());
        assertEvents(
                "read [00002000] size=4 value=00004000",
                "reg IDTR 00000000 -> 00004000",
                "reg EIP 00001000 -> 00001010");
    }

    @Test
    void lidtInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.LIDT).mode(1).disp(IDT).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    @Test
    void lidtWithImmFlagCrashesMachine() {
        memory.writeWord(DATA, IDT);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.LIDT).mode(1).disp(DATA).immFlag().build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState(),
                "lidt with IMM flag should raise #UD which crashes without handler");
        assertEquals(CODE, cpu.getRegisters().getEip(),
                "eip must still point at the faulting instruction");
    }

    // --- iret edge cases ---

    @Test
    void iretInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IRET).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    @Test
    void iretWithInvalidSelectorCrashesMachine() {
        cpu.getRegisters().setEsp(USTACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IRET).build());
        memory.writeWord(USTACK, 0x2020); // eip, irrelevant
        memory.writeWord(USTACK + 4, 0x99); // invalid code selector
        memory.writeWord(USTACK + 8, 0); // eflags
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    // --- crash behaviour and reset ---

    @Test
    void crashedCpuIgnoresStepsAndResetRecovers() {
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(0x03).build()); // #UD, no handler
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());

        events.clear();
        long timeBefore = cpu.getLogicalTime();
        cpu.step();
        assertEquals(timeBefore, cpu.getLogicalTime(), "a crashed CPU does no steps");
        assertEquals(List.of(), events);
        assertEquals(0, cpu.run(10));

        cpu.reset();
        assertEquals(CpuState.RUNNING, cpu.getState());
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());
        cpu.step();
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip(),
                "the machine works after a reset");
    }

    // --- registration validation ---

    @Test
    void handlerRegistrationIsValidated() {
        InterruptHandler noop = (vector, frame, registers) -> { };
        cpu.registerInterruptHandler(0x20, 3, noop);
        assertThrows(IllegalArgumentException.class,
                () -> cpu.registerInterruptHandler(0x20, 0, noop),
                "a vector may only have one handler");
        assertThrows(IllegalArgumentException.class,
                () -> cpu.registerInterruptHandler(0x21, 1, noop),
                "dpl must be 0 or 3");
        assertThrows(IllegalArgumentException.class,
                () -> cpu.registerInterruptHandler(0x100, 0, noop),
                "vectors are 8-bit");
        assertThrows(IllegalArgumentException.class,
                () -> cpu.unregisterInterruptHandler(0x21),
                "nothing is registered there");
        cpu.unregisterInterruptHandler(0x20);
        cpu.registerInterruptHandler(0x20, 0, noop);
    }

    // --- helpers ---

    private static int presentDpl(int dpl) {
        return 1 | (dpl << 1);
    }

    private void writeIdtEntry(int vector, int handlerAddress, int flags) {
        memory.writeWord(IDT + vector * 8, handlerAddress);
        memory.writeWord(IDT + vector * 8 + 4, flags);
    }

    private static byte[] intInstruction(int n) {
        return InstrBuilder.of(OpCodes.INT).imm(n).build();
    }
}