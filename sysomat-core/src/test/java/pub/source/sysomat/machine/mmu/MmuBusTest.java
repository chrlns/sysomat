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
package pub.source.sysomat.machine.mmu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import pub.source.sysomat.machine.MemoryRangeException;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.DoubleFaultException;
import pub.source.sysomat.machine.cpu.PageFaultException;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.MmioAccessException;
import pub.source.sysomat.machine.devices.TimerDevice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for the physical-access classification of {@link MmuBus}.
 * Paging-infrastructure failures become #DF, while device rule
 * violations and direct PG=0 range errors retain their original type.
 */
class MmuBusTest {

    private static final int PD = 0x3000;
    private static final int PT = 0x4000;
    private static final int VIRT = 0x00400000;
    private static final int MISSING_FRAME = 0x20000;
    private static final int TIMER_MMIO = 0xF0000000;

    private PhysicalMemory memory;
    private Registers registers;
    private DeviceSpace deviceSpace;
    private MmuBus bus;

    @BeforeEach
    void setUpBus() {
        memory = new PhysicalMemory(64 * 1024);
        registers = new Registers();
        deviceSpace = new DeviceSpace();
        bus = new MmuBus(new DeviceBus(memory, deviceSpace), registers);
        registers.setCr3(PD);
        registers.setCr0(Registers.CR0_PG);
    }

    @Test
    void presentMappingToMissingFrameRaisesDoubleFault() {
        map(VIRT, MISSING_FRAME, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);

        DoubleFaultException fault = assertThrows(DoubleFaultException.class,
                () -> bus.readWord(VIRT));

        assertEquals(8, fault.getVector());
        assertEquals(0, fault.getErrorCode());
    }

    @Test
    void nonPresentMappingRemainsPageFault() {
        memory.writeWord(PD + ((VIRT >>> 22) & 0x3FF) * 4,
                PT | Mmu.ENTRY_PRESENT);

        PageFaultException fault = assertThrows(PageFaultException.class,
                () -> bus.readWord(VIRT));

        assertEquals(14, fault.getVector());
        assertEquals(VIRT, fault.getFaultAddress());
    }

    @Test
    void mmioRuleViolationsKeepTheirDistinctType() {
        deviceSpace.addDevice(new TimerDevice());
        map(VIRT, TIMER_MMIO, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);

        assertThrows(MmioAccessException.class, () -> bus.readByte(VIRT));
        assertThrows(MmioAccessException.class, () -> bus.readWord(VIRT + 2));
    }

    @Test
    void deviceRegisteredLaterTakesPrecedenceOverMissingRam() {
        map(VIRT, TIMER_MMIO, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        assertThrows(DoubleFaultException.class, () -> bus.readWord(VIRT),
                "before registration the address has no backing resource");

        TimerDevice timer = new TimerDevice();
        deviceSpace.addDevice(timer);
        bus.writeWord(VIRT, 17);

        assertEquals(17, timer.getReload(), "the device now serves the same address");
        assertEquals(17, bus.readWord(VIRT));
    }

    @Test
    void straddlingWriteToMissingFrameHasNoPartialEffect() {
        map(VIRT, 0x1000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        map(VIRT + Mmu.PAGE_SIZE, MISSING_FRAME,
                Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);

        assertThrows(DoubleFaultException.class,
                () -> bus.writeWord(VIRT + Mmu.PAGE_SIZE - 2, 0x11223344));

        assertEquals(0, memory.readWord(0x1000 + Mmu.PAGE_SIZE - 2),
                "the physical preflight prevents a partial first-page write");
    }

    @Test
    void directPg0RangeErrorKeepsItsOriginalType() {
        registers.setCr0(0);

        assertThrows(MemoryRangeException.class, () -> bus.readWord(MISSING_FRAME));
    }

    private void map(int virtualBase, int physicalBase, int leafFlags) {
        memory.writeWord(PD + ((virtualBase >>> 22) & 0x3FF) * 4,
                PT | Mmu.ENTRY_PRESENT);
        memory.writeWord(PT + ((virtualBase >>> 12) & 0x3FF) * 4,
                physicalBase | leafFlags);
    }
}
