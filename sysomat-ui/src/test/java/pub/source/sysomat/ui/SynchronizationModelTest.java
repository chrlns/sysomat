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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.ui.SynchronizationModel.BankerSnapshot;
import pub.source.sysomat.ui.SynchronizationModel.Snapshot;
import pub.source.sysomat.ui.SynchronizationModel.WordRow;

/** Tests for the read-only synchronization snapshots. */
class SynchronizationModelTest {

    @Test
    void capturesLabelledWordsWithoutAdvancingTheCpu() throws Exception {
        Program program = SynchronizationTestSupport.program(
                "15-producer-consumer.sysc");
        Loader loader = SynchronizationTestSupport.loadCopies(program, 2);
        EventLog events = new EventLog();
        events.attach(loader.getCpu());
        long logicalTime = loader.getCpu().getLogicalTime();
        long tlbHits = loader.getMmu().getTlb().getHitCount();
        long tlbMisses = loader.getMmu().getTlb().getMissCount();

        Snapshot snapshot = new SynchronizationModel(loader).getSnapshot();

        assertEquals(2, snapshot.getProcesses().size());
        assertEquals(2, snapshot.getWaits().size());
        assertTrue(snapshot.getWaitCycle().isEmpty());
        assertEquals(2, word(snapshot, "syncProcessCount").getValue());
        assertEquals(1, word(snapshot, "emptyCount").getValue());
        assertEquals(logicalTime, snapshot.getLogicalTime());
        assertEquals(logicalTime, loader.getCpu().getLogicalTime());
        assertEquals(tlbHits, loader.getMmu().getTlb().getHitCount());
        assertEquals(tlbMisses, loader.getMmu().getTlb().getMissCount());
        assertEquals(0, events.size());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.getWords().clear());
    }

    @Test
    void detectsTheCanonicalDeadlockCycle() throws Exception {
        Program program = SynchronizationTestSupport.program(
                "18-deadlock.sysc");
        Loader loader = SynchronizationTestSupport.loadCopies(program, 2);
        SynchronizationTestSupport.runSteps(loader, 20000);

        Snapshot snapshot = new SynchronizationModel(loader).getSnapshot();

        assertEquals(2, snapshot.getWaits().get(0).getTargetPid());
        assertEquals(1, snapshot.getWaits().get(1).getTargetPid());
        assertEquals(List.of(1, 2), snapshot.getWaitCycle());
        assertEquals(2, snapshot.getProcesses().get(0).getWaitFor());
        assertEquals(1, snapshot.getProcesses().get(1).getWaitFor());
    }

    @Test
    void capturesBankerMatricesAndSafeSequence() throws Exception {
        Program program = SynchronizationTestSupport.program(
                "19-bankers-algorithm.sysc");
        Loader loader = new Loader(SynchronizationTestSupport.RAM);
        loader.load(program);
        SynchronizationTestSupport.runToEndOrFail(loader, 200000);

        BankerSnapshot banker = new SynchronizationModel(loader)
                .getSnapshot().getBanker();

        assertEquals(3, banker.getProcessCount());
        assertEquals(2, banker.getResourceCount());
        assertEquals(List.of(1, 1), banker.getAvailable());
        assertEquals(List.of(2, 2), banker.getWork());
        assertEquals(List.of(2, 2), banker.getMaximum().get(0));
        assertEquals(List.of(0, 1), banker.getAllocation().get(1));
        assertEquals(List.of(1, 2), banker.getNeed().get(0));
        assertEquals(List.of(1, 1, 1), banker.getFinish());
        assertEquals(List.of(1, 0, 2), banker.getSafe());
        assertEquals(3, banker.getSafeLength());
        assertEquals(1, banker.getSafeResult());
    }

    @Test
    void rebindingClearsObservationMetadata() throws Exception {
        Program program = SynchronizationTestSupport.program(
                "19-bankers-algorithm.sysc");
        Loader loader = new Loader(SynchronizationTestSupport.RAM);
        loader.load(program);
        SynchronizationModel model = new SynchronizationModel(loader);
        assertTrue(model.getSnapshot().isMetadataPresent());

        model.setLoader(TestMachines.sampleLoader());

        Snapshot snapshot = model.getSnapshot();
        assertFalse(snapshot.isMetadataPresent());
        assertEquals(-1, snapshot.getSharedFrame());
        assertTrue(snapshot.getWords().isEmpty());
        assertTrue(snapshot.getWaits().isEmpty());
        assertNull(snapshot.getBanker());
    }

    private static WordRow word(Snapshot snapshot, String symbol) {
        return snapshot.getWords().stream()
                .filter(row -> symbol.equals(row.getSymbol()))
                .findFirst().orElseThrow();
    }
}
