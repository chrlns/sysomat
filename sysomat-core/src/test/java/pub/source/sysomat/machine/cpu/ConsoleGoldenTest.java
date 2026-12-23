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

import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Golden tests for the console of task T2.3 (AGENTS.md sections 4.4 and
 * 4.5): a test program writes through the data port and through MMIO,
 * ring-3 code reaches the console with ordinary stores, and {@code out}
 * from ring 3 raises #GP.
 */
class ConsoleGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;

    private ConsoleDevice console;

    @BeforeEach
    @Override
    void setUpMachine() {
        super.setUpMachine();
        DeviceSpace deviceSpace = new DeviceSpace();
        console = new ConsoleDevice();
        deviceSpace.addDevice(console);
        cpu = new T386SxCpu(new DeviceBus(memory, deviceSpace), deviceSpace);
        cpu.addCpuListener(event -> events.add(event.describe()));
    }

    @Test
    void programWritesThroughPortAndMmio() {
        // mov eax, 'H' / out 0x60, eax / mov eax, 'i' / mov [MMIO], eax
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag().imm('H')
                .build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.OUT).immFlag().imm(0x60)
                .build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag().imm('i')
                .build());
        load(CODE + 0x30, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(0xF0001000).build());

        cpu.step();
        cpu.step();
        cpu.step();
        cpu.step();
        assertEquals("Hi", console.getOutputText(),
                "both access paths wrote to the console");
    }

    @Test
    void ring3WritesTheConsoleThroughMmio() {
        // Ring-3 code cannot use out, but MMIO is an ordinary store
        // (AGENTS.md section 4.4); page protection follows with T3.1.
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).immFlag().imm('!')
                .build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.MOV_RM_R).reg(EAX).mode(1)
                .disp(0xF0001000).build());

        cpu.step();
        cpu.step();
        assertEquals("!", console.getOutputText());
        assertEquals(CpuState.RUNNING, cpu.getState());
    }

    @Test
    void outToTheConsoleInRing3CrashesMachine() {
        cpu.getRegisters().setCpl(3);
        cpu.getRegisters().setEax('x');
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.OUT).immFlag().imm(0x60).build());
        cpu.step();
        assertEquals(CpuState.CRASHED, cpu.getState());
        assertEquals("", console.getOutputText(), "nothing was written");
    }

    @Test
    void statusRegisterReadsReady() {
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IN).immFlag().imm(0x61).build());
        cpu.step();
        assertEquals(ConsoleDevice.STATUS_READY, cpu.getRegisters().getEax());
        assertEvents(
                "reg EAX 00000000 -> 00000001",
                "reg EIP 00001000 -> 00001010");
    }
}