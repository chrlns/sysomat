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

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.image.BufferedImage;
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
    @DisplayName("a narrow hardware split gives the mainboard more width")
    void hardwareSplitGivesMainboardMoreWidthWhenNeeded() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));
        panel.setSize(1200, 800);
        layout(panel);
        JSplitPane split = SwingTestSupport.find(panel, JSplitPane.class)
                .get(0);

        int left = split.getLeftComponent().getWidth();
        int right = split.getRightComponent().getWidth();
        assertTrue(left < right);
        assertTrue(right >= 760,
                "the mainboard must retain its two-column width");
    }

    @Test
    @DisplayName("a wide hardware split starts approximately half and half")
    void hardwareSplitStartsHalfAndHalfOnWideScreens() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));
        panel.setSize(1800, 800);
        layout(panel);
        JSplitPane split = SwingTestSupport.find(panel, JSplitPane.class)
                .get(0);

        int left = split.getLeftComponent().getWidth();
        int right = split.getRightComponent().getWidth();
        assertEquals(0.5, (double) left / (left + right), 0.05);
    }

    @Test
    @DisplayName("the mainboard restores two columns when it becomes wide")
    void mainboardRestoresTwoColumnsWhenWide() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));
        MainboardPanel board = SwingTestSupport.find(panel,
                MainboardPanel.class).get(0);
        Component memoryCard = board.getComponent(1);
        GridBagLayout layout = (GridBagLayout) board.getLayout();

        board.setSize(900, 600);
        layout(board);
        assertEquals(1, layout.getConstraints(memoryCard).gridx);

        board.setSize(500, 600);
        layout(board);
        assertEquals(0, layout.getConstraints(memoryCard).gridx);
        assertEquals(1, layout.getConstraints(memoryCard).gridy);

        board.setSize(900, 600);
        layout(board);
        assertEquals(1, layout.getConstraints(memoryCard).gridx);
        assertEquals(0, layout.getConstraints(memoryCard).gridy);
    }

    @Test
    @DisplayName("selected CPU pins have visible pads on the PCB")
    void selectedCpuPinsHaveVisibleBoardPads() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));
        panel.setSize(1200, 800);
        layout(panel);
        MainboardPanel board = SwingTestSupport.find(panel,
                MainboardPanel.class).get(0);
        CpuHardwarePanel cpu = SwingTestSupport.find(panel,
                CpuHardwarePanel.class).get(0);
        BufferedImage image = new BufferedImage(board.getWidth(),
                board.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            board.paint(graphics);
        } finally {
            graphics.dispose();
        }

        int pad = RetroPalette.WORKBENCH.pcbPad().getRGB();
        for (Point pin : cpu.connectionPins()) {
            Point boardPin = relativePoint(cpu, pin, board);
            assertTrue(containsColor(image, boardPin, pad),
                    "missing PCB pad at CPU pin " + boardPin);
        }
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
        panel.applyTheme();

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

    private static Point relativePoint(Component component, Point point,
            Container ancestor) {
        int x = point.x;
        int y = point.y;
        Component current = component;
        while (current != null && current != ancestor) {
            x += current.getX();
            y += current.getY();
            current = current.getParent();
        }
        if (current != ancestor) {
            throw new AssertionError("component is not inside the mainboard");
        }
        return new Point(x, y);
    }

    private static boolean containsColor(BufferedImage image, Point center,
            int rgb) {
        for (int y = Math.max(0, center.y - 4);
                y <= Math.min(image.getHeight() - 1, center.y + 4); y++) {
            for (int x = Math.max(0, center.x - 4);
                    x <= Math.min(image.getWidth() - 1, center.x + 4); x++) {
                if (image.getRGB(x, y) == rgb) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container childContainer) {
                layout(childContainer);
            }
        }
    }
}
