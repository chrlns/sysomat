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
package pub.source.sysomat.machine.devices;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the device registry and the device bus of task T2.2
 * (AGENTS.md section 4.5).
 */
class DeviceSpaceTest {

    @Test
    void portsRouteToRegisters() {
        DeviceSpace space = new DeviceSpace();
        space.addDevice(new TimerDevice());
        space.writePort(0x40, 9);
        assertEquals(9, space.readPort(0x40));
        space.writePort(0x41, TimerDevice.CONTROL_ENABLE);
        assertEquals(TimerDevice.CONTROL_ENABLE, space.readPort(0x41));
    }

    @Test
    void unknownPortsReadZeroAndIgnoreWrites() {
        DeviceSpace space = new DeviceSpace();
        space.addDevice(new TimerDevice());
        assertEquals(0, space.readPort(0x99));
        space.writePort(0x99, 1);
        assertEquals(0, space.readPort(0x99));
        assertEquals(0, space.readPort(0x3F), "below the timer range");
        assertEquals(0, space.readPort(0x43), "above the timer range");
    }

    @Test
    void mmioRoutesToRegisters() {
        DeviceSpace space = new DeviceSpace();
        space.addDevice(new TimerDevice());
        space.writeMmio(0xF0000000, 6);
        assertEquals(6, space.readMmio(0xF0000000));
        assertTrue(space.isMmioAddress(0xF0000008));
        assertFalse(space.isMmioAddress(0xF000000C), "beyond the three registers");
        assertFalse(space.isMmioAddress(0xF0000002), "unaligned is not MMIO");
        assertTrue(space.isMmioRangeAddress(0xF0000002),
                "range detection includes unaligned addresses");
        assertFalse(space.isMmioRangeAddress(0xF000000C));
        assertFalse(space.isMmioAddress(0x2000));
    }

    @Test
    void invalidMmioAccessesAreRejected() {
        DeviceSpace space = new DeviceSpace();
        space.addDevice(new TimerDevice());
        assertThrows(IllegalArgumentException.class, () -> space.readMmio(0x2000),
                "no device there");
        assertThrows(IllegalArgumentException.class, () -> space.writeMmio(0x2000, 1));
    }

    @Test
    void overlappingDevicesAreRejected() {
        DeviceSpace space = new DeviceSpace();
        space.addDevice(new TimerDevice());
        assertThrows(IllegalArgumentException.class,
                () -> space.addDevice(new FakeDevice(0x41, 2, 0xF0000000)),
                "port overlap");
        assertThrows(IllegalArgumentException.class,
                () -> space.addDevice(new FakeDevice(0x80, 1, 0xF0000004)),
                "MMIO overlap");
        space.addDevice(new FakeDevice(0x80, 1, 0xF0001000));
        assertEquals(2, space.getDevices().size());
    }

    @Test
    void deviceListIsValidatedAndUnmodifiable() {
        DeviceSpace space = new DeviceSpace();
        assertThrows(IllegalArgumentException.class, () -> space.addDevice(null));
        space.addDevice(new TimerDevice());
        List<Device> devices = space.getDevices();
        assertThrows(UnsupportedOperationException.class,
                () -> devices.add(new FakeDevice(0x80, 1, 0xF0001000)));
    }

    /**
     * A minimal device with configurable ranges, for overlap tests.
     */
    private static final class FakeDevice implements Device {

        private final int portBase;
        private final int registerCount;
        private final int mmioBase;
        private final int[] registers;

        private FakeDevice(int portBase, int registerCount, int mmioBase) {
            this.portBase = portBase;
            this.registerCount = registerCount;
            this.mmioBase = mmioBase;
            this.registers = new int[registerCount];
        }

        @Override
        public int getPortBase() {
            return portBase;
        }

        @Override
        public int getMmioBase() {
            return mmioBase;
        }

        @Override
        public int getRegisterCount() {
            return registerCount;
        }

        @Override
        public int readRegister(int index) {
            return registers[index];
        }

        @Override
        public void writeRegister(int index, int value) {
            registers[index] = value;
        }

        @Override
        public int tick() {
            return -1;
        }
    }
}