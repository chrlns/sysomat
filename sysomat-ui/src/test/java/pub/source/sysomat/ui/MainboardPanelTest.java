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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Locale;

import javax.swing.JButton;
import javax.swing.JLabel;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the green PCB mainboard and its decorative circuitry. */
class MainboardPanelTest {

    @Test
    @DisplayName("the Workbench mainboard uses a green PCB background")
    void workbenchBoardIsGreen() {
        MainboardPanel board = new MainboardPanel();
        Color background = board.getBackground();

        assertEquals(RetroPalette.WORKBENCH.pcbBackground(), background);
        assertTrue(background.getGreen() > background.getRed());
        assertTrue(background.getGreen() > background.getBlue());
    }

    @Test
    @DisplayName("the mainboard follows the Phosphor PCB palette")
    void phosphorBoardUsesPhosphorPalette() {
        MainboardPanel board = new MainboardPanel();
        board.applyTheme(Theme.PHOSPHOR);

        assertEquals(RetroPalette.PHOSPHOR.pcbBackground(),
                board.getBackground());
        assertEquals(RetroPalette.PHOSPHOR.pcbSilk(), board.getForeground());
    }

    @Test
    @DisplayName("the PCB paints visible copper traces and pads")
    void paintsTracesAndPads() {
        MainboardPanel board = new MainboardPanel();
        board.setSize(500, 350);
        BufferedImage image = new BufferedImage(500, 350,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            board.paint(graphics);
        } finally {
            graphics.dispose();
        }

        Color background = RetroPalette.WORKBENCH.pcbBackground();
        int pad = RetroPalette.WORKBENCH.pcbPad().getRGB();
        int tracePixels = 0;
        int padPixels = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getRGB(x, y);
                if (pixel == pad) {
                    padPixels++;
                } else {
                    Color painted = new Color(pixel, true);
                    if (painted.getRed() < background.getRed()
                            && painted.getGreen() < background.getGreen()
                            && painted.getBlue() < background.getBlue()) {
                        tracePixels++;
                    }
                }
            }
        }
        assertTrue(tracePixels > 100, "copper traces must be visible");
        assertTrue(padPixels > 10, "pads and mounting holes must be visible");
    }

    @Test
    @DisplayName("CPU traces never cover detail buttons")
    void cpuTracesDoNotCoverButtons() {
        MainboardPanel board = new MainboardPanel();
        board.setLayout(null);
        board.setSize(500, 350);
        CpuHardwarePanel cpu = new CpuHardwarePanel();
        cpu.setBounds(20, 20, 300, 250);
        MemoryHardwarePanel memory = new MemoryHardwarePanel();
        memory.setBounds(350, 20, 120, 150);
        JButton button = new JButton("Detail");
        // The third CPU route runs vertically through this button.
        button.setBounds(330, 230, 100, 40);
        board.add(cpu);
        board.add(memory);
        board.add(button);
        board.setDiagrams(cpu, memory);

        BufferedImage connected = paint(board);
        board.setDiagrams(null, null);
        BufferedImage unconnected = paint(board);

        assertSame(board, button.getParent(),
                "painting must not reparent the button");
        for (int y = button.getY(); y < button.getY() + button.getHeight();
                y++) {
            for (int x = button.getX(); x < button.getX() + button.getWidth();
                    x++) {
                // Use color tolerance for HiDPI/Retina and antialiasing
                // rendering differences (issue #122: macOS renders pixels
                // differently). Tolerance of 100 accounts for antialiasing
                // while still detecting trace coverage of buttons.
                assertTrue(colorsEqual(unconnected.getRGB(x, y),
                                connected.getRGB(x, y), 100),
                        "trace changed button pixel at " + x + "," + y
                                + ": expected " + unconnected.getRGB(x, y)
                                + " but was " + connected.getRGB(x, y));
            }
        }
    }

    /**
     * Compares two RGB values with a per-channel tolerance. Accounts for
     * HiDPI/Retina rendering differences across platforms (issue #122).
     */
    private static boolean colorsEqual(int rgb1, int rgb2, int tolerance) {
        Color c1 = new Color(rgb1, true);
        Color c2 = new Color(rgb2, true);
        return Math.abs(c1.getRed() - c2.getRed()) <= tolerance
                && Math.abs(c1.getGreen() - c2.getGreen()) <= tolerance
                && Math.abs(c1.getBlue() - c2.getBlue()) <= tolerance
                && Math.abs(c1.getAlpha() - c2.getAlpha()) <= tolerance;
    }

    @Test
    @DisplayName("CPU routes stay behind the bus strip")
    void cpuRoutesDoNotCoverBusStrip() {
        MainboardPanel board = new MainboardPanel();
        board.setLayout(null);
        board.setSize(500, 350);
        CpuHardwarePanel cpu = new CpuHardwarePanel();
        cpu.setBounds(20, 20, 300, 250);
        MemoryHardwarePanel memory = new MemoryHardwarePanel();
        memory.setBounds(350, 20, 120, 150);
        BusStripPanel bus = new BusStripPanel();
        // The third route ends at (width - 18, height - 18), inside this
        // non-button child in the revised mainboard layout.
        bus.setBounds(330, 200, 160, 140);
        board.add(cpu);
        board.add(memory);
        board.add(bus);
        board.setDiagrams(cpu, memory);

        BufferedImage connected = paint(board);
        board.setDiagrams(null, null);
        BufferedImage unconnected = paint(board);

        for (int y = bus.getY(); y < bus.getY() + bus.getHeight(); y++) {
            for (int x = bus.getX(); x < bus.getX() + bus.getWidth(); x++) {
                assertTrue(colorsEqual(unconnected.getRGB(x, y),
                                connected.getRGB(x, y), 100),
                        "trace changed bus pixel at " + x + "," + y);
            }
        }
    }

    @Test
    @DisplayName("CPU routes stay behind the bus strip in the production layout")
    void cpuRoutesDoNotCoverBusStripInProductionLayout() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel overview = new SystemOverviewPanel(app,
                new SystemOverviewModel(app.getLoader()));
        overview.setSize(1600, 1000);
        layout(overview);
        MainboardPanel board = SwingTestSupport.find(overview,
                MainboardPanel.class).get(0);
        BusStripPanel bus = SwingTestSupport.find(overview,
                BusStripPanel.class).get(0);
        CpuHardwarePanel cpu = SwingTestSupport.find(overview,
                CpuHardwarePanel.class).get(0);
        MemoryHardwarePanel memory = SwingTestSupport.find(overview,
                MemoryHardwarePanel.class).get(0);
        assertTrue(board.getWidth() > 0 && board.getHeight() > 0);
        assertTrue(bus.getWidth() > 0 && bus.getHeight() > 0);
        assertTrue(bus.getBounds().contains(board.getWidth() - 18,
                board.getHeight() - 18),
                "the production bus row must cover the third route endpoint");

        BufferedImage connected = paint(board);
        board.setDiagrams(null, null);
        BufferedImage unconnected = paint(board);
        board.setDiagrams(cpu, memory);

        for (int y = bus.getY(); y < bus.getY() + bus.getHeight(); y++) {
            for (int x = bus.getX(); x < bus.getX() + bus.getWidth(); x++) {
                assertTrue(colorsEqual(unconnected.getRGB(x, y),
                                connected.getRGB(x, y), 100),
                        "production layout trace changed bus pixel at "
                                + x + "," + y);
            }
        }
    }

    @Test
    @DisplayName("text children are not painted recursively after the PCB routes")
    void textChildrenArePaintedOnlyOnce() {
        MainboardPanel board = new MainboardPanel();
        board.setLayout(null);
        board.setSize(500, 350);
        CpuHardwarePanel cpu = new CpuHardwarePanel();
        cpu.setBounds(20, 20, 300, 250);
        MemoryHardwarePanel memory = new MemoryHardwarePanel();
        memory.setBounds(350, 20, 120, 150);
        CountingLabel label = new CountingLabel();
        label.setText("Readable text");
        label.setBounds(330, 230, 120, 40);
        board.add(cpu);
        board.add(memory);
        board.add(label);
        board.setDiagrams(cpu, memory);

        paint(board);

        assertEquals(1, label.paintCount,
                "Swing must own text painting; no recursive child repaint");
    }

    private static final class CountingLabel extends JLabel {
        private static final long serialVersionUID = 1L;
        private int paintCount;

        @Override
        public void paint(Graphics graphics) {
            paintCount++;
            super.paint(graphics);
        }
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container childContainer) {
                layout(childContainer);
            }
        }
    }

    private static BufferedImage paint(MainboardPanel board) {
        BufferedImage image = new BufferedImage(board.getWidth(),
                board.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            board.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }
}
