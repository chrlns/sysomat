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

import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.devices.ConsoleDevice;

/** Tests for the start-page hardware overview layout and model sharing. */
class HardwareOverviewTest {

    @Test
    @DisplayName("the start page places the CRT monitor left of the mainboard")
    void startPageHasMonitorLeftAndMainboardRight() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));

        JSplitPane split = SwingTestSupport.find(panel, JSplitPane.class)
                .get(0);
        assertTrue(split.getLeftComponent() instanceof CrtMonitorPanel);
        assertTrue(split.getRightComponent() instanceof JScrollPane);
        JScrollPane boardScroll = (JScrollPane) split.getRightComponent();
        assertTrue(boardScroll.getViewport().getView() instanceof MainboardPanel);
    }

    @Test
    @DisplayName("the monitor follows runtime theme changes")
    void monitorFollowsRuntimeThemeChanges() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));
        CrtMonitorPanel monitor = SwingTestSupport.find(panel,
                CrtMonitorPanel.class).get(0);
        JTextArea output = SwingTestSupport.find(monitor, JTextArea.class)
                .get(0);

        app.setTheme(Theme.PHOSPHOR);
        panel.applyVariant();

        assertEquals(RetroPalette.PHOSPHOR.background(),
                output.getBackground());
        assertEquals(RetroPalette.PHOSPHOR.ink(), output.getForeground());
    }

    @Test
    @DisplayName("the monitor and console tab share the same console snapshot")
    void monitorAndConsoleTabShareConsoleSnapshot() {
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        ConsoleModel console = new ConsoleModel(app.getLoader());
        SystemOverviewPanel overview = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()), console);
        app.getLoader().getConsole().writeRegister(ConsoleDevice.REG_DATA, 'H');
        app.getLoader().getConsole().writeRegister(ConsoleDevice.REG_DATA, 'i');
        overview.refresh();

        assertTrue(SwingTestSupport.find(overview, JTextArea.class).stream()
                .anyMatch(text -> text.getText().contains("Hi")));

        ConsolePanel consoleTab = new ConsolePanel(app, console);
        JTextArea tabOutput = SwingTestSupport.find(consoleTab, JTextArea.class)
                .get(0);
        assertEquals("Hi", tabOutput.getText());
    }
}
