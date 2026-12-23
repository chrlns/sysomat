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

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.RenderingHints;

import javax.swing.JPanel;

/**
 * Green PCB container for the components of the start-page mainboard.
 * Copper traces, pads and mounting holes are decorative; all live values
 * remain in the existing cards and hardware illustrations.
 */
final class MainboardPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final int GRID_STEP = 24;

    private Theme theme = Theme.WORKBENCH;
    private RetroPalette palette = RetroPalette.WORKBENCH;

    MainboardPanel() {
        super(new GridBagLayout());
        setOpaque(true);
        applyTheme(Theme.WORKBENCH);
    }

    /** Applies the central PCB palette for the selected theme. */
    void applyTheme(Theme theme) {
        this.theme = theme == null ? Theme.WORKBENCH : theme;
        palette = RetroPalette.forTheme(this.theme);
        setBackground(palette.pcbBackground());
        setForeground(palette.pcbSilk());
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            paintGrid(g);
            paintTraces(g);
            paintMountingHoles(g);
            g.setColor(palette.pcbSilk());
            g.setStroke(new BasicStroke(1.5f));
            g.drawRect(6, 6, Math.max(0, getWidth() - 13),
                    Math.max(0, getHeight() - 13));
        } finally {
            g.dispose();
        }
    }

    private void paintGrid(Graphics2D g) {
        Color trace = palette.pcbTrace();
        g.setColor(new Color(trace.getRed(), trace.getGreen(), trace.getBlue(),
                38));
        for (int x = GRID_STEP; x < getWidth(); x += GRID_STEP) {
            g.drawLine(x, 0, x, getHeight());
        }
        for (int y = GRID_STEP; y < getHeight(); y += GRID_STEP) {
            g.drawLine(0, y, getWidth(), y);
        }
    }

    private void paintTraces(Graphics2D g) {
        int width = getWidth();
        int height = getHeight();
        if (width < 100 || height < 100) {
            return;
        }
        g.setColor(traceColor());
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        trace(g, new int[] {12, width / 4, width / 4, width / 2},
                new int[] {18, 18, height / 5, height / 5});
        trace(g, new int[] {width - 12, width * 3 / 4, width * 3 / 4,
                width / 2}, new int[] {28, 28, height / 3, height / 3});
        trace(g, new int[] {12, width / 5, width / 5, width * 2 / 3,
                width * 2 / 3, width - 12},
                new int[] {height - 18, height - 18, height * 2 / 3,
                        height * 2 / 3, height - 18, height - 18});
        trace(g, new int[] {width / 2, width / 2, width * 3 / 4,
                width * 3 / 4}, new int[] {height - 12, height * 2 / 3,
                        height * 2 / 3, 12});
        trace(g, new int[] {width / 5, width / 5, width * 2 / 3},
                new int[] {height / 5, height * 2 / 3, height * 2 / 3});
    }

    private Color traceColor() {
        Color trace = palette.pcbTrace();
        return new Color(trace.getRed(), trace.getGreen(), trace.getBlue(), 120);
    }

    private void trace(Graphics2D g, int[] xs, int[] ys) {
        g.drawPolyline(xs, ys, xs.length);
        for (int endpoint : new int[] {0, xs.length - 1}) {
            int x = xs[endpoint];
            int y = ys[endpoint];
            g.setColor(palette.pcbPad());
            g.fillOval(x - 4, y - 4, 8, 8);
            g.setColor(palette.pcbBackground());
            g.fillOval(x - 2, y - 2, 4, 4);
            g.setColor(traceColor());
        }
    }

    private void paintMountingHoles(Graphics2D g) {
        int width = getWidth();
        int height = getHeight();
        int[][] centers = {
                {14, 14}, {width - 14, 14},
                {14, height - 14}, {width - 14, height - 14}};
        for (int[] center : centers) {
            g.setColor(palette.pcbPad());
            g.fillOval(center[0] - 6, center[1] - 6, 12, 12);
            g.setColor(palette.pcbBackground());
            g.fillOval(center[0] - 3, center[1] - 3, 6, 6);
        }
    }
}
