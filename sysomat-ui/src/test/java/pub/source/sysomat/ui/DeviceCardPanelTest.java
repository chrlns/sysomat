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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.SwapDevice;

/** Tests for the live device cards on the hardware mainboard. */
class DeviceCardPanelTest {

    @Test
    @DisplayName("device cards show live values and clear change highlights")
    void deviceCardsShowValuesAndClearHighlights() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(model.getSnapshot());

        app.getLoader().getTimer().setReload(25);
        app.getLoader().getTimer().setEnabled(true);
        app.getLoader().getTimer().setCounter(7);
        app.getLoader().getConsole().writeRegister(ConsoleDevice.REG_DATA, 'H');
        app.getLoader().getSwap().writeRegister(SwapDevice.REG_SLOT, 3);
        panel.setSnapshot(model.refresh());

        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.SWAP));
        assertTrue(text(panel, "device.timer.values").getText().contains("25"));
        assertTrue(text(panel, "device.timer.values").getText().contains("7"));
        assertTrue(text(panel, "device.console.values").getText().contains("1"));
        assertTrue(text(panel, "device.swap.values").getText().contains("3"));

        panel.setSnapshot(model.refresh());
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.SWAP));
    }

    @Test
    @DisplayName("every device card requests its own detail view")
    void deviceCardsRequestDetails() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(new SystemOverviewModel(app.getLoader()).getSnapshot());
        List<DeviceCardPanel.DeviceKind> requested = new ArrayList<>();
        panel.setDetailHandler(requested::add);

        for (DeviceCardPanel.DeviceKind kind
                : DeviceCardPanel.DeviceKind.values()) {
            java.awt.Component card = panel.getCardPanel(kind);
            MouseEvent event = new MouseEvent(card, MouseEvent.MOUSE_CLICKED,
                    0, 0, 0, 0, 1, false);
            for (MouseListener listener : card.getMouseListeners()) {
                listener.mouseClicked(event);
            }
        }

        assertEquals(List.of(DeviceCardPanel.DeviceKind.TIMER,
                DeviceCardPanel.DeviceKind.CONSOLE,
                DeviceCardPanel.DeviceKind.SWAP), requested);
    }

    @Test
    @DisplayName("MMIO events highlight devices without requiring value changes")
    void memoryEventsHighlightAddressedDevices() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(model.getSnapshot(), events);

        events.append(0, EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0000000] size=4 00000000 -> 00000001");
        events.append(0, EventLog.Entry.Kind.MEMORY_READ,
                "read [F0001000] size=4 value=00000001");
        events.append(0, EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0002000] size=4 00000000 -> 00000003");
        panel.setSnapshot(model.refresh(), events);

        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.SWAP));

        panel.setSnapshot(model.refresh(), events);
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.SWAP));
    }

    @Test
    @DisplayName("MMIO tracking survives ring overflow and sequence restart")
    void mmioTrackingSurvivesOverflowAndClear() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel(1);
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(model.getSnapshot(), events);

        events.append(0, EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0001000] size=4 00000000 -> 00000048");
        for (int index = 0; index < 5; index++) {
            events.append(index, EventLog.Entry.Kind.REGISTER_WRITE,
                    "reg EAX " + index);
        }
        panel.setSnapshot(model.refresh(), events);
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        panel.setSnapshot(model.refresh(), events);
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));

        events.clear();
        events.append(0, EventLog.Entry.Kind.MEMORY_READ,
                "read [F0000000] size=4 value=00000001");
        panel.setSnapshot(model.refresh(), events);
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        panel.setSnapshot(model.refresh(), events);
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
    }

    @Test
    @DisplayName("refresh reads generation and device activity atomically")
    void refreshReadsGenerationAndActivityAtomically() throws Exception {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        DeviceCardPanel panel = blockingPanel(app, model, events, entered,
                release);
        AtomicReference<Throwable> appendFailure = new AtomicReference<>();
        AtomicReference<Throwable> refreshFailure = new AtomicReference<>();
        CountDownLatch appendDone = new CountDownLatch(1);
        CountDownLatch refreshDone = new CountDownLatch(1);
        Thread append = startTracked(() -> events.append(0,
                EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0000000] size=4 00000000 -> 00000001"),
                appendDone, appendFailure);
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Thread refresh = startTracked(
                    () -> panel.setSnapshot(model.refresh(), events),
                    refreshDone, refreshFailure);
            try {
                awaitEventModelWait(refresh);
                assertEquals(1L, refreshDone.getCount(),
                        "refresh finished before reaching the event-model wait");
            } finally {
                release.countDown();
            }
            join(append);
            join(refresh);

            assertNull(appendFailure.get());
            assertNull(refreshFailure.get());
            assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.TIMER),
                    "the refresh must observe the callback's activity count");
        } finally {
            release.countDown();
            panel.dispose();
        }
    }

    @Test
    @DisplayName("reset drops an in-flight event instead of resurrecting it")
    void resetDropsInFlightEvent() throws Exception {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        DeviceCardPanel panel = blockingPanel(app, model, events, entered,
                release);
        AtomicReference<Throwable> appendFailure = new AtomicReference<>();
        AtomicReference<Throwable> resetFailure = new AtomicReference<>();
        CountDownLatch appendDone = new CountDownLatch(1);
        CountDownLatch resetDone = new CountDownLatch(1);
        Thread append = startTracked(() -> events.append(0,
                EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0000000] size=4 00000000 -> 00000001"),
                appendDone, appendFailure);
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Thread reset = startTracked(panel::reset, resetDone, resetFailure);
            try {
                awaitEventModelWait(reset);
                assertEquals(1L, resetDone.getCount(),
                        "reset finished before reaching the event-model wait");
            } finally {
                release.countDown();
            }
            join(append);
            join(reset);

            assertNull(appendFailure.get());
            assertNull(resetFailure.get());
            panel.setSnapshot(model.refresh(), events);
            assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.TIMER),
                    "the pre-reset event must not repopulate cleared activity");
        } finally {
            release.countDown();
            panel.dispose();
        }
    }

    @Test
    @DisplayName("reset clears value and event baselines for a new session")
    void resetClearsBaselines() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(model.getSnapshot(), events);
        app.getLoader().getTimer().setReload(25);
        panel.setSnapshot(model.refresh(), events);
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));

        panel.reset();
        panel.setSnapshot(model.refresh(), events);
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
    }

    private static DeviceCardPanel blockingPanel(AppModel app,
            SystemOverviewModel model, EventListModel events,
            CountDownLatch entered, CountDownLatch release) {
        events.addListener((source, record) -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("timed out waiting to release callback");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        });
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(model.getSnapshot(), events);
        return panel;
    }

    private static Thread startTracked(Runnable action, CountDownLatch done,
            AtomicReference<Throwable> failure) {
        Thread thread = new Thread(() -> {
            try {
                action.run();
            } catch (Throwable throwable) {
                failure.set(throwable);
            } finally {
                done.countDown();
            }
        });
        thread.start();
        return thread;
    }

    /**
     * Waits until the other thread is actually blocked in the device panel's
     * event-model critical section, rather than merely having been started.
     */
    private static void awaitEventModelWait(Thread thread)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(50);
        while (System.nanoTime() < deadline) {
            if (thread.getState() == Thread.State.BLOCKED) {
                for (StackTraceElement frame : thread.getStackTrace()) {
                    if (DeviceCardPanel.class.getName().equals(
                            frame.getClassName())) {
                        return;
                    }
                }
            }
            if (!thread.isAlive()) {
                break;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("thread did not reach the event-model wait: "
                + thread.getState());
    }

    private static void join(Thread thread) throws InterruptedException {
        thread.join(5000);
        assertFalse(thread.isAlive(), "concurrent test thread did not finish");
    }

    private static JTextArea text(DeviceCardPanel panel, String name) {
        return SwingTestSupport.find(panel, JTextArea.class).stream()
                .filter(text -> name.equals(text.getName()))
                .findFirst().orElseThrow();
    }
}
