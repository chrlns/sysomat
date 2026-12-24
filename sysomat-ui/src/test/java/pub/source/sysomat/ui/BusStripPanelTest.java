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

import java.util.Locale;

import javax.swing.JLabel;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.EventLog;

/** Swing tests for the read-only bus strip. */
class BusStripPanelTest {

    @Test
    @DisplayName("the strip renders protocol values and follows the theme")
    void rendersValuesAndTheme() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        events.append(0, EventLog.Entry.Kind.MEMORY_READ,
                "read [F0001000]");
        BusStripPanel panel = new BusStripPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(BusStripModel.capture(model.getSnapshot(), events));

        assertTrue(label(panel, "bus.accesses").getText()
                .contains("Data bus accesses: 1"));
        assertTrue(text(panel, "bus.lastAccess").getText()
                .contains("read [F0001000]"));

        panel.applyTheme(Theme.PHOSPHOR);
        assertEquals(RetroPalette.PHOSPHOR.panelRecessed(),
                panel.getBackground());
    }

    @Test
    @DisplayName("the overview publishes the shared event model to its strip")
    void overviewPublishesSharedEventStatistics() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        SystemOverviewPanel panel = new SystemOverviewPanel(app, model, null,
                events);
        events.append(0, EventLog.Entry.Kind.MEMORY_WRITE,
                "write [F0002000]");

        panel.refresh();

        BusStripPanel strip = SwingTestSupport.find(panel, BusStripPanel.class)
                .get(0);
        assertTrue(label(strip, "bus.accesses").getText()
                .contains("Data bus accesses: 1"));
        assertTrue(text(strip, "bus.lastAccess").getText()
                .contains("write [F0002000]"));
    }

    private static JLabel label(BusStripPanel panel, String name) {
        return SwingTestSupport.find(panel, JLabel.class).stream()
                .filter(label -> name.equals(label.getName()))
                .findFirst().orElseThrow();
    }

    private static JTextArea text(BusStripPanel panel, String name) {
        return SwingTestSupport.find(panel, JTextArea.class).stream()
                .filter(text -> name.equals(text.getName()))
                .findFirst().orElseThrow();
    }
}
