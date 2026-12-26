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
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.EventLog;

/** Tests for the read-only hardware bus-strip model. */
class BusStripModelTest {

    @Test
    @DisplayName("bus statistics use all data events, not the display filter")
    void capturesDataAccessStatistics() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel.Snapshot machine =
                new SystemOverviewModel(loader).getSnapshot();
        EventListModel events = new EventListModel(2);
        events.append(0, EventLog.Entry.Kind.MEMORY_READ,
                "read [00001000]");
        events.append(1, EventLog.Entry.Kind.REGISTER_WRITE, "reg EAX");
        events.append(2, EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0001000]");
        events.setFilter(EventLog.Entry.Kind.REGISTER_WRITE, null);

        BusStripModel.Snapshot snapshot =
                BusStripModel.capture(machine, events);

        assertEquals(2, snapshot.getDataAccesses());
        assertEquals("write [F0001000]", snapshot.getLastAccess());
        long hits = machine.getTlbHits();
        long misses = machine.getTlbMisses();
        double expected = hits + misses == 0 ? 0.0
                : (double) hits / ((double) hits + misses);
        assertEquals(expected, snapshot.getTlbHitRate(), 0.000001);
        assertTrue(snapshot.getTlbHitRate() >= 0.0);
        assertTrue(snapshot.getTlbHitRate() <= 1.0);
    }

    @Test
    @DisplayName("an absent event model produces an empty, zeroed strip")
    void absentEventModelIsZeroed() {
        SystemOverviewModel.Snapshot machine = new SystemOverviewModel(
                TestMachines.sampleLoader()).getSnapshot();

        BusStripModel.Snapshot snapshot =
                BusStripModel.capture(machine, null);

        assertEquals(0, snapshot.getDataAccesses());
        assertEquals("", snapshot.getLastAccess());
    }
}
