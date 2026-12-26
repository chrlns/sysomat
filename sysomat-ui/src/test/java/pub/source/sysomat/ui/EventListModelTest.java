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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.EventLog;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the bounded, filterable and selectable {@link EventListModel}. */
class EventListModelTest {

    @Test
    @DisplayName("the default ring holds 100000 events")
    void defaultCapacity() {
        EventListModel model = new EventListModel();
        assertEquals(100_000, model.getCapacity());
        assertThrows(IllegalArgumentException.class,
                () -> new EventListModel(0));
    }

    @Test
    @DisplayName("the ring evicts oldest events and stale selections")
    void ringEvictsOldest() {
        EventListModel model = new EventListModel(3);
        for (int i = 1; i <= 5; i++) {
            model.append(i, EventLog.Entry.Kind.REGISTER_WRITE,
                    "event-" + i);
        }

        assertEquals(3, model.size());
        assertEquals(5, model.getLastSequence());
        assertEquals(3, model.getRowCount());
        assertTrue(model.getRow(0).contains("#3"), model.getRow(0));
        assertTrue(model.getRow(0).contains("event-3"), model.getRow(0));

        model.select(2);
        assertEquals(-1, model.getSelectedSequence(),
                "an evicted event cannot stay selected");
        model.select(4);
        assertEquals(4, model.getSelectedSequence());
        assertEquals(1, model.getSelectedRow());
    }

    @Test
    @DisplayName("category and case-insensitive text filters compose")
    void filtersCompose() {
        EventListModel model = new EventListModel();
        model.append(0, EventLog.Entry.Kind.REGISTER_WRITE, "reg EAX 0 -> 1");
        model.append(0, EventLog.Entry.Kind.MEMORY_READ, "read [00001000]");
        model.append(0, EventLog.Entry.Kind.EXTERNAL, "external: EAX hint");
        model.append(0, EventLog.Entry.Kind.EXCEPTION_DELIVERY,
                "exception vector=13 error=00000000");

        model.setFilter(EventLog.Entry.Kind.REGISTER_WRITE, null);
        assertEquals(1, model.getRowCount());
        assertTrue(model.getRow(0).contains("reg EAX"));

        model.setFilter(null, "eax");
        assertEquals(2, model.getRowCount(),
                "text matching ignores case");

        model.setFilter(EventLog.Entry.Kind.EXTERNAL, "hint");
        assertEquals(1, model.getRowCount());
        assertTrue(model.getRow(0).contains("external: EAX hint"));

        model.setFilter(EventLog.Entry.Kind.EXCEPTION_DELIVERY, null);
        assertEquals(1, model.getRowCount());
        assertTrue(model.getRow(0).contains("exception vector=13"));

        model.setFilter(null, "  ");
        assertEquals(4, model.getRowCount(), "blank clears the text filter");
    }

    @Test
    @DisplayName("selection survives filtering but has no hidden row")
    void selectionSurvivesFiltering() {
        EventListModel model = new EventListModel();
        model.append(0, EventLog.Entry.Kind.REGISTER_WRITE, "reg EAX");
        model.append(0, EventLog.Entry.Kind.MEMORY_READ, "read memory");
        model.select(1);
        assertEquals(0, model.getSelectedRow());

        model.setFilter(EventLog.Entry.Kind.MEMORY_READ, null);
        assertEquals(-1, model.getSelectedRow());
        assertEquals(1, model.getSelectedSequence());
        assertEquals("reg EAX", model.getSelectedRecord().getText());

        model.setFilter(null, null);
        assertEquals(0, model.getSelectedRow());
        model.clearSelection();
        assertNull(model.getSelectedRecord());
    }

    @Test
    @DisplayName("micro-step event lookup ignores the display filter")
    void recordsSinceIgnoresFilter() {
        EventListModel model = new EventListModel();
        model.append(0, EventLog.Entry.Kind.REGISTER_WRITE, "first");
        model.append(0, EventLog.Entry.Kind.MEMORY_READ, "second");
        model.append(1, EventLog.Entry.Kind.REGISTER_WRITE, "third");
        model.setFilter(EventLog.Entry.Kind.MEMORY_READ, null);

        List<EventListModel.Record> records = model.recordsSince(1);
        assertEquals(2, records.size());
        assertEquals("second", records.get(0).getText());
        assertEquals("third", records.get(1).getText());
    }

    @Test
    @DisplayName("readers keep an immutable snapshot during appends")
    void visibleSnapshotIsImmutable() {
        EventListModel model = new EventListModel();
        model.append(0, EventLog.Entry.Kind.STATE_CHANGE, "before");
        List<EventListModel.Record> snapshot = model.getVisibleRecords();

        model.append(1, EventLog.Entry.Kind.STATE_CHANGE, "after");

        assertEquals(1, snapshot.size(), "the old snapshot does not change");
        assertEquals(2, model.getRowCount());
        model.clear();
        assertEquals(0, model.size());
        assertEquals(0, model.getRowCount());
        assertEquals(0, model.getLastSequence());
    }

    @Test
    @DisplayName("data access statistics survive ring eviction and reset on clear")
    void dataAccessStatisticsSurviveRingEviction() {
        EventListModel model = new EventListModel(1);
        model.append(0, EventLog.Entry.Kind.MEMORY_READ,
                "read [00001000]");
        model.append(1, EventLog.Entry.Kind.REGISTER_WRITE, "reg EAX");
        model.append(2, EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0001000]");
        model.append(3, EventLog.Entry.Kind.REGISTER_WRITE, "reg EBX");
        model.setFilter(EventLog.Entry.Kind.REGISTER_WRITE, null);

        assertEquals(2, model.getMemoryAccessCount());
        assertEquals("write [F0001000]",
                model.getLastMemoryAccess().getText());
        assertEquals(1, model.getRowCount());

        model.clear();
        assertEquals(0, model.getMemoryAccessCount());
        assertNull(model.getLastMemoryAccess());
    }

    @Test
    @DisplayName("listeners observe evicted records and generation restarts")
    void listenersObserveEvictedRecordsAndGenerationRestarts() {
        EventListModel model = new EventListModel(1);
        List<Long> generations = new java.util.ArrayList<>();
        List<String> texts = new java.util.ArrayList<>();
        EventListModel.Listener listener = (source, record) -> {
            if (source != model) {
                throw new AssertionError("wrong source model");
            }
            generations.add(record.getGeneration());
            texts.add(record.getText());
        };
        model.addListener(listener);
        model.append(0, EventLog.Entry.Kind.MEMORY_READ, "first");
        model.append(1, EventLog.Entry.Kind.REGISTER_WRITE, "second");

        assertEquals(List.of("first", "second"), texts);
        long generation = model.getGeneration();
        model.clear();
        model.append(0, EventLog.Entry.Kind.MEMORY_WRITE, "third");
        assertEquals(generation + 1, model.getGeneration());
        assertEquals(generation + 1, generations.get(2));

        model.removeListener(listener);
        model.append(1, EventLog.Entry.Kind.REGISTER_WRITE, "fourth");
        assertEquals(3, texts.size());
    }
}