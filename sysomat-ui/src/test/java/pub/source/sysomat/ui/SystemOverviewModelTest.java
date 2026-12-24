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
                () -> assertEquals(0, snapshot.getFramePoolCapacity()),
                () -> assertEquals(loader.getTimer().getCounter(),
                        snapshot.getTimerCounter()),
                () -> assertEquals(loader.getConsole().getOutput().size(),
                        snapshot.getConsoleOutputCount()),
                () -> assertEquals(loader.getSwap().getSlot(),
                        snapshot.getSwapSlot()),
                () -> assertEquals(loader.getSwap().getFrame(),
                        snapshot.getSwapFrame()));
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
}
