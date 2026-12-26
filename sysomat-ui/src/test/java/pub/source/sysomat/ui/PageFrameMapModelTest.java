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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.ui.PageFrameMapModel.FrameRow;
import pub.source.sysomat.ui.PageFrameMapModel.FrameState;
import pub.source.sysomat.ui.PageFrameMapModel.MappingRow;
import pub.source.sysomat.ui.PageFrameMapModel.Snapshot;
import pub.source.sysomat.ui.PageFrameMapModel.Transition;

/** Headless tests for the physical-page-frame map (issue #43). */
class PageFrameMapModelTest {

    @Test
    @DisplayName("every RAM frame has an identity and direct-map aliases do not occupy it")
    void capturesFramesAndOwnershipWithoutDirectMapFalsePositives() {
        Loader loader = TestMachines.sampleLoader();
        PageFrameMapModel model = new PageFrameMapModel(loader);
        Snapshot snapshot = model.getSnapshot();

        assertEquals(loader.getRamSize() / Mmu.PAGE_SIZE,
                snapshot.getFrameCount());
        for (int index = 0; index < snapshot.getFrameCount(); index++) {
            FrameRow frame = snapshot.getFrames().get(index);
            assertEquals(index, frame.getIndex());
            assertEquals(index * Mmu.PAGE_SIZE, frame.getAddress());
        }
        FrameRow dataFrame = findMapping(snapshot, TestMachines.TOTAL_VA);
        assertNotNull(dataFrame);
        assertEquals(FrameState.LOADED, dataFrame.getState());
        assertTrue(dataFrame.isDirectMapMapped(),
                "the same frame also has its kernel direct-map alias");
        MappingRow mapping = dataFrame.getMappings().stream()
                .filter(row -> row.getVirtualAddress() == TestMachines.TOTAL_VA)
                .findFirst().orElseThrow();
        assertEquals(1, mapping.getPid());
        assertEquals(loader.getKernel().getRunning().getContext().getCr3(),
                mapping.getCr3());
        assertTrue(snapshot.getFreeFrames() > 0);
        assertTrue(snapshot.getLoadedFrames() < snapshot.getFrameCount(),
                "the direct map must not mark all RAM as loaded");

        long hits = loader.getMmu().getTlb().getHitCount();
        long misses = loader.getMmu().getTlb().getMissCount();
        model.refresh();
        assertEquals(hits, loader.getMmu().getTlb().getHitCount());
        assertEquals(misses, loader.getMmu().getTlb().getMissCount(),
                "observing frames must not perform MMU translations");
    }

    @Test
    @DisplayName("swapped pages and Java page transfers are visible in logical time")
    void capturesSwappedPagesAndJavaTransfers() throws Exception {
        Loader loader = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(TestMachines.SAMPLE));
        Process second = loader.createProcess(
                new Assembler().assemble(TestMachines.SAMPLE));
        PageFrameMapModel model = new PageFrameMapModel(loader);
        assertEquals(2, model.getSnapshot().getSwappedPages().size(),
                "both writable data pages start in swap");

        for (int index = 0; index < 5; index++) {
            loader.getCpu().step();
        }
        loader.getKernel().switchTo(second);
        for (int index = 0; index < 5; index++) {
            loader.getCpu().step();
        }
        model.refresh();

        List<Transition> transitions = model.getSnapshot().getLatestTransitions();
        assertTrue(transitions.stream().anyMatch(
                transition -> transition.getKind() == Transition.Kind.PAGE_IN));
        assertTrue(transitions.stream().anyMatch(
                transition -> transition.getKind() == Transition.Kind.PAGE_OUT));
        assertEquals(transitions.size(), transitions.stream()
                .map(PageFrameMapModelTest::transferKey).distinct().count(),
                "exact callbacks and snapshot observation must not duplicate a transfer");
        assertTrue(transitions.stream().allMatch(
                transition -> transition.getLogicalTime() >= 0));
        assertTrue(transitions.stream().allMatch(
                transition -> (transition.getFrameAddress()
                        & Mmu.OFFSET_MASK) == 0));
        assertFalse(model.getSnapshot().getSwappedPages().isEmpty(),
                "the evicted process remains visible in the swap table");
    }

    @Test
    @DisplayName("mapping changes without a Java handler are observed between snapshots")
    void observesGuestStyleMappingChanges() {
        Loader loader = TestMachines.sampleLoader();
        PageFrameMapModel frames = new PageFrameMapModel(loader);
        MemoryLabModel lab = new MemoryLabModel(loader);
        MemoryLabModel.EntryRow data = lab.getSnapshot().getEntries().stream()
                .filter(entry -> entry.isLeaf()
                        && entry.getVirtualAddress() == TestMachines.TOTAL_VA)
                .findFirst().orElseThrow();
        int original = loader.getMemory().readWord(data.getPhysicalAddress());
        int swapped = (7 << 12) | Mmu.ENTRY_SWAPPED
                | (original & (Mmu.ENTRY_RW | Mmu.ENTRY_US));

        loader.getMemory().writeWord(data.getPhysicalAddress(), swapped);
        frames.refresh();
        assertTrue(frames.getSnapshot().getLatestTransitions().stream()
                .anyMatch(transition -> transition.getKind()
                        == Transition.Kind.PAGE_OUT
                        && transition.getVirtualAddress() == TestMachines.TOTAL_VA
                        && transition.getSwapSlot() == 7));

        loader.getMemory().writeWord(data.getPhysicalAddress(), original);
        frames.refresh();
        assertTrue(frames.getSnapshot().getLatestTransitions().stream()
                .anyMatch(transition -> transition.getKind()
                        == Transition.Kind.PAGE_IN
                        && transition.getVirtualAddress() == TestMachines.TOTAL_VA
                        && transition.getSwapSlot() == 7));
    }

    @Test
    @DisplayName("a trailing partial RAM frame is reserved in the frame map")
    void trailingPartialFrameIsReserved() {
        Loader loader = new Loader(1024 * 1024 + 1);

        Snapshot snapshot = new PageFrameMapModel(loader).getSnapshot();
        FrameRow partial = snapshot.getFrames().get(
                snapshot.getFrameCount() - 1);

        assertEquals(FrameState.RESERVED, partial.getState());
        assertEquals(1, 1024 * 1024 + 1 - partial.getAddress());
    }

    private static FrameRow findMapping(Snapshot snapshot, int virtualAddress) {
        for (FrameRow frame : snapshot.getFrames()) {
            for (MappingRow mapping : frame.getMappings()) {
                if (mapping.getVirtualAddress() == virtualAddress) {
                    return frame;
                }
            }
        }
        return null;
    }

    private static String transferKey(Transition transition) {
        return transition.getKind() + ":" + transition.getPid() + ":"
                + transition.getCr3() + ":" + transition.getVirtualAddress()
                + ":" + transition.getFrameAddress() + ":"
                + transition.getSwapSlot();
    }
}
