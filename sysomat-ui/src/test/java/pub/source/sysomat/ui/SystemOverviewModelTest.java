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
package pub.source.sysomat.ui;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.RegisterId;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;

/** Headless tests for the immutable system-overview snapshots. */
class SystemOverviewModelTest {

    @Test
    @DisplayName("the snapshot contains CPU, memory, processes and OS components")
    void capturesSystemComponents() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel.Snapshot snapshot =
                new SystemOverviewModel(loader).getSnapshot();

        assertAll(
                () -> assertEquals(CpuState.RUNNING, snapshot.getCpuState()),
                () -> assertEquals(1024 * 1024, snapshot.getRamSize()),
                () -> assertEquals(1, snapshot.getRunningPid()),
                () -> assertEquals(1, snapshot.getProcesses().size()),
                () -> assertEquals(ProcessState.RUNNING,
                        snapshot.getProcesses().get(0).getState()),
                () -> assertEquals("RoundRobinScheduler",
                        snapshot.getSchedulerName()),
                () -> assertEquals("", snapshot.getPageFaultHandlerName()),
                () -> assertEquals(0, snapshot.getFramePoolCapacity()));
        for (RegisterId id : RegisterId.values()) {
            assertEquals(loader.getRegisters().get(id), snapshot.getRegister(id),
                    id.name());
        }
    }

    @Test
    @DisplayName("refresh captures new values without changing an old snapshot")
    void refreshCreatesIndependentSnapshot() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel model = new SystemOverviewModel(loader);
        SystemOverviewModel.Snapshot before = model.getSnapshot();
        long oldTime = before.getLogicalTime();
        int oldEip = before.getEip();

        loader.getCpu().step();
        SystemOverviewModel.Snapshot after = model.refresh();

        assertAll(
                () -> assertEquals(oldTime + 1, after.getLogicalTime()),
                () -> assertNotEquals(oldEip, after.getEip()),
                () -> assertEquals(oldTime, before.getLogicalTime()),
                () -> assertEquals(oldEip, before.getEip()));
    }

    @Test
    @DisplayName("rebinding observes the new machine")
    void rebindsToAnotherLoader() {
        SystemOverviewModel model = new SystemOverviewModel(
                TestMachines.sampleLoader());
        Loader other = TestMachines.loader("section .text\nstart: nop\n");

        model.setLoader(other);

        assertSame(other, model.getLoader());
        assertEquals(other.getRamSize(), model.getSnapshot().getRamSize());
    }

    @Test
    @DisplayName("a configured frame pool and Java handler are visible")
    void capturesConfiguredFramePool() throws Exception {
        Loader base = new Loader(4 * 1024 * 1024);
        base.load(new Assembler().assemble(TestMachines.SAMPLE));
        Loader pooled = base.rebuildWithFramePool(2,
                ReplacementStrategy.FIFO);

        SystemOverviewModel.Snapshot snapshot =
                new SystemOverviewModel(pooled).getSnapshot();

        assertAll(
                () -> assertEquals(2, snapshot.getFramePoolCapacity()),
                () -> assertTrue(snapshot.getFramePoolFree() <= 2),
                () -> assertEquals("PageFaultHandler",
                        snapshot.getPageFaultHandlerName()));
    }

    @Test
    @DisplayName("the process snapshot list is immutable")
    void processListIsImmutable() {
        SystemOverviewModel.Snapshot snapshot = new SystemOverviewModel(
                TestMachines.sampleLoader()).getSnapshot();

        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.getProcesses().clear());
    }

    @Test
    @DisplayName("the hardware snapshot contains RAM, TLB and device values")
    void capturesHardwareDetails() {
        Loader loader = TestMachines.sampleLoader();
        loader.getTimer().setReload(25);
        loader.getTimer().setEnabled(true);
        loader.getTimer().setCounter(7);
        loader.getConsole().writeRegister(ConsoleDevice.REG_DATA, 'H');
        loader.getSwap().writeRegister(SwapDevice.REG_SLOT, 3);
        loader.getSwap().writeRegister(SwapDevice.REG_FRAME, 0x2000);

        SystemOverviewModel.Snapshot snapshot =
                new SystemOverviewModel(loader).getSnapshot();

        assertAll(
                () -> assertEquals(4, snapshot.getRamModules().size()),
                () -> assertEquals(loader.getRamSize() / Mmu.PAGE_SIZE,
                        snapshot.getRamFreeFrames()
                                + snapshot.getRamUsedFrames()),
                () -> assertEquals(loader.getMmu().getTlb().getCapacity(),
                        snapshot.getTlbEntries().size()),
                () -> assertEquals(7, snapshot.getTimerCounter()),
                () -> assertEquals(loader.getConsole().readRegister(
                        ConsoleDevice.REG_STATUS), snapshot.getConsoleStatus()),
                () -> assertEquals(3, snapshot.getSwapSlot()),
                () -> assertEquals(loader.getSwap().getFrame(),
                        snapshot.getSwapFrame()));
        for (int slot = 0; slot < snapshot.getTlbEntries().size(); slot++) {
            assertEquals(slot, snapshot.getTlbEntries().get(slot).getSlot());
        }
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.getRamModules().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.getTlbEntries().clear());
    }

    @Test
    @DisplayName("the snapshot identifies the most recent TLB hit")
    void capturesLastTlbHit() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel model = new SystemOverviewModel(loader);
        int cr3 = loader.getRegisters().getCr3();
        loader.getMmu().translateAddress(Loader.TEXT_VA, 0, cr3, false);
        loader.getMmu().translateAddress(Loader.TEXT_VA, 0, cr3, false);

        SystemOverviewModel.Snapshot snapshot = model.refresh();
        int virtualPage = snapshot.getLastTlbHitVirtualPage();

        assertTrue(virtualPage >= 0);
        assertTrue(snapshot.getTlbEntries().stream().anyMatch(entry ->
                entry.isValid() && entry.getVirtualPage() == virtualPage));
    }

    @Test
    @DisplayName("last TLB hit follows lookup order rather than FIFO insertion")
    void lastTlbHitUsesLookupOrder() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel model = new SystemOverviewModel(loader);
        Tlb tlb = loader.getMmu().getTlb();
        tlb.flush();
        int cr3 = loader.getRegisters().getCr3();

        loader.getMmu().translateAddress(Loader.TEXT_VA, 0, cr3, false);
        loader.getMmu().translateAddress(Loader.IDT_VA, 0, cr3, false);
        loader.getMmu().translateAddress(Loader.IDT_VA, 0, cr3, false);
        loader.getMmu().translateAddress(Loader.TEXT_VA, 0, cr3, false);

        SystemOverviewModel.Snapshot snapshot = model.refresh();
        assertEquals(Loader.TEXT_VA >>> 12,
                snapshot.getLastTlbHitVirtualPage());
        assertEquals(Loader.TEXT_VA >>> 12,
                snapshot.getTlbEntries().get(0).getVirtualPage());
        assertEquals(Loader.IDT_VA >>> 12,
                snapshot.getTlbEntries().get(1).getVirtualPage());
    }

    @Test
    @DisplayName("restored TLB state does not invent a last hit")
    void restoredTlbStateDoesNotInventLastHit() {
        Loader loader = TestMachines.sampleLoader();
        Tlb tlb = loader.getMmu().getTlb();
        tlb.restoreEntry(3, 0x400, 0x2000, Mmu.ENTRY_PRESENT,
                0x2000, true);
        tlb.restoreCounters(4, 0, false, 0, 0, 0, 0);
        SystemOverviewModel model = new SystemOverviewModel(
                TestMachines.sampleLoader());

        model.setLoader(loader);
        SystemOverviewModel.Snapshot snapshot = model.getSnapshot();

        assertEquals(-1, snapshot.getLastTlbHitVirtualPage());
        assertTrue(snapshot.getTlbEntries().get(3).isValid());
    }

    @Test
    @DisplayName("a trailing partial RAM frame is reserved and capacity stays exact")
    void partialRamFrameIsReserved() {
        int ramSize = 1024 * 1024 + 1;
        Loader loader = new Loader(ramSize);

        SystemOverviewModel.Snapshot snapshot =
                new SystemOverviewModel(loader).getSnapshot();
        int capacity = snapshot.getRamModules().stream()
                .mapToInt(SystemOverviewModel.RamModuleSnapshot::getCapacity)
                .sum();
        SystemOverviewModel.RamModuleSnapshot lastModule =
                snapshot.getRamModules().get(3);

        assertEquals(ramSize, capacity);
        assertEquals(1, snapshot.getRamPartialBytes());
        assertEquals((ramSize + Mmu.PAGE_SIZE - 1) / Mmu.PAGE_SIZE,
                snapshot.getRamFreeFrames() + snapshot.getRamUsedFrames());
        assertEquals(1, lastModule.getUsedFrames(),
                "the trailing partial frame must not be reported as free");
    }
}
