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

import javax.swing.JPanel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Headless layout tests for the main window split pane. */
class MainWindowLayoutTest {

    @Test
    @DisplayName("empty event log starts compact and divider stays resizable")
    void emptyEventLogStartsCompactAndDividerStaysResizable() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        split.setSize(800, 600);
        split.doLayout();

        assertEquals(600 - 60 - split.getDividerSize(),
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
    @DisplayName("first event expands compact log and toggle hides and restores it")
    void firstEventExpandsAndToggleHidesEventLog() {
        MainWindow.MainSplitPane split = new MainWindow.MainSplitPane(
                new JPanel(), new JPanel(), 0);
        split.setSize(800, 600);
        split.doLayout();

        split.updateEventCount(1);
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
        split.setDividerLocation(300);

        split.updateEventCount(1);
        assertEquals(300, split.getDividerLocation());

        split.setDividerLocation(split.getHeight() - split.getDividerSize());
        split.toggleEventLog();
        split.toggleEventLog();
        assertEquals(300, split.getDividerLocation());
    }
}
