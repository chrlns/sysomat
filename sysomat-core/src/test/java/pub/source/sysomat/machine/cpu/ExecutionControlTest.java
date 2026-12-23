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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.PhysicalMemory;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the execution control of task T1.5: {@code run(n)}, the CPU
 * states, breakpoints, logical time and the determinism requirement of
 * AGENTS.md section 4.7.
 */
class ExecutionControlTest extends GoldenTestBase {

    private static final int EAX = 0;

    // --- run(n) ---

    @Test
    void runExecutesUpToMaxInstructions() {
        loadProgram();
        cpu.getRegisters().setEip(CODE);
        assertEquals(2, cpu.run(2));
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void runZeroDoesNothing() {
        loadProgram();
        cpu.getRegisters().setEip(CODE);
        assertEquals(0, cpu.run(0));
        assertEquals(CODE, cpu.getRegisters().getEip());
    }

    @Test
    void runNegativeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> cpu.run(-1));
    }

    @Test
    void runStopsAtHltWithInterruptsEnabled() {
        load(CODE, InstrBuilder.of(OpCodes.HLT).build());
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        assertEquals(1, cpu.run(10));
        assertEquals(CpuState.WAITING, cpu.getState());
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
    }

    @Test
    void runStopsAtHltWithInterruptsDisabled() {
        load(CODE, InstrBuilder.of(OpCodes.HLT).build());
        cpu.getRegisters().setEip(CODE);
        assertEquals(1, cpu.run(10));
        assertEquals(CpuState.STOPPED, cpu.getState());
    }

    @Test
    void runOnWaitingCpuMakesNoProgress() {
        load(CODE, InstrBuilder.of(OpCodes.HLT).build());
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        cpu.run(10);
        assertEquals(0, cpu.run(10), "a waiting CPU needs an interrupt to continue");
    }

    @Test
    void runStopsAfterCrash() {
        load(CODE,
                InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x20, InstrBuilder.of(0x03).build()); // #UD, no handler
        cpu.getRegisters().setEip(CODE);
        // The two nops execute, then #UD fails delivery and cascades to
        // #DF, which also fails: the machine crashes instead of throwing.
        assertEquals(3, cpu.run(10));
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip(),
                "eip points at the faulting instruction");
    }

    @Test
    void stepExecutesEvenWhenStopped() {
        // step() is the raw single-instruction execution; state-aware
        // control lives in run()
        load(CODE, InstrBuilder.of(OpCodes.HLT).build());
        cpu.getRegisters().setEip(CODE);
        cpu.step();
        assertEquals(CpuState.STOPPED, cpu.getState());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        cpu.step();
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
    }

    // --- breakpoints ---

    @Test
    void runStopsBeforeBreakpoint() {
        loadProgram();
        cpu.addBreakpoint(CODE + 0x20);
        cpu.getRegisters().setEip(CODE);
        assertEquals(2, cpu.run(10));
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void breakpointAtFirstInstructionStopsImmediately() {
        loadProgram();
        cpu.addBreakpoint(CODE);
        cpu.getRegisters().setEip(CODE);
        assertEquals(0, cpu.run(10));
    }

    @Test
    void removedBreakpointLetsRunFinish() {
        loadProgram();
        cpu.addBreakpoint(CODE + 0x20);
        cpu.removeBreakpoint(CODE + 0x20);
        cpu.getRegisters().setEip(CODE);
        assertEquals(3, cpu.run(3), "all three instructions execute");
    }

    @Test
    void removeUnknownBreakpointIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> cpu.removeBreakpoint(CODE));
    }

    @Test
    void stepIgnoresBreakpoints() {
        loadProgram();
        cpu.addBreakpoint(CODE);
        cpu.getRegisters().setEip(CODE);
        cpu.step();
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
    }

    // --- logical time ---

    @Test
    void logicalTimeCountsInstructionsAndIdles() {
        loadProgram();
        cpu.getRegisters().setEip(CODE);
        assertEquals(0, cpu.getLogicalTime());
        cpu.step();
        cpu.step();
        assertEquals(2, cpu.getLogicalTime());
        cpu.idle();
        assertEquals(3, cpu.getLogicalTime());
        cpu.reset();
        assertEquals(0, cpu.getLogicalTime());
    }

    @Test
    void faultAdvancesLogicalTimeAndCrashes() {
        load(CODE, InstrBuilder.of(0x03).build());
        cpu.getRegisters().setEip(CODE);
        cpu.step();
        // The faulting step counts: delivery is a machine step even when
        // it ends in CRASHED (AGENTS.md section 4.7).
        assertEquals(1, cpu.getLogicalTime());
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals(CODE, cpu.getRegisters().getEip(),
                "eip still points at the faulting instruction");
    }

    // --- determinism (AGENTS.md section 4.7) ---

    @Test
    void twoRunsOfTheSameProgramProduceTheSameEventSequence() {
        List<String> first = runCountdownProgram();
        List<String> second = runCountdownProgram();
        assertEquals(first, second);
        assertTrue(first.contains("state RUNNING -> STOPPED"));
    }

    /**
     * Loads and runs the countdown program of
     * {@link #loadCountdownProgram(PhysicalMemory)} on a fresh machine
     * and returns the captured event sequence.
     */
    private List<String> runCountdownProgram() {
        PhysicalMemory mem = new PhysicalMemory(64 * 1024);
        T386SxCpu machine = new T386SxCpu(mem);
        List<String> captured = new ArrayList<>();
        machine.addCpuListener(event -> captured.add(event.describe()));
        loadCountdownProgram(mem);
        machine.getRegisters().setEip(CODE);
        int executed = machine.run(1000);
        assertEquals(22, executed, "1 mov + 5 * 4 loop instructions + hlt");
        assertEquals(CpuState.STOPPED, machine.getState());
        return captured;
    }

    /**
     * Loads a three-instruction program (three {@code nop}s) at CODE,
     * CODE+0x10 and CODE+0x20.
     */
    private void loadProgram() {
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());
    }

    /**
     * Countdown program over the word at {@code DATA}, starting at 5 and
     * ending in {@code hlt} (IF=0, so the machine stops):
     *
     * <pre>
     * CODE+0x00: mov [DATA], 5
     * CODE+0x10: mov eax, [DATA]
     * CODE+0x20: sub eax, 1
     * CODE+0x30: mov [DATA], eax
     * CODE+0x40: jne CODE+0x10
     * CODE+0x50: hlt
     * </pre>
     */
    private void loadCountdownProgram(PhysicalMemory mem) {
        writeProgram(mem, CODE,
                InstrBuilder.of(OpCodes.MOV_RM_R).mode(1).disp(DATA).immFlag().imm(5)
                        .build(),
                InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1).disp(DATA).build(),
                InstrBuilder.of(OpCodes.SUB).reg(EAX).immFlag().dirFlag().imm(1)
                        .build(),
                InstrBuilder.of(OpCodes.MOV_RM_R).mode(1).disp(DATA).reg(EAX).build(),
                InstrBuilder.of(OpCodes.JNE).immFlag().imm(-0x40).build(),
                InstrBuilder.of(OpCodes.HLT).build());
    }

    private static void writeProgram(PhysicalMemory mem, int base, byte[]... instructions) {
        int address = base;
        for (byte[] instruction : instructions) {
            for (int i = 0; i < instruction.length; i++) {
                mem.writeByte(address + i, instruction[i]);
            }
            address += Decoder.LENGTH;
        }
    }
}