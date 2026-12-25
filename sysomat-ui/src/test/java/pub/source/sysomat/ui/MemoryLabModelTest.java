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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;

/** Headless and machine-integration tests for {@link MemoryLabModel}. */
class MemoryLabModelTest {

    private static final String THREE_READS = "section .text\n"
            + "start:\n"
            + "    mov eax, [total]\n"
            + "    mov eax, [total]\n"
            + "    mov eax, [total]\n"
            + "spin:\n"
            + "    jmp spin\n"
            + "section .data\n"
            + "total:\n"
            + "    dd 42\n";

    @Test
    @DisplayName("page tree and TLB are captured without changing the machine")
    void capturesPageTreeAndTlbWithoutSideEffects() {
        Loader loader = TestMachines.sampleLoader();
        MemoryLabModel model = new MemoryLabModel(loader);
        MemoryLabModel.Snapshot initial = model.getSnapshot();

        assertEquals(1, initial.getSelectedPid());
        assertNotNull(findEntry(initial, Loader.TEXT_VA),
                "the text page is in the tree");
        assertNotNull(findEntry(initial, TestMachines.TOTAL_VA),
                "the data page is in the tree");
        assertEquals(1024, initial.getEntries().stream()
                .filter(entry -> !entry.isLeaf()).count(),
                "the complete page directory is shown");
        assertTrue(initial.getEntries().stream()
                .anyMatch(entry -> entry.isLeaf() && entry.getValue() == 0),
                "empty leaf entries remain visible and editable");

        loader.getCpu().step();
        long hits = loader.getMmu().getTlb().getHitCount();
        long misses = loader.getMmu().getTlb().getMissCount();
        model.refresh();
        MemoryLabModel.Snapshot captured = model.getSnapshot();
        assertTrue(captured.getMisses() >= 1);
        assertFalse(captured.getTlbEntries().isEmpty());
        assertEquals(hits, loader.getMmu().getTlb().getHitCount());
        assertEquals(misses, loader.getMmu().getTlb().getMissCount());
        model.refresh();
        assertEquals(hits, loader.getMmu().getTlb().getHitCount(),
                "observation must not perform translations");
        assertEquals(misses, loader.getMmu().getTlb().getMissCount());

        long flushes = captured.getFlushes();
        loader.getMmu().getTlb().flush();
        model.refresh();
        assertTrue(model.getSnapshot().getTlbEntries().isEmpty());
        assertEquals(flushes + 1, model.getSnapshot().getFlushes());
    }

    @Test
    @DisplayName("a context switch selects the new address space")
    void contextSwitchSelectsNewAddressSpace() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        Process first = loader.getKernel().getRunning();
        Process second = loader.createProcess(
                new Assembler().assemble(TestMachines.SAMPLE));
        MemoryLabModel model = new MemoryLabModel(loader);
        assertEquals(first.getPid(), model.getSnapshot().getSelectedPid());

        loader.getKernel().switchTo(second);
        model.refresh();
        assertEquals(second.getPid(), model.getSnapshot().getSelectedPid());
        assertEquals(second.getContext().getCr3(),
                model.getSnapshot().getRootCr3());

        model.selectProcess(first.getPid());
        model.refresh();
        assertEquals(first.getPid(), model.getSnapshot().getSelectedPid(),
                "a manual selection survives unrelated refreshes");
        assertEquals(first.getContext().getCr3(),
                model.getSnapshot().getRootCr3());

        loader.getKernel().switchTo(first);
        model.refresh();
        assertEquals(first.getPid(), model.getSnapshot().getSelectedPid());
        loader.getKernel().switchTo(second);
        model.refresh();
        assertEquals(second.getPid(), model.getSnapshot().getSelectedPid(),
                "the next real context switch follows the running process");
    }

    @Test
    @DisplayName("clearing P and flushing the TLB faults the next access")
    void clearingPresentBitAndFlushingCausesVisiblePageFault() {
        Loader loader = TestMachines.loader(THREE_READS);
        MemoryLabModel model = new MemoryLabModel(loader);
        Process process = loader.getKernel().getRunning();

        loader.getCpu().step();
        MemoryLabModel.EntryRow data = findEntry(model.getSnapshot(),
                TestMachines.TOTAL_VA);
        assertNotNull(data);
        assertTrue(data.isLeaf());
        MemoryLabModel.writeEntryBit(loader, data.getPhysicalAddress(),
                Mmu.ENTRY_PRESENT, false);
        assertEquals(0, loader.getMemory().readWord(data.getPhysicalAddress())
                & Mmu.ENTRY_PRESENT);

        loader.getCpu().step();
        assertEquals(ProcessState.RUNNING, process.getState(),
                "the stale cached translation still serves without a flush");

        loader.getMmu().getTlb().flush();
        loader.getCpu().step();

        assertEquals(ProcessState.TERMINATED, process.getState());
        assertEquals(14, process.getFaultVector());
        assertEquals(4, process.getExitCode(),
                "not-present read from ring 3");
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        model.refresh();
        assertEquals(process.getPid(), model.getSnapshot().getSelectedPid(),
                "the terminated process stays selected to show its cause");
        assertEquals(14, model.getSnapshot().getSelectedProcess()
                .getFaultVector());
    }

    @Test
    @DisplayName("a fault cause stays selected when another process runs")
    void faultCauseStaysVisibleAcrossDispatch() throws Exception {
        Loader loader = TestMachines.loader(THREE_READS);
        Process faulting = loader.getKernel().getRunning();
        Process second = loader.createProcess(
                new Assembler().assemble(THREE_READS));
        Process third = loader.createProcess(
                new Assembler().assemble(THREE_READS));
        MemoryLabModel model = new MemoryLabModel(loader);

        loader.getCpu().step();
        MemoryLabModel.EntryRow data = findEntry(model.getSnapshot(),
                TestMachines.TOTAL_VA);
        MemoryLabModel.writeEntryBit(loader, data.getPhysicalAddress(),
                Mmu.ENTRY_PRESENT, false);
        loader.getMmu().getTlb().flush();
        loader.getCpu().step();

        assertEquals(ProcessState.TERMINATED, faulting.getState());
        assertEquals(second.getPid(), loader.getKernel().getRunning().getPid(),
                "the kernel dispatches another ready process in the same step");
        model.refresh();
        assertEquals(faulting.getPid(), model.getSnapshot().getSelectedPid(),
                "the view must not jump away from the visible fault cause");
        assertEquals(14, model.getSnapshot().getSelectedProcess()
                .getFaultVector());

        loader.getKernel().switchTo(third);
        model.refresh();
        assertEquals(faulting.getPid(), model.getSnapshot().getSelectedPid(),
                "the fault selection stays pinned across later switches");
        model.selectProcess(third.getPid());
        model.refresh();
        assertEquals(third.getPid(), model.getSnapshot().getSelectedPid(),
                "an explicit selection releases the fault pin");
    }

    @Test
    @DisplayName("the snapshot maps global and per-process fault statistics")
    void snapshotContainsReplacementStatistics() throws Exception {
        Loader loader = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(TestMachines.SAMPLE));
        Process second = loader.createProcess(
                new Assembler().assemble(TestMachines.SAMPLE));
        for (int i = 0; i < 5; i++) {
            loader.getCpu().step();
        }
        loader.getKernel().switchTo(second);
        for (int i = 0; i < 5; i++) {
            loader.getCpu().step();
        }
        MemoryLabModel model = new MemoryLabModel(loader);

        MemoryLabModel.Snapshot snapshot = model.getSnapshot();
        assertEquals(2, snapshot.getFrameCount());
        assertEquals(ReplacementStrategy.FIFO,
                snapshot.getReplacementStrategy());
        assertEquals(2, snapshot.getTotalPageFaults());
        assertEquals(2, snapshot.getProcesses().size());
        for (MemoryLabModel.ProcessRow process : snapshot.getProcesses()) {
            assertEquals(1, process.getPageFaults(),
                    "PID " + process.getPid() + " has its own fault count");
        }
    }

    @Test
    @DisplayName("entry edits validate the bit and physical address")
    void entryEditsValidateArguments() {
        Loader loader = TestMachines.sampleLoader();
        assertThrows(IllegalArgumentException.class,
                () -> MemoryLabModel.writeEntryBit(loader, 0x2000, 1 << 3, true));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryLabModel.writeEntryBit(loader, 0x2001,
                        Mmu.ENTRY_PRESENT, true));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryLabModel.writeEntryBit(loader, -4,
                        Mmu.ENTRY_PRESENT, true));
    }

    private static MemoryLabModel.EntryRow findEntry(
            MemoryLabModel.Snapshot snapshot, int virtualAddress) {
        for (MemoryLabModel.EntryRow entry : snapshot.getEntries()) {
            if (entry.isLeaf() && entry.getVirtualAddress() == virtualAddress) {
                return entry;
            }
        }
        return null;
    }
}
