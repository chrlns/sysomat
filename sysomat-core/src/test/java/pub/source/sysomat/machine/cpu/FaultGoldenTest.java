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

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Golden tests for precise CPU faults: #UD for invalid encodings and #DE
 * for division errors. Since task T2.1 the machine delivers faults
 * through the IDT instead of throwing them out of {@code step()}: with
 * no IDT and no Java handler the delivery cascades to #DF and the
 * machine ends in {@link CpuState#CRASHED}. The faulting instruction
 * still leaves no partial changes: {@code eip} points at it and the
 * registers keep their values (see {@code docs/ISA.md} section 4).
 *
 * <p>Direct bus range errors are illegal guest accesses as well: the CPU
 * contains them as #GP with error code 0 instead of allowing a Java
 * runtime exception to escape {@code step()}. Paging-infrastructure
 * failures are typed as #DF by the MMU and its bus before they reach this
 * path.</p>
 */
class FaultGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;
    private static final int EBX = 1;

    // --- #UD: invalid encodings crash the machine ---

    @Test
    void unassignedOpcodeCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(0x03).build());
    }

    @Test
    void highUnassignedOpcodeCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(0xFF).build());
    }

    @Test
    void invalidRegisterCodeCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.MOV_R_RM).reg(6).mode(0).base(0).build());
    }

    @Test
    void invalidAddressingModeCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.MOV_RM_R).mode(5).base(0).build());
    }

    @Test
    void invalidIndexScaleCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.MOV_RM_R).reg(0).mode(4).base(1)
                .index(2).scale(8).build());
    }

    @Test
    void invalidMoveWidthCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.MOVZX).reg(0).mode(2).base(1).width(4)
                .build());
    }

    @Test
    void eightBitDestinationCrashesMachine() {
        // reg code 8 = al; a 32-bit instruction may not store into it
        expectCrash(6, -1, InstrBuilder.of(OpCodes.MOV_R_RM).reg(8).mode(2).base(1).build());
    }

    // --- #UD: control registers (codes 12-15) only via mov ---

    @Test
    void incCr0CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.INC).reg(12).mode(0).build());
    }

    @Test
    void decCr2CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.DEC).reg(13).mode(0).build());
    }

    @Test
    void negCr3CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.NEG).reg(14).mode(0).build());
    }

    @Test
    void notKspCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.NOT).reg(15).mode(0).build());
    }

    @Test
    void pushCr0CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.PUSH).reg(12).mode(0).build());
    }

    @Test
    void popKspCrashesMachine() {
        // pop reads the stack first; set esp to a valid address so the
        // read succeeds and the #UD is raised on the register write
        cpu.getRegisters().setEsp(0x3000);
        expectCrash(6, -1, InstrBuilder.of(OpCodes.POP).reg(15).mode(0).build());
    }

    @Test
    void addCr0EaxCrashesMachine() {
        // add with dirFlag: dest = reg field (cr0), src = rm (eax)
        expectCrash(6, -1, InstrBuilder.of(OpCodes.ADD).reg(12).mode(0).base(0).dirFlag().build());
    }

    @Test
    void imulCr0EbxCrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.IMUL).reg(12).mode(0).base(1).build());
    }

    @Test
    void shlCr0CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.SHL).reg(12).mode(0).immFlag().imm(1).build());
    }

    @Test
    void divCr0CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.DIV).reg(12).mode(0).build());
    }

    @Test
    void idivCr0CrashesMachine() {
        expectCrash(6, -1, InstrBuilder.of(OpCodes.IDIV).reg(12).mode(0).build());
    }

    @Test
    void movToCr0AllowedInRing0() {
        cpu.getRegisters().setEax(0x80000011);
        execute(InstrBuilder.of(OpCodes.MOV_R_RM).reg(12).mode(0).base(0).build());
        assertEquals(0x80000011, cpu.getRegisters().getCr0());
    }

    @Test
    void movFromCr0AllowedInRing0() {
        cpu.getRegisters().setCr0(0x80000011);
        execute(InstrBuilder.of(OpCodes.MOV_RM_R).reg(12).mode(0).base(0).build());
        assertEquals(0x80000011, cpu.getRegisters().getEax());
    }

    // --- #DE: division errors crash the machine ---

    @Test
    void divideByZeroCrashesMachine() {
        cpu.getRegisters().setEax(100);
        cpu.getRegisters().setEbx(0);
        expectCrash(0, -1, InstrBuilder.of(OpCodes.DIV).reg(EBX).build());
        assertEquals(100, cpu.getRegisters().getEax(), "eax untouched after #DE");
        assertEquals(0, cpu.getRegisters().getEdx(), "edx untouched after #DE");
    }

    @Test
    void idivByZeroCrashesMachine() {
        cpu.getRegisters().setEax(100);
        cpu.getRegisters().setEbx(0);
        expectCrash(0, -1, InstrBuilder.of(OpCodes.IDIV).reg(EBX).build());
    }

    @Test
    void divideQuotientOverflowCrashesMachine() {
        cpu.getRegisters().setEax(0xFFFFFFFF);
        cpu.getRegisters().setEdx(0xFFFFFFFF);
        cpu.getRegisters().setEbx(1);
        expectCrash(0, -1, InstrBuilder.of(OpCodes.DIV).reg(EBX).build());
    }

    @Test
    void idivQuotientOverflowCrashesMachine() {
        // dividend = 0xFFFFFFFF80000000 = -2147483648; / -1 = 2147483648
        // does not fit into 32 bits
        cpu.getRegisters().setEax(0x80000000);
        cpu.getRegisters().setEdx(0xFFFFFFFF);
        cpu.getRegisters().setEbx(0xFFFFFFFF);
        expectCrash(0, -1, InstrBuilder.of(OpCodes.IDIV).reg(EBX).build());
    }

    // --- #GP: privileged instructions in ring 3 crash the machine ---

    @Test
    void hltInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        expectCrash(13, 0, InstrBuilder.of(OpCodes.HLT).build());
    }

    @Test
    void cliInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        expectCrash(13, 0, InstrBuilder.of(OpCodes.CLI).build());
        assertEquals(0, cpu.getRegisters().getEflags(), "eflags untouched after #GP");
    }

    @Test
    void stiInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        expectCrash(13, 0, InstrBuilder.of(OpCodes.STI).build());
        assertEquals(0, cpu.getRegisters().getEflags(), "eflags untouched after #GP");
    }

    @Test
    void privilegedInstructionsAllowedInRing0() {
        execute(InstrBuilder.of(OpCodes.STI).build());
        assertTrue(cpu.getRegisters().getFlag(Registers.FLAG_IF));
        execute(InstrBuilder.of(OpCodes.HLT).build());
        assertEquals(CpuState.WAITING, cpu.getState());
    }

    // --- bus range errors ---

    @Test
    void memoryRangeErrorRaisesGeneralProtection() {
        // Address 0x7FFFFFFF is outside the 64 KiB memory. A Java
        // handler makes the delivered vector and error code observable.
        cpu.getRegisters().setEax(1);
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEsp(0x7000);
        cpu.getRegisters().setKsp(0x8000);
        cpu.getRegisters().setIdtr(0x6000);
        List<Integer> vectors = new ArrayList<>();
        List<Integer> errorCodes = new ArrayList<>();
        List<Integer> faultingEips = new ArrayList<>();
        cpu.registerInterruptHandler(13, 0, (vector, frame, registers) -> {
            vectors.add(vector);
            errorCodes.add(frame.getErrorCode());
            faultingEips.add(frame.getEip());
        });

        execute(InstrBuilder.of(OpCodes.ADD).mode(1).disp(0x7FFFFFFF)
                .reg(EAX).dirFlag().build());

        assertEquals(List.of(13), vectors);
        assertEquals(List.of(0), errorCodes);
        assertEquals(List.of(CODE), faultingEips,
                "the faulting instruction is reported precisely");
        assertEquals(CODE, cpu.getRegisters().getEip(),
                "eip remains at the faulting instruction");
        assertEquals(CpuState.RUNNING, cpu.getState());
        assertEquals(1, cpu.getRegisters().getEax(),
                "eax is untouched after the range error");
        // Issue #45: the delivery event leads the log; the ring switch
        // and the trap frame writes follow it.
        assertEquals("exception vector=13 error=00000000 returnEIP=00001000",
                events.get(0), "the delivery event comes first");
        assertTrue(events.get(1).startsWith("reg ESP"),
                "the ring switch switches the stack next");
        assertTrue(events.stream().skip(1)
                .anyMatch(e -> e.startsWith("write [")),
                "the trap frame writes follow the delivery event");
    }

    // --- #DF delivery through a Java handler ---

    @Test
    void doubleFaultDeliveryIsVisibleBeforeCrash() {
        // Issue #45: with a Java #DF handler the cascade stays visible
        // in the log: the failed #UD delivery attempt, then the #DF
        // delivery, then its trap frame, then the crash.
        cpu.registerInterruptHandler(8, 0, (vector, frame, registers) -> {
            // observing is enough; a Java #DF delivery crashes afterwards
        });
        cpu.getRegisters().setEsp(0x7000);
        load(CODE, InstrBuilder.of(0x03).build());
        cpu.getRegisters().setEip(CODE);
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals("exception vector=6 error=none returnEIP=00001000",
                events.get(0), "the failed #UD delivery attempt");
        assertEquals("exception vector=8 error=00000000 returnEIP=00001000",
                events.get(1),
                "the subsequent #DF delivery is distinguishable");
        assertTrue(events.get(2).startsWith("write ["),
                "the #DF trap frame follows the #DF delivery event");
        assertEquals("state RUNNING -> CRASHED",
                events.get(events.size() - 1),
                "the machine crashes after the #DF handler");
    }

    // --- helpers ---

    /**
     * Loads the instruction at {@link #CODE}, points {@code eip} at it
     * and steps. With no IDT entry and no Java handler the fault fails
     * delivery, cascades to #DF and crashes the machine; the faulting
     * instruction leaves no partial changes.
     *
     * <p>Since issue #45 the log also shows the delivery attempts: the
     * original vector's {@link ExceptionDeliveryEvent} first, then the
     * #DF vector's event, then the crash. A failed delivery and the
     * subsequent #DF are therefore distinguishable in the log.
     *
     * @param vector the faulting exception vector (0 #DE, 6 #UD,
     *            13 #GP)
     * @param errorCode the error code of the original fault, or -1
     *            when the vector carries none
     */
    private void expectCrash(int vector, int errorCode, byte... instruction) {
        load(CODE, instruction);
        cpu.getRegisters().setEip(CODE);
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState(), "undelivered fault crashes");
        assertEquals(CODE, cpu.getRegisters().getEip(), "eip must still point at the "
                + "faulting instruction");
        String error = errorCode < 0 ? "none" : String.format("%08X", errorCode);
        String returnEip = String.format("%08X", CODE);
        // Filter out any memory read events that precede the fault
        // (e.g. pop reads the stack before writing the destination)
        List<String> faultEvents = events.stream()
                .filter(e -> !e.startsWith("read ["))
                .toList();
        assertEquals(List.of(
                "exception vector=" + vector + " error=" + error
                        + " returnEIP=" + returnEip,
                "exception vector=8 error=00000000 returnEIP=" + returnEip,
                "state RUNNING -> CRASHED"), faultEvents,
                "failed delivery, #DF cascade, then crash");
    }
}