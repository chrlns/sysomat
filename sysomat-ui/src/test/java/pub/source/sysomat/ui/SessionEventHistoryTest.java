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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.EventLog;

/** Tests for persistent event history in the version 1 session layout. */
class SessionEventHistoryTest {

    @Test
    void roundTripAndContinuationPreserveEventSequence() {
        AppModel original = model(TestMachines.sampleLoader());
        byte[] saved;
        List<EventListModel.Record> before;
        List<EventListModel.Record> after;
        try (MachineController controller = new MachineController(
                original.getLoader(), original.getEventModel())) {
            for (int i = 0; i < 6; i++) {
                controller.step();
                controller.awaitIdle();
            }
            before = records(original);
            assertTrue(before.size() > 0);
            saved = original.saveSession();
            controller.step();
            controller.awaitIdle();
            after = records(original);
        }

        AppModel restored = model(TestMachines.sampleLoader());
        try (MachineController controller = new MachineController(
                restored.getLoader(), restored.getEventModel())) {
            restored.addPropertyChangeListener(event -> {
                if (AppModel.PROP_SESSION.equals(event.getPropertyName())) {
                    controller.setLoader(restored.getLoader(), true);
                }
            });
            restored.loadSession(saved);
            controller.awaitIdle();

            assertRecords(before, records(restored),
                    "loading must not append synthetic events");
            controller.step();
            controller.awaitIdle();
            assertRecords(after, records(restored),
                    "the continuation must be deterministic");
        }
    }

    @Test
    void exceptionDeliveryIsRestored() {
        Loader faulting = TestMachines.loader("section .text\nstart:\n"
                + "    mov eax, 65\n"
                + "    mov [0xF0001000], al\n");
        AppModel original = model(faulting);
        byte[] saved;
        List<EventLog.Entry.Kind> expectedKinds;
        List<EventListModel.Record> expected;
        try (MachineController controller = new MachineController(
                original.getLoader(), original.getEventModel())) {
            controller.step();
            controller.awaitIdle();
            controller.step();
            controller.awaitIdle();
            expected = records(original);
            expectedKinds = expected.stream().map(EventListModel.Record::getKind)
                    .toList();
            assertTrue(expectedKinds.contains(
                    EventLog.Entry.Kind.EXCEPTION_DELIVERY));
            saved = original.saveSession();
        }

        AppModel restored = model(TestMachines.sampleLoader());
        try (MachineController controller = new MachineController(
                restored.getLoader(), restored.getEventModel())) {
            restored.addPropertyChangeListener(event -> {
                if (AppModel.PROP_SESSION.equals(event.getPropertyName())) {
                    controller.setLoader(restored.getLoader(), true);
                }
            });
            restored.loadSession(saved);
            controller.awaitIdle();

            assertRecords(expected, records(restored));
            assertEquals(expectedKinds, records(restored).stream()
                    .map(EventListModel.Record::getKind).toList());
        }
    }

    @Test
    void boundedHistoryAndSequenceContinueAfterRestore() {
        EventListModel source = new EventListModel(2);
        source.append(10, EventLog.Entry.Kind.STATE_CHANGE, "one");
        source.append(11, EventLog.Entry.Kind.STATE_CHANGE, "two");
        source.append(12, EventLog.Entry.Kind.STATE_CHANGE, "three");
        byte[] data = saveWithEvents(source);
        EventListModel restored = new EventListModel(2);

        restored.restore(SessionStore.load(data).getEventHistory());

        assertEquals(2, restored.size());
        assertEquals(2, restored.getVisibleRecords().get(0).getSequence());
        assertEquals(3, restored.getVisibleRecords().get(1).getSequence());
        assertEquals(source.getGeneration(), restored.getGeneration());
        restored.append(13, EventLog.Entry.Kind.STATE_CHANGE, "four");
        assertEquals(4, restored.getLastSequence());
    }

    @Test
    void emptyHistoryRestoresSavedGeneration() {
        EventListModel source = new EventListModel();
        source.append(10, EventLog.Entry.Kind.STATE_CHANGE, "old");
        source.clear();
        byte[] data = saveWithEvents(source);
        EventListModel restored = new EventListModel();
        restored.append(11, EventLog.Entry.Kind.STATE_CHANGE, "new");

        restored.restore(SessionStore.load(data).getEventHistory());

        assertEquals(0, restored.size());
        assertEquals(0, restored.getLastSequence());
        assertEquals(source.getGeneration(), restored.getGeneration());
        assertEquals(0, restored.getMemoryAccessCount());
    }

    @Test
    void malformedAndOversizedEventDataIsRejected() {
        byte[] oversizedCount = saveWithEvents(singleEvent());
        int history = eventHistoryOffset(oversizedCount);
        ByteBuffer.wrap(oversizedCount).putInt(history,
                EventListModel.DEFAULT_CAPACITY + 1);
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(oversizedCount));

        byte[] oversizedText = saveWithEvents(singleEvent());
        int firstRecord = firstRecordOffset(oversizedText);
        ByteBuffer.wrap(oversizedText).putInt(firstRecord + 20,
                Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(oversizedText));

        byte[] invalidSequence = saveWithEvents(singleEvent());
        ByteBuffer.wrap(invalidSequence).putLong(firstRecordOffset(
                invalidSequence), 0);
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(invalidSequence));
    }

    @Test
    void layoutWithoutEventHistoryIsRejected() {
        byte[] data = saveWithEvents(singleEvent());
        byte[] oldLayout = Arrays.copyOf(data, eventHistoryOffset(data));

        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(oldLayout));
    }

    private static AppModel model(Loader loader) {
        return new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
    }

    private static EventListModel singleEvent() {
        EventListModel events = new EventListModel();
        events.append(7, EventLog.Entry.Kind.STATE_CHANGE, "event");
        return events;
    }

    private static byte[] saveWithEvents(EventListModel events) {
        return SessionStore.saveProject(Locale.ENGLISH, Theme.WORKBENCH,
                new byte[] {1, 2, 3}, new ProjectModel("Program"), List.of(),
                events.snapshot());
    }

    private static List<EventListModel.Record> records(AppModel model) {
        return List.copyOf(model.getEventModel().getVisibleRecords());
    }

    private static void assertRecords(List<EventListModel.Record> expected,
            List<EventListModel.Record> actual, String message) {
        assertEquals(expected.size(), actual.size(), message);
        for (int i = 0; i < expected.size(); i++) {
            EventListModel.Record left = expected.get(i);
            EventListModel.Record right = actual.get(i);
            assertEquals(left.getSequence(), right.getSequence(), message);
            assertEquals(left.getLogicalTime(), right.getLogicalTime(), message);
            assertEquals(left.getKind(), right.getKind(), message);
            assertEquals(left.getText(), right.getText(), message);
            assertEquals(left.getGeneration(), right.getGeneration(), message);
        }
    }

    private static void assertRecords(List<EventListModel.Record> expected,
            List<EventListModel.Record> actual) {
        assertRecords(expected, actual, "event history differs");
    }

    /** Returns the first byte of the mandatory event-history part. */
    private static int eventHistoryOffset(byte[] data) {
        ByteBuffer in = ByteBuffer.wrap(data);
        in.position(2 * Integer.BYTES);
        skipUtf(in);
        skipUtf(in);
        skipBytes(in, in.getInt());
        int documents = in.getInt();
        for (int i = 0; i < documents; i++) {
            skipString(in);
            in.getLong();
            in.getInt();
            in.getInt();
            in.get();
            in.get();
            skipString(in);
        }
        in.getInt();
        assertEquals(0, in.getInt(), "test helper expects no modules");
        return in.position();
    }

    private static int firstRecordOffset(byte[] data) {
        int history = eventHistoryOffset(data);
        assertEquals(1, ByteBuffer.wrap(data).getInt(history));
        assertEquals(0, data[history + 28],
                "the test event is not a memory access");
        return history + 29;
    }

    private static void skipUtf(ByteBuffer in) {
        skipBytes(in, Short.toUnsignedInt(in.getShort()));
    }

    private static void skipString(ByteBuffer in) {
        skipBytes(in, in.getInt());
    }

    private static void skipBytes(ByteBuffer in, int count) {
        in.position(in.position() + count);
    }
}
