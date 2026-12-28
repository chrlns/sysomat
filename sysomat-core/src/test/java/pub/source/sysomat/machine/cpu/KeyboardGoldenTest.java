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

import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.KeyboardDevice;
import pub.source.sysomat.machine.devices.KeyboardEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Golden tests for keyboard ports, MMIO and interrupt requests. */
class KeyboardGoldenTest extends GoldenTestBase {

    private static final int EAX = 0;
    private static final int EBX = 1;

    private KeyboardDevice keyboard;

    @BeforeEach
    @Override
    void setUpMachine() {
        super.setUpMachine();
        DeviceSpace deviceSpace = new DeviceSpace();
        keyboard = new KeyboardDevice();
        deviceSpace.addDevice(keyboard);
        cpu = new T386SxCpu(new DeviceBus(memory, deviceSpace), deviceSpace);
        cpu.addCpuListener(event -> events.add(event.describe()));
    }

    @Test
    void portReadsAndAcknowledgeFollowTheFifoEventSequence() {
        keyboard.enqueue(new KeyboardEvent(0x41, 'A', 7));
        keyboard.enqueue(new KeyboardEvent(0x42, 'B', 8));
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.IN).immFlag().imm(0x64).build());
        load(CODE + 0x10,
                InstrBuilder.of(OpCodes.OUT).immFlag().imm(0x6A).build());
        load(CODE + 0x20, InstrBuilder.of(OpCodes.IN).immFlag().imm(0x64).build());

        cpu.step();
        cpu.step();
        cpu.step();

        assertEquals('B', cpu.getRegisters().getEax());
        assertEquals(1, keyboard.getPendingCount(),
                "only the first event was acknowledged");
        assertEvents(
                "reg EAX 00000000 -> 00000041",
                "reg EIP 00001000 -> 00001010",
                "reg EIP 00001010 -> 00001020",
                "reg EAX 00000041 -> 00000042",
                "reg EIP 00001020 -> 00001030");
    }

    @Test
    void mmioReadsTheSameEventAndTimestamp() {
        keyboard.enqueue(new KeyboardEvent(0x41, 'A', 0x100000002L));
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EBX).mode(1)
                .disp(0xF0003000).build());
        load(CODE + 0x10, InstrBuilder.of(OpCodes.MOV_R_RM).reg(EAX).mode(1)
                .disp(0xF0003014).build());

        cpu.step();
        cpu.step();

        assertEquals('A', cpu.getRegisters().getEbx());
        assertEquals(1, cpu.getRegisters().getEax());
        assertEquals(1, keyboard.getPendingCount(), "reads do not acknowledge");
        assertEventsContain("reg EBX 00000000 -> 00000041",
                "reg EAX 00000000 -> 00000001");
    }

    @Test
    void enabledInputRequestsVector33OnTheNextDeviceTick() {
        keyboard.enqueue(new KeyboardEvent(0x41, 'A', 0));
        keyboard.setInterruptEnabled(true);
        cpu.getRegisters().setEip(CODE);
        load(CODE, InstrBuilder.of(OpCodes.NOP).build());

        cpu.step();

        assertTrue(cpu.isInterruptPending(KeyboardDevice.INTERRUPT_VECTOR));
        assertEquals(1, cpu.getLogicalTime());
        assertEvents("reg EIP 00001000 -> 00001010");
    }
}
