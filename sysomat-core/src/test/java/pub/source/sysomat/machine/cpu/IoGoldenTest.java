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
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.TimerDevice;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Golden tests for the port I/O instructions and the timer device of
 * task T2.2 (AGENTS.md sections 4.5 and 4.7): {@code in}/{@code out}
 * through ports and MMIO, the timer tick per instruction, the pending
 * interrupt with IF=0 and the wake-up of a waiting CPU.
 */
class IoGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;
    private static final int EBX = 1;
    private static final int EDX = 3;

    /** A valid user stack pointer for the frame pushes of deliveries. */
    private static final int STACK = 0x2F00;

    private DeviceSpace deviceSpace;
    private TimerDevice timer;

    @BeforeEach
    @Override
    void setUpMachine() {
        super.setUpMachine();
        deviceSpace = new DeviceSpace();
        timer = new TimerDevice();
        deviceSpace.addDevice(timer);
        cpu = new T386SxCpu(new DeviceBus(memory, deviceSpace), deviceSpace);
        cpu.addCpuListener(event -> events.add(event.describe()));
    }

    // --- in / out through ports ---

    @Test
    void outWithImmediatePortWritesTheRegister() {
        cpu.getRegisters().setEax(5);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.OUT).immFlag().imm(0x40).build());
        cpu.step();
        assertEquals(5, timer.getReload(), "the reload register received eax");
        assertEquals(5, timer.readRegister(TimerDevice.REG_REMAINING));
        assertEvents("reg EIP 00001000 -> 00001010");
    }

    @Test
    void inWithImmediatePortReadsTheRegister() {
        timer.setReload(7);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IN).immFlag().imm(0x42).build());
        cpu.step();
        assertEquals(7, cpu.getRegisters().getEax());
        assertEvents(
                "reg EAX 00000000 -> 00000007",
                "reg EIP 00001000 -> 00001010");
    }

    @Test
    void outWithEdxPortWritesTheRegister() {
        cpu.getRegisters().setEdx(0x41);
        cpu.getRegisters().setEax(TimerDevice.CONTROL_ENABLE);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.OUT).build());
        cpu.step();
        assertTrue(timer.isEnabled(), "the control register enabled the timer");
    }

    @Test
    void inWithEdxPortReadsTheRegister() {
        timer.setReload(4);
        timer.setEnabled(true);
        timer.tick();
        cpu.getRegisters().setEdx(0x42);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IN).build());
        cpu.step();
        assertEquals(3, cpu.getRegisters().getEax(), "the remaining counter");
    }

    @Test
    void unknownPortReadsZeroAndIgnoresWrites() {
        cpu.getRegisters().setEax(0x11);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.OUT).immFlag().imm(0x99).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.IN).immFlag().imm(0x99).build());
        cpu.step();
        assertEquals(0x11, cpu.getRegisters().getEax(),
                "the write to the unknown port changed nothing");
        cpu.step();
        assertEquals(0, cpu.getRegisters().getEax(),
                "the unknown port reads as zero");
    }

    @Test
    void inInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IN).immFlag().imm(0x40).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    @Test
    void outInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.OUT).immFlag().imm(0x40).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
    }

    // --- in / out through MMIO ---

    @Test
    void mmioWordsReachTheTimerLikePortsDo() {
        cpu.getRegisters().setEax(6);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(0xF0000000).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EBX).mode(1)
                .disp(0xF0000000).build());
        cpu.step();
        assertEquals(6, timer.getReload(), "the MMIO write hit the reload register");
        cpu.step();
        assertEquals(6, cpu.getRegisters().getEbx(), "the MMIO read came back");
        assertEvents(
                "write [F0000000] size=4 00000000 -> 00000006",
                "reg EIP 00001000 -> 00001010",
                "read [F0000000] size=4 value=00000006",
                "reg EBX 00000000 -> 00000006",
                "reg EIP 00001010 -> 00001020");
    }

    // --- the timer tick per instruction ---

    @Test
    void timerFiresVector32AfterReloadTicks() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(TimerDevice.INTERRUPT_VECTOR, 0,
                (vector, frame, registers) -> delivered.add(vector));
        timer.setReload(2);
        timer.setEnabled(true);
        cpu.getRegisters().setEsp(STACK);
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();
        assertFalse(cpu.isInterruptPending(TimerDevice.INTERRUPT_VECTOR));
        cpu.step();
        assertTrue(cpu.isInterruptPending(TimerDevice.INTERRUPT_VECTOR),
                "the second tick fires");
        assertEquals(List.of(), delivered, "not delivered yet");

        cpu.step();
        assertEquals(List.of(TimerDevice.INTERRUPT_VECTOR), delivered);
        assertFalse(cpu.isInterruptPending(TimerDevice.INTERRUPT_VECTOR));
        assertEquals(2, timer.getTicksUntilInterrupt(),
                "the counter reloaded after firing");
    }

    @Test
    void timerInterruptStaysPendingWithIf0() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(TimerDevice.INTERRUPT_VECTOR, 0,
                (vector, frame, registers) -> delivered.add(vector));
        timer.setReload(1);
        timer.setEnabled(true);
        cpu.getRegisters().setEsp(STACK);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();
        assertTrue(cpu.isInterruptPending(TimerDevice.INTERRUPT_VECTOR),
                "IF is off, the interrupt stays pending");
        assertEquals(List.of(), delivered);

        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.step();
        assertEquals(List.of(TimerDevice.INTERRUPT_VECTOR), delivered,
                "sti makes the pending interrupt visible");
    }

    @Test
    void timerWakesAHaltedCpu() {
        List<Integer> delivered = new ArrayList<>();
        cpu.registerInterruptHandler(TimerDevice.INTERRUPT_VECTOR, 0,
                (vector, frame, registers) -> delivered.add(vector));
        timer.setReload(1);
        timer.setEnabled(true);
        cpu.getRegisters().setEsp(STACK);
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.HLT).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();
        assertEquals(CpuState.WAITING, cpu.getState());
        assertTrue(cpu.isInterruptPending(TimerDevice.INTERRUPT_VECTOR),
                "the hlt tick fired the timer");

        cpu.step();
        assertEquals(CpuState.RUNNING, cpu.getState(), "the timer wakes the CPU");
        assertEquals(List.of(TimerDevice.INTERRUPT_VECTOR), delivered);
        assertEquals(CODE + 0x10, cpu.getRegisters().getEip());
    }

    @Test
    void disabledTimerNeverFires() {
        timer.setReload(1);
        timer.setEnabled(false);
        cpu.getRegisters().setEflags(Registers.FLAG_IF);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());
        cpu.step();
        cpu.step();
        cpu.step();
        assertFalse(cpu.isInterruptPending(TimerDevice.INTERRUPT_VECTOR));
        assertEquals(-1, timer.getTicksUntilInterrupt());
    }
}