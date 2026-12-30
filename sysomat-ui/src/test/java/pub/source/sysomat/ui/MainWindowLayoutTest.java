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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import javax.swing.JPanel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.EventLog;

/** Headless layout tests for the main window split pane. */
class MainWindowLayoutTest {

    @Test
    @DisplayName("empty event log starts closed and divider stays resizable")
    void emptyEventLogStartsClosedAndDividerStaysResizable() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        split.setSize(800, 600);
        split.doLayout();

        assertFalse(split.isEventLogVisible());
        assertEquals(600 - split.getDividerSize(),
                split.getDividerLocation());
        split.toggleEventLog();
        assertEquals(600 - 160 - split.getDividerSize(),
                split.getDividerLocation());
        split.setDividerLocation(300);
        split.doLayout();
        assertEquals(300, split.getDividerLocation());
    }

    @Test
    @DisplayName("populated event log keeps a larger initial height")
    void populatedEventLogKeepsLargerInitialHeight() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 1);
        split.setSize(800, 600);
        split.doLayout();

        int populatedLocation = split.getDividerLocation();
        assertEquals(600 - 160 - split.getDividerSize(), populatedLocation);
        MainWindow.MainSplitPane empty = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        empty.setSize(800, 600);
        empty.doLayout();
        assertTrue(populatedLocation < empty.getDividerLocation());
    }

    @Test
    @DisplayName("first event opens closed log without resizing and toggle restores it")
    void firstEventExpandsAndToggleHidesEventLog() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        split.setSize(800, 600);
        split.doLayout();

        split.updateEventCount(1);
        assertTrue(split.isEventLogVisible());
        assertEquals(800, split.getWidth());
        assertEquals(600, split.getHeight());
        assertEquals(600 - 160 - split.getDividerSize(),
                split.getDividerLocation());

        split.toggleEventLog();
        assertFalse(split.isEventLogVisible());
        split.doLayout();
        assertEquals(0, split.getHeight() - split.getDividerLocation()
                - split.getDividerSize());

        split.toggleEventLog();
        assertTrue(split.isEventLogVisible());
        assertEquals(600 - 160 - split.getDividerSize(),
                split.getDividerLocation());
    }

    @Test
    @DisplayName("manually hidden log stays hidden when the first event arrives")
    void hiddenEventLogStaysHiddenWhenFirstEventArrives() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        split.setSize(800, 600);
        split.doLayout();
        split.toggleEventLog();
        split.toggleEventLog();

        split.updateEventCount(1);
        assertFalse(split.isEventLogVisible());

        split.toggleEventLog();
        assertTrue(split.isEventLogVisible());
        assertEquals(600 - 160 - split.getDividerSize(),
                split.getDividerLocation());
    }

    @Test
    @DisplayName("manual divider size survives events and toggling")
    void manualDividerSizeSurvivesEventsAndToggling() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        split.setSize(800, 600);
        split.doLayout();
        split.toggleEventLog();
        split.setDividerLocation(300);

        split.updateEventCount(1);
        assertEquals(300, split.getDividerLocation());

        split.setDividerLocation(split.getHeight() - split.getDividerSize());
        split.toggleEventLog();
        split.toggleEventLog();
        assertEquals(300, split.getDividerLocation());
    }

    @Test
    @DisplayName("event rows do not change split pane preferred or minimum height")
    void eventRowsDoNotChangeSplitPaneSizeHints() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel();
        EventPanel eventPanel = new EventPanel(model, events);
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), eventPanel, 0);
        split.setSize(800, 600);
        split.doLayout();
        int preferredHeight = split.getPreferredSize().height;
        int minimumHeight = split.getMinimumSize().height;

        events.append(0, EventLog.Entry.Kind.STATE_CHANGE, "state");
        eventPanel.refresh();
        split.updateEventCount(1);
        split.doLayout();

        assertEquals(preferredHeight, split.getPreferredSize().height);
        assertEquals(minimumHeight, split.getMinimumSize().height);
        assertEquals(600, split.getHeight());
    }
}
