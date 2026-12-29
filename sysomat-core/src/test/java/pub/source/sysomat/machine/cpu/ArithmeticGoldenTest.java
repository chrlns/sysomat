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

import org.junit.jupiter.api.Test;

/**
 * Golden tests for the arithmetic and logic instructions of task T1.3,
 * including the flag semantics of {@code docs/ISA.md} section 2.
 */
class ArithmeticGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;
    private static final int EBX = 1;
    private static final int ECX = 2;
    private static final int EDX = 3;

    private static final String EIP_ADVANCE = "reg EIP 00001000 -> 00001010";

    // --- add ---

    @Test
    void addRegisterRegister() {
        cpu.getRegisters().setEax(5);
        cpu.getRegisters().setEbx(3);
        execute(InstrBuilder.of(OpCodes.ADD).reg(EAX).mode(0).base(EBX).dirFlag().build());
        assertEquals(8, cpu.getRegisters().getEax());
        assertEvents("reg EAX 00000005 -> 00000008", EIP_ADVANCE);
    }

    @Test
    void addSetsCarryAndZero() {
        cpu.getRegisters().setEax(0xFFFFFFFF);
        cpu.getRegisters().setEbx(2);
        execute(InstrBuilder.of(OpCodes.ADD).reg(EAX).mode(0).base(EBX).dirFlag().build());
        assertEquals(1, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertEvents("reg EAX FFFFFFFF -> 00000001",
                "reg EFLAGS 00000000 -> 00000001", EIP_ADVANCE);
    }

    @Test
    void addRegisterImmediate() {
        cpu.getRegisters().setEax(5);
        execute(InstrBuilder.of(OpCodes.ADD).reg(EAX).immFlag().dirFlag().imm(0x10).build());
        assertEquals(0x15, cpu.getRegisters().getEax());
        assertEvents("reg EAX 00000005 -> 00000015", EIP_ADVANCE);
    }

    @Test
    void addMemoryAndRegister() {
        memory.writeWord(DATA, 0x10);
        cpu.getRegisters().setEbx(DATA);
        cpu.getRegisters().setEcx(7);
        execute(InstrBuilder.of(OpCodes.ADD).mode(2).base(EBX).reg(ECX).build());
        assertEquals(0x17, memory.readWord(DATA));
        assertEvents("read [00002000] size=4 value=00000010",
                "write [00002000] size=4 00000010 -> 00000017", EIP_ADVANCE);
    }

    @Test
    void addRegisterAndMemory() {
        memory.writeWord(DATA, 2);
        cpu.getRegisters().setEbx(DATA);
        cpu.getRegisters().setEax(1);
        execute(InstrBuilder.of(OpCodes.ADD).reg(EAX).mode(2).base(EBX).dirFlag().build());
        assertEquals(3, cpu.getRegisters().getEax());
        assertEvents("read [00002000] size=4 value=00000002",
                "reg EAX 00000001 -> 00000003", EIP_ADVANCE);
    }

    @Test
    void addMemoryAndImmediate() {
        memory.writeWord(DATA, 0x10);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.ADD).mode(2).base(EBX).immFlag().imm(5).build());
        assertEquals(0x15, memory.readWord(DATA));
        assertEvents("read [00002000] size=4 value=00000010",
                "write [00002000] size=4 00000010 -> 00000015", EIP_ADVANCE);
    }

    // --- sub and cmp ---

    @Test
    void subSetsBorrowAndSign() {
        cpu.getRegisters().setEax(5);
        cpu.getRegisters().setEbx(10);
        execute(InstrBuilder.of(OpCodes.SUB).reg(EAX).mode(0).base(EBX).dirFlag().build());
        assertEquals(-5, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF));
        assertEvents("reg EAX 00000005 -> FFFFFFFB",
                "reg EFLAGS 00000000 -> 00000081", EIP_ADVANCE);
    }

    @Test
    void cmpSetsFlagsWithoutWriteBack() {
        cpu.getRegisters().setEax(5);
        cpu.getRegisters().setEbx(5);
        execute(InstrBuilder.of(OpCodes.CMP).reg(EAX).mode(0).base(EBX).dirFlag().build());
        assertEquals(5, cpu.getRegisters().getEax(), "cmp writes nothing back");
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_ZF));
        assertEvents("reg EFLAGS 00000000 -> 00000040", EIP_ADVANCE);
    }

    @Test
    void cmpMemoryAndImmediate() {
        memory.writeWord(DATA, 0x80);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.CMP).mode(2).base(EBX).immFlag().imm(0x80).build());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_ZF));
        assertEquals(0x80, memory.readWord(DATA), "cmp writes nothing back");
        assertEvents("read [00002000] size=4 value=00000080",
                "reg EFLAGS 00000000 -> 00000040", EIP_ADVANCE);
    }

    // --- and, or, xor, test ---

    @Test
    void xorSelfClearsAndSetsZero() {
        cpu.getRegisters().setEax(0xDEADBEEF);
        execute(InstrBuilder.of(OpCodes.XOR).reg(EAX).mode(0).base(EAX).dirFlag().build());
        assertEquals(0, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_ZF));
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertEvents("reg EAX DEADBEEF -> 00000000",
                "reg EFLAGS 00000000 -> 00000040", EIP_ADVANCE);
    }

    @Test
    void testImmediateSetsSign() {
        cpu.getRegisters().setEax(0x80000001);
        execute(InstrBuilder.of(OpCodes.TEST).reg(EAX).immFlag().dirFlag().imm(0x80000000)
                .build());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF));
        assertEquals(0x80000001, cpu.getRegisters().getEax(), "test writes nothing back");
        assertEvents("reg EFLAGS 00000000 -> 00000080", EIP_ADVANCE);
    }

    @Test
    void andClearsCarryAndOverflow() {
        cpu.getRegisters().setEflags(Registers.FLAG_CF | Registers.FLAG_OF);
        cpu.getRegisters().setEax(0xF0);
        cpu.getRegisters().setEbx(0x3C);
        execute(InstrBuilder.of(OpCodes.AND).reg(EAX).mode(0).base(EBX).dirFlag().build());
        assertEquals(0x30, cpu.getRegisters().getEax());
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertEvents("reg EAX 000000F0 -> 00000030",
                "reg EFLAGS 00000801 -> 00000000", EIP_ADVANCE);
    }

    @Test
    void orSetsSignAndClearsCarry() {
        cpu.getRegisters().setEflags(Registers.FLAG_CF);
        cpu.getRegisters().setEax(0x80000000);
        cpu.getRegisters().setEbx(0x40000000);
        execute(InstrBuilder.of(OpCodes.OR).reg(EAX).mode(0).base(EBX).dirFlag().build());
        assertEquals(0xC0000000, cpu.getRegisters().getEax());
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_CF),
                "or clears CF");
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF));
        assertEvents("reg EAX 80000000 -> C0000000",
                "reg EFLAGS 00000001 -> 00000080", EIP_ADVANCE);
    }

    // --- inc, dec, neg, not ---

    @Test
    void incOverflowSetsOfAndSf() {
        cpu.getRegisters().setEax(0x7FFFFFFF);
        execute(InstrBuilder.of(OpCodes.INC).reg(EAX).build());
        assertEquals(0x80000000, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF));
        assertEvents("reg EAX 7FFFFFFF -> 80000000",
                "reg EFLAGS 00000000 -> 00000880", EIP_ADVANCE);
    }

    @Test
    void incKeepsCarryFlag() {
        cpu.getRegisters().setEflags(Registers.FLAG_CF);
        cpu.getRegisters().setEax(0);
        execute(InstrBuilder.of(OpCodes.INC).reg(EAX).build());
        assertEquals(1, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF), "CF unchanged by inc");
        assertEvents("reg EAX 00000000 -> 00000001", EIP_ADVANCE);
    }

    @Test
    void decFromZeroSetsSignOnly() {
        cpu.getRegisters().setEax(0);
        execute(InstrBuilder.of(OpCodes.DEC).reg(EAX).build());
        assertEquals(-1, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF));
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_OF),
                "0 - 1 does not overflow");
        assertEvents("reg EAX 00000000 -> FFFFFFFF",
                "reg EFLAGS 00000000 -> 00000080", EIP_ADVANCE);
    }

    @Test
    void decFromMinValueOverflows() {
        cpu.getRegisters().setEax(0x80000000);
        execute(InstrBuilder.of(OpCodes.DEC).reg(EAX).build());
        assertEquals(0x7FFFFFFF, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertEvents("reg EAX 80000000 -> 7FFFFFFF",
                "reg EFLAGS 00000000 -> 00000800", EIP_ADVANCE);
    }

    @Test
    void negSetsCarryAndSign() {
        cpu.getRegisters().setEax(5);
        execute(InstrBuilder.of(OpCodes.NEG).reg(EAX).build());
        assertEquals(-5, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertEvents("reg EAX 00000005 -> FFFFFFFB",
                "reg EFLAGS 00000000 -> 00000081", EIP_ADVANCE);
    }

    @Test
    void negOfMinValueOverflows() {
        cpu.getRegisters().setEax(0x80000000);
        execute(InstrBuilder.of(OpCodes.NEG).reg(EAX).build());
        assertEquals(0x80000000, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF),
                "the result 0x80000000 is negative, so SF is set");
        assertEvents("reg EFLAGS 00000000 -> 00000881", EIP_ADVANCE);
    }

    @Test
    void negMemory() {
        memory.writeWord(DATA, 5);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.NEG).mode(2).base(EBX).build());
        assertEquals(-5, memory.readWord(DATA));
        assertEvents("read [00002000] size=4 value=00000005",
                "write [00002000] size=4 00000005 -> FFFFFFFB",
                "reg EFLAGS 00000000 -> 00000081", EIP_ADVANCE);
    }

    @Test
    void notDoesNotTouchFlags() {
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEax(0x55555555);
        execute(InstrBuilder.of(OpCodes.NOT).reg(EAX).build());
        assertEquals(0xAAAAAAAA, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_IF), "IF untouched");
        assertEvents("reg EAX 55555555 -> AAAAAAAA", EIP_ADVANCE);
    }

    // --- imul ---

    @Test
    void imulPositive() {
        cpu.getRegisters().setEax(0x10000);
        cpu.getRegisters().setEbx(0x10);
        execute(InstrBuilder.of(OpCodes.IMUL).reg(EAX).mode(0).base(EBX).build());
        assertEquals(0x100000, cpu.getRegisters().getEax());
        assertEvents("reg EAX 00010000 -> 00100000", EIP_ADVANCE);
    }

    @Test
    void imulOverflowSetsOfAndCf() {
        cpu.getRegisters().setEax(0x10000);
        cpu.getRegisters().setEbx(0x10000);
        execute(InstrBuilder.of(OpCodes.IMUL).reg(EAX).mode(0).base(EBX).build());
        assertEquals(0, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF));
        // Issue #104: write-back precedes flag commit, consistent with
        // executeAlu, executeIncDec and executeShift.
        assertEvents("reg EAX 00010000 -> 00000000", "reg EFLAGS 00000000 -> 00000841",
                EIP_ADVANCE);
    }

    @Test
    void imulNegative() {
        cpu.getRegisters().setEax(-2);
        cpu.getRegisters().setEbx(3);
        execute(InstrBuilder.of(OpCodes.IMUL).reg(EAX).mode(0).base(EBX).build());
        assertEquals(-6, cpu.getRegisters().getEax());
        // Issue #104: write-back precedes flag commit.
        assertEvents("reg EAX FFFFFFFE -> FFFFFFFA", "reg EFLAGS 00000000 -> 00000080",
                EIP_ADVANCE);
    }

    // --- div, idiv, cdq ---

    @Test
    void divSmall() {
        cpu.getRegisters().setEax(100);
        cpu.getRegisters().setEbx(7);
        execute(InstrBuilder.of(OpCodes.DIV).reg(EBX).build());
        assertEquals(14, cpu.getRegisters().getEax());
        assertEquals(2, cpu.getRegisters().getEdx());
        assertEvents("reg EAX 00000064 -> 0000000E", "reg EDX 00000000 -> 00000002",
                EIP_ADVANCE);
    }

    @Test
    void divWithHighWord() {
        cpu.getRegisters().setEax(0xFFFFFFFF);
        cpu.getRegisters().setEbx(2);
        execute(InstrBuilder.of(OpCodes.DIV).reg(EBX).build());
        assertEquals(0x7FFFFFFF, cpu.getRegisters().getEax());
        assertEquals(1, cpu.getRegisters().getEdx());
        assertEvents("reg EAX FFFFFFFF -> 7FFFFFFF", "reg EDX 00000000 -> 00000001",
                EIP_ADVANCE);
    }

    @Test
    void idivExact() {
        cpu.getRegisters().setEax(100);
        cpu.getRegisters().setEbx(0xFFFFFFFE); // -2
        execute(InstrBuilder.of(OpCodes.IDIV).reg(EBX).build());
        assertEquals(-50, cpu.getRegisters().getEax());
        assertEquals(0, cpu.getRegisters().getEdx());
        assertEvents("reg EAX 00000064 -> FFFFFFCE", EIP_ADVANCE);
    }

    @Test
    void idivNegativeDividend() {
        cpu.getRegisters().setEax(100);
        cpu.getRegisters().setEdx(0xFFFFFFFF);
        cpu.getRegisters().setEbx(0xFFFFFFFD); // -3
        execute(InstrBuilder.of(OpCodes.IDIV).reg(EBX).build());
        assertEquals(0x55555534, cpu.getRegisters().getEax());
        assertEquals(0, cpu.getRegisters().getEdx());
        assertEvents("reg EAX 00000064 -> 55555534", "reg EDX FFFFFFFF -> 00000000",
                EIP_ADVANCE);
    }

    @Test
    void cdqSignExtends() {
        cpu.getRegisters().setEax(-1);
        execute(InstrBuilder.of(OpCodes.CDQ).build());
        assertEquals(-1, cpu.getRegisters().getEdx());
        assertEvents("reg EDX 00000000 -> FFFFFFFF", EIP_ADVANCE);
    }

    @Test
    void cdqClearsForPositive() {
        cpu.getRegisters().setEax(5);
        cpu.getRegisters().setEdx(0xFFFFFFFF);
        execute(InstrBuilder.of(OpCodes.CDQ).build());
        assertEquals(0, cpu.getRegisters().getEdx());
        assertEvents("reg EDX FFFFFFFF -> 00000000", EIP_ADVANCE);
    }

    // --- shifts ---

    @Test
    void shlImmediate() {
        cpu.getRegisters().setEax(1);
        execute(InstrBuilder.of(OpCodes.SHL).reg(EAX).imm(4).build());
        assertEquals(16, cpu.getRegisters().getEax());
        assertEvents("reg EAX 00000001 -> 00000010", EIP_ADVANCE);
    }

    @Test
    void shlCarryOutAndOverflow() {
        cpu.getRegisters().setEax(0x80000000);
        execute(InstrBuilder.of(OpCodes.SHL).reg(EAX).imm(1).build());
        assertEquals(0, cpu.getRegisters().getEax());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_ZF));
        assertEvents("reg EAX 80000000 -> 00000000",
                "reg EFLAGS 00000000 -> 00000841", EIP_ADVANCE);
    }

    @Test
    void shrSetsCarryAndOverflow() {
        cpu.getRegisters().setEax(0x80000000);
        execute(InstrBuilder.of(OpCodes.SHR).reg(EAX).imm(1).build());
        assertEquals(0x40000000, cpu.getRegisters().getEax());
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_CF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertEvents("reg EAX 80000000 -> 40000000",
                "reg EFLAGS 00000000 -> 00000800", EIP_ADVANCE);
    }

    @Test
    void sarKeepsSign() {
        cpu.getRegisters().setEax(0x80000000);
        execute(InstrBuilder.of(OpCodes.SAR).reg(EAX).imm(1).build());
        assertEquals(0xC0000000, cpu.getRegisters().getEax());
        assertEquals(false, cpu.getRegisters().getFlag(Registers.FLAG_OF));
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_SF));
        assertEvents("reg EAX 80000000 -> C0000000",
                "reg EFLAGS 00000000 -> 00000080", EIP_ADVANCE);
    }

    @Test
    void shiftByCl() {
        cpu.getRegisters().setEcx(3);
        cpu.getRegisters().setEax(1);
        execute(InstrBuilder.of(OpCodes.SHL).reg(EAX).countFromCl().build());
        assertEquals(8, cpu.getRegisters().getEax());
        assertEvents("reg EAX 00000001 -> 00000008", EIP_ADVANCE);
    }

    @Test
    void shiftByZeroUpdatesZeroFlagOnly() {
        cpu.getRegisters().setEax(0);
        execute(InstrBuilder.of(OpCodes.SHL).reg(EAX).imm(0).build());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_ZF));
        assertEvents("reg EFLAGS 00000000 -> 00000040", EIP_ADVANCE);
    }

    @Test
    void shiftCountIsMaskedTo5Bits() {
        cpu.getRegisters().setEax(1);
        execute(InstrBuilder.of(OpCodes.SHL).reg(EAX).imm(32 + 1).build());
        assertEquals(2, cpu.getRegisters().getEax());
        assertEvents("reg EAX 00000001 -> 00000002", EIP_ADVANCE);
    }

    @Test
    void shiftMemoryOperand() {
        memory.writeWord(DATA, 0x80000000);
        cpu.getRegisters().setEbx(DATA);
        execute(InstrBuilder.of(OpCodes.SHL).mode(2).base(EBX).imm(1).build());
        assertEquals(0, memory.readWord(DATA));
        assertEvents("read [00002000] size=4 value=80000000",
                "write [00002000] size=4 80000000 -> 00000000",
                "reg EFLAGS 00000000 -> 00000841", EIP_ADVANCE);
    }

}