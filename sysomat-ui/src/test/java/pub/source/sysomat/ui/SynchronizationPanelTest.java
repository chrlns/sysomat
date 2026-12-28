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

import java.util.List;
import java.util.Locale;

import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;

/** Headless Swing tests for the synchronization observation tab. */
class SynchronizationPanelTest {

    @Test
    void deadlockViewIsLocalizedAndShowsTheCycle() throws Exception {
        Program program = SynchronizationTestSupport.program(
                "18-deadlock.sysc");
        Loader loader = SynchronizationTestSupport.loadCopies(program, 2);
        SynchronizationTestSupport.runSteps(loader, 20000);
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        SynchronizationPanel panel = new SynchronizationPanel(app,
                new SynchronizationModel(loader));
        List<JTable> tables = SwingTestSupport.find(panel, JTable.class);
        List<JTextArea> areas = SwingTestSupport.find(panel, JTextArea.class);
        JScrollPane bankerScroll = SwingTestSupport.find(panel,
                JScrollPane.class).get(3);

        assertEquals(2, tables.size());
        assertEquals(2, tables.get(0).getRowCount());
        assertEquals("Wartet auf", tables.get(0).getColumnName(3));
        assertEquals("Symbol", tables.get(1).getColumnName(1));
        assertTrue(areas.get(0).getText().contains(
                "Deadlock-Zyklus: 1 -> 2 -> 1"));
        assertFalse(bankerScroll.isVisible());

        app.setLocale(Locale.ENGLISH);
        panel.applyTexts();

        assertEquals("Waits for", tables.get(0).getColumnName(3));
        assertTrue(areas.get(0).getText().contains(
                "Deadlock cycle: 1 -> 2 -> 1"));
        panel.applyTheme();
    }

    @Test
    void bankerViewShowsMatricesAndSafeSequence() throws Exception {
        Program program = SynchronizationTestSupport.program(
                "19-bankers-algorithm.sysc");
        Loader loader = new Loader(SynchronizationTestSupport.RAM);
        loader.load(program);
        SynchronizationTestSupport.runToEndOrFail(loader, 200000);
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);

        SynchronizationPanel panel = new SynchronizationPanel(app,
                new SynchronizationModel(loader));

        List<JTextArea> areas = SwingTestSupport.find(panel, JTextArea.class);
        JScrollPane bankerScroll = SwingTestSupport.find(panel,
                JScrollPane.class).get(3);
        assertTrue(bankerScroll.isVisible());
        assertTrue(areas.get(1).getText().contains(
                "Banker's algorithm: safe"));
        assertTrue(areas.get(1).getText().contains("Available: [1, 1]"));
        assertTrue(areas.get(1).getText().contains("Work: [2, 2]"));
        assertTrue(areas.get(1).getText().contains(
                "Safe sequence: P1 -> P0 -> P2"));
    }

    @Test
    void machineWithoutSharedPageShowsEmptyState() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);

        SynchronizationPanel panel = new SynchronizationPanel(app,
                new SynchronizationModel(loader));

        List<JTextArea> areas = SwingTestSupport.find(panel, JTextArea.class);
        assertTrue(areas.get(0).getText().contains("No wait-for metadata"));
        assertFalse(SwingTestSupport.find(panel, JScrollPane.class).get(3)
                .isVisible());
        assertEquals(0, SwingTestSupport.find(panel, JTable.class).get(1)
                .getRowCount());
    }
}
