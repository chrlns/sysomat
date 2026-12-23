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

import org.junit.jupiter.api.Test;

/**
 * Golden tests for the control flow and system instructions of task
 * T1.4: {@code nop}, {@code push}/{@code pop}, jumps, {@code call},
 * {@code ret}, {@code hlt}, {@code cli} and {@code sti}. The stack lives
 * at {@link #STACK} growing downwards.
 */
class ControlFlowGoldenTest extends GoldenTestBase {

    /** Top of the simulated stack; pushes write below it. */
    private static final int STACK = 0x3000;
    private static final int EAX = 0;
    private static final int EBX = 1;

    private static final String NEXT = "reg EIP 00001000 -> 00001010";

    // --- nop ---

    @Test
    void nopChangesNothingButEip() {
        execute(InstrBuilder.of(OpCodes.NOP).build());
        assertEvents(NEXT);
    }

    // --- push and pop ---

    @Test
    void pushRegister() {
        cpu.getRegisters().setEsp(STACK);
        cpu.getRegisters().setEax(0x1234);
        execute(InstrBuilder.of(OpCodes.PUSH).reg(EAX).build());
        assertEquals(STACK - 4, cpu.getRegisters().getEsp());
        assertEquals(0x1234, memory.readWord(STACK - 4));
        assertEvents("write [00002FFC] size=4 00000000 -> 00001234",
                "reg ESP 00003000 -> 00002FFC", NEXT);
    }

    @Test
    void pushMemory() {
        memory.writeWord(DATA, 0x5678);
        cpu.getRegisters().setEsp(STACK);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.PUSH).mode(2).base(EBX).build());
        assertEquals(0x5678, memory.readWord(STACK - 4));
        assertEvents("read [00002000] size=4 value=00005678",
                "write [00002FFC] size=4 00000000 -> 00005678",
                "reg ESP 00003000 -> 00002FFC", NEXT);
    }

    @Test
    void popRegister() {
        memory.writeWord(STACK - 4, 0x9ABC);
        cpu.getRegisters().setEsp(STACK - 4);
        execute(InstrBuilder.of(OpCodes.POP).reg(EAX).build());
        assertEquals(0x9ABC, cpu.getRegisters().getEax());
        assertEquals(STACK, cpu.getRegisters().getEsp());
        assertEvents("read [00002FFC] size=4 value=00009ABC",
                "reg EAX 00000000 -> 00009ABC",
                "reg ESP 00002FFC -> 00003000", NEXT);
    }

    @Test
    void popMemory() {
        memory.writeWord(STACK - 4, 0x4321);
        cpu.getRegisters().setEsp(STACK - 4);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.POP).mode(2).base(EBX).build());
        assertEquals(0x4321, memory.readWord(DATA));
        assertEquals(STACK, cpu.getRegisters().getEsp());
        assertEvents("read [00002FFC] size=4 value=00004321",
                "write [00002000] size=4 00000000 -> 00004321",
                "reg ESP 00002FFC -> 00003000", NEXT);
    }

    // --- jumps ---

    @Test
    void jmpRelative() {
        execute(InstrBuilder.of(OpCodes.JMP).immFlag().imm(0x20).build());
        assertEquals(CODE + 0x30, cpu.getRegisters().getEip());
        assertEvents("reg EIP 00001000 -> 00001030");
    }

    @Test
    void jmpBackwards() {
        execute(InstrBuilder.of(OpCodes.JMP).immFlag().imm(-0x20).build());
        assertEquals(CODE - 0x10, cpu.getRegisters().getEip());
        assertEvents("reg EIP 00001000 -> 00000FF0");
    }

    @Test
    void jmpIndirectRegister() {
        cpu.getRegisters().setEax(0x4000);
        execute(InstrBuilder.of(OpCodes.JMP).reg(EAX).build());
        assertEquals(0x4000, cpu.getRegisters().getEip());
        assertEvents("reg EIP 00001000 -> 00004000");
    }

    @Test
    void jmpIndirectMemory() {
        memory.writeWord(DATA, 0x4000);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.JMP).mode(2).base(EBX).build());
        assertEquals(0x4000, cpu.getRegisters().getEip());
        assertEvents("read [00002000] size=4 value=00004000",
                "reg EIP 00001000 -> 00004000");
    }

    // --- conditional jumps ---

    @Test
    void jeTakenWhenZero() {
        assertJumpTaken(OpCodes.JE, Registers.FLAG_ZF);
    }

    @Test
    void jeNotTaken() {
        assertJumpNotTaken(OpCodes.JE, 0);
    }

    @Test
    void jneTakenWhenNotZero() {
        assertJumpTaken(OpCodes.JNE, 0);
    }

    @Test
    void jneNotTaken() {
        assertJumpNotTaken(OpCodes.JNE, Registers.FLAG_ZF);
    }

    @Test
    void jlTakenWhenSignedLess() {
        assertJumpTaken(OpCodes.JL, Registers.FLAG_SF);
    }

    @Test
    void jlNotTaken() {
        assertJumpNotTaken(OpCodes.JL, 0);
    }

    @Test
    void jgTakenWhenSignedGreater() {
        // SF == OF (both set) and ZF clear: signed greater
        assertJumpTaken(OpCodes.JG, Registers.FLAG_SF | Registers.FLAG_OF);
    }

    @Test
    void jgNotTaken() {
        assertJumpNotTaken(OpCodes.JG, Registers.FLAG_ZF);
    }

    @Test
    void jleTakenWhenZero() {
        assertJumpTaken(OpCodes.JLE, Registers.FLAG_ZF);
    }

    @Test
    void jleNotTaken() {
        // SF == OF and ZF clear: neither less nor equal
        assertJumpNotTaken(OpCodes.JLE, Registers.FLAG_SF | Registers.FLAG_OF);
    }

    @Test
    void jgeTakenWhenNotSignedLess() {
        assertJumpTaken(OpCodes.JGE, 0);
    }

    @Test
    void jgeNotTaken() {
        assertJumpNotTaken(OpCodes.JGE, Registers.FLAG_SF);
    }

    @Test
    void jaTakenWhenAbove() {
        assertJumpTaken(OpCodes.JA, 0);
    }

    @Test
    void jaNotTaken() {
        assertJumpNotTaken(OpCodes.JA, Registers.FLAG_ZF);
    }

    @Test
    void jaeTakenWhenCarryClear() {
        assertJumpTaken(OpCodes.JAE, 0);
    }

    @Test
    void jaeNotTaken() {
        assertJumpNotTaken(OpCodes.JAE, Registers.FLAG_CF);
    }

    @Test
    void jbTakenWhenCarrySet() {
        assertJumpTaken(OpCodes.JB, Registers.FLAG_CF);
    }

    @Test
    void jbNotTaken() {
        assertJumpNotTaken(OpCodes.JB, 0);
    }

    @Test
    void jbeTakenWhenZero() {
        assertJumpTaken(OpCodes.JBE, Registers.FLAG_ZF);
    }

    @Test
    void jbeNotTaken() {
        assertJumpNotTaken(OpCodes.JBE, 0);
    }

    // --- call and ret ---

    @Test
    void callPushesReturnAddressAndJumps() {
        cpu.getRegisters().setEsp(STACK);
        execute(InstrBuilder.of(OpCodes.CALL).immFlag().imm(0x20).build());
        assertEquals(CODE + 0x30, cpu.getRegisters().getEip());
        assertEquals(STACK - 4, cpu.getRegisters().getEsp());
        assertEquals(CODE + 0x10, memory.readWord(STACK - 4));
        assertEvents("write [00002FFC] size=4 00000000 -> 00001010",
                "reg ESP 00003000 -> 00002FFC",
                "reg EIP 00001000 -> 00001030");
    }

    @Test
    void callIndirect() {
        memory.writeWord(DATA, 0x4000);
        cpu.getRegisters().setEsp(STACK);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.CALL).mode(2).base(EBX).build());
        assertEquals(0x4000, cpu.getRegisters().getEip());
        assertEvents("read [00002000] size=4 value=00004000",
                "write [00002FFC] size=4 00000000 -> 00001010",
                "reg ESP 00003000 -> 00002FFC",
                "reg EIP 00001000 -> 00004000");
    }

    @Test
    void retPopsIntoEip() {
        memory.writeWord(STACK - 4, 0x4000);
        cpu.getRegisters().setEsp(STACK - 4);
        execute(InstrBuilder.of(OpCodes.RET).build());
        assertEquals(0x4000, cpu.getRegisters().getEip());
        assertEquals(STACK, cpu.getRegisters().getEsp());
        assertEvents("read [00002FFC] size=4 value=00004000",
                "reg ESP 00002FFC -> 00003000",
                "reg EIP 00001000 -> 00004000");
    }

    @Test
    void callRetRoundTrip() {
        // main at CODE: "call +0x10" targets CODE+0x20, which holds "ret"
        cpu.getRegisters().setEsp(STACK);
        load(CODE, InstrBuilder.of(OpCodes.CALL).immFlag().imm(0x10).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.RET).build());
        cpu.getRegisters().setEip(CODE);
        cpu.step();
        assertEquals(CODE + 0x20, cpu.getRegisters().getEip(), "at the subroutine");
        assertEquals(CODE + 0x10, memory.readWord(STACK - 4), "return address pushed");
        cpu.step();
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip(), "back after ret");
        assertEquals(STACK, cpu.getRegisters().getEsp(), "stack restored");
    }

    // --- hlt, cli, sti ---

    @Test
    void hltWithInterruptsEnabledWaits() {
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        execute(InstrBuilder.of(OpCodes.HLT).build());
        assertEquals(CpuState.WAITING, cpu.getState());
        assertEvents("state RUNNING -> WAITING", NEXT);
    }

    @Test
    void hltWithInterruptsDisabledStops() {
        execute(InstrBuilder.of(OpCodes.HLT).build());
        assertEquals(CpuState.STOPPED, cpu.getState());
        assertEvents("state RUNNING -> STOPPED", NEXT);
    }

    @Test
    void cliClearsInterruptFlag() {
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        execute(InstrBuilder.of(OpCodes.CLI).build());
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_IF));
        assertEvents("reg EFLAGS 00000200 -> 00000000", NEXT);
    }

    @Test
    void cliWithoutInterruptFlagIsSilent() {
        execute(InstrBuilder.of(OpCodes.CLI).build());
        assertEvents(NEXT);
    }

    @Test
    void stiSetsInterruptFlag() {
        execute(InstrBuilder.of(OpCodes.STI).build());
        assertEquals(true, cpu.getRegisters().getFlag(Registers.FLAG_IF));
        assertEvents("reg EFLAGS 00000000 -> 00000200", NEXT);
    }

    @Test
    void stiWithInterruptFlagSetIsSilent() {
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        execute(InstrBuilder.of(OpCodes.STI).build());
        assertEvents(NEXT);
    }

    // --- helpers ---

    /**
     * Runs the conditional jump {@code opcode} with the given eflags and
     * asserts that it jumps to {@code CODE + 0x30}.
     */
    private void assertJumpTaken(int opcode, int eflags) {
        cpu.getRegisters().setEflags(eflags);
        execute(InstrBuilder.of(opcode).immFlag().imm(0x20).build());
        assertEquals(CODE + 0x30, cpu.getRegisters().getEip());
        assertEvents("reg EIP 00001000 -> 00001030");
    }

    /**
     * Runs the conditional jump {@code opcode} with the given eflags and
     * asserts that it falls through.
     */
    private void assertJumpNotTaken(int opcode, int eflags) {
        cpu.getRegisters().setEflags(eflags);
        execute(InstrBuilder.of(opcode).immFlag().imm(0x20).build());
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
        assertEvents(NEXT);
    }
}