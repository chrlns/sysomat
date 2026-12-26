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

import java.util.Objects;

/**
 * Headless values for the read-only bus strip on the hardware overview.
 * The access counter describes data-memory events in the protocol;
 * instruction fetches are not emitted as CPU events and are therefore not
 * part of this counter. The event model retains the counter and last access
 * even after its bounded visible ring has evicted older rows.
 */
final class BusStripModel {

    private BusStripModel() {
    }

    /** Captures one immutable bus-strip snapshot. */
    static Snapshot capture(SystemOverviewModel.Snapshot machine,
            EventListModel events) {
        if (machine == null) {
            throw new IllegalArgumentException("machine must not be null");
        }
        long accesses;
        EventListModel.Record last;
        if (events == null) {
            accesses = 0;
            last = null;
        } else {
            // Read both values under one monitor so a concurrent append cannot
            // produce a counter/last-access pair from different events.
            synchronized (events) {
                accesses = events.getMemoryAccessCount();
                last = events.getLastMemoryAccess();
            }
        }
        long hits = machine.getTlbHits();
        long misses = machine.getTlbMisses();
        double total = (double) hits + (double) misses;
        double hitRate = total == 0.0 ? 0.0 : hits / total;
        return new Snapshot(accesses, hitRate,
                last == null ? "" : last.getText());
    }

    /** Immutable values displayed by {@link BusStripPanel}. */
    static final class Snapshot {
        private final long dataAccesses;
        private final double tlbHitRate;
        private final String lastAccess;

        private Snapshot(long dataAccesses, double tlbHitRate,
                String lastAccess) {
            this.dataAccesses = dataAccesses;
            this.tlbHitRate = tlbHitRate;
            this.lastAccess = lastAccess;
        }

        /** @return cumulative data-memory events since the protocol reset */
        long getDataAccesses() {
            return dataAccesses;
        }

        /** @return TLB hits divided by hits plus misses, or zero without lookups */
        double getTlbHitRate() {
            return tlbHitRate;
        }

        /** @return the stable technical description of the last data access */
        String getLastAccess() {
            return lastAccess;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Snapshot)) {
                return false;
            }
            Snapshot that = (Snapshot) other;
            return dataAccesses == that.dataAccesses
                    && Double.compare(tlbHitRate, that.tlbHitRate) == 0
                    && lastAccess.equals(that.lastAccess);
        }

        @Override
        public int hashCode() {
            return Objects.hash(dataAccesses, tlbHitRate, lastAccess);
        }
    }
}
