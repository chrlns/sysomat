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
import static org.junit.jupiter.api.Assertions.assertThrows;

import pub.source.sysomat.machine.MemoryRangeException;
import pub.source.sysomat.machine.PhysicalMemory;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the device bus of task T2.2: MMIO ranges serve device
 * registers, everything else serves the backing memory
 * (AGENTS.md sections 4.4 and 4.5).
 */
class DeviceBusTest {

    private final PhysicalMemory memory = new PhysicalMemory(64 * 1024);
    private final DeviceSpace space = new DeviceSpace();
    private final TimerDevice timer = new TimerDevice();
    private final DeviceBus bus;

    {
        bus = new DeviceBus(memory, space);
        space.addDevice(timer);
    }

    @Test
    void mmioWordsReachTheDevice() {
        bus.writeWord(0xF0000000, 6);
        assertEquals(6, timer.getReload());
        assertEquals(6, bus.readWord(0xF0000000));
        bus.writeWord(0xF0000004, TimerDevice.CONTROL_ENABLE);
        assertEquals(true, timer.isEnabled());
        assertEquals(TimerDevice.CONTROL_ENABLE, bus.readWord(0xF0000004));
    }

    @Test
    void otherAddressesReachTheBackingMemory() {
        bus.writeWord(0x2000, 7);
        assertEquals(7, bus.readWord(0x2000));
        bus.writeByte(0x2001, 0xAB);
        assertEquals(0xAB, bus.readByte(0x2001));
    }

    @Test
    void byteAccessesInsideMmioRangesAreRejected() {
        assertThrows(MemoryRangeException.class, () -> bus.readByte(0xF0000000));
        assertThrows(MemoryRangeException.class, () -> bus.writeByte(0xF0000004, 1));
    }

    @Test
    void unalignedWordsInsideMmioRangesHitTheRangeCheck() {
        // The device bus rejects the unaligned access itself; it must
        // not fall through to the backing memory.
        assertThrows(MemoryRangeException.class, () -> bus.readWord(0xF0000002));
        assertThrows(MemoryRangeException.class, () -> bus.writeWord(0xF000000A, 1));
    }

    @Test
    void constructorsRejectNulls() {
        assertThrows(IllegalArgumentException.class,
                () -> new DeviceBus(null, space));
        assertThrows(IllegalArgumentException.class,
                () -> new DeviceBus(memory, null));
    }
}