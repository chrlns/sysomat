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
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.IdentityHashMap;
import java.util.Map;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;

/**
 * Green PCB container for the components of the start-page mainboard.
 * Copper traces, pads and mounting holes are decorative; all live values
 * remain in the existing cards and hardware illustrations.
 */
final class MainboardPanel extends JPanel implements Scrollable {

    private static final long serialVersionUID = 1L;
    private static final int GRID_STEP = 24;
    private static final int COMPACT_WIDTH = 760;

    private final Map<Component, GridBagConstraints> wideConstraints =
            new IdentityHashMap<>();
    private boolean compact;
    private Theme theme = Theme.WORKBENCH;
    private RetroPalette palette = RetroPalette.WORKBENCH;
    private CpuHardwarePanel cpuDiagram;
    private MemoryHardwarePanel memoryDiagram;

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

    /** Connects the decorative PCB routes to the actual hardware diagrams. */
    void setDiagrams(CpuHardwarePanel cpu, MemoryHardwarePanel memory) {
        cpuDiagram = cpu;
        memoryDiagram = memory;
        repaint();
    }

    @Override
    public void doLayout() {
        boolean compactNow = getWidth() < COMPACT_WIDTH;
        GridBagLayout layout = (GridBagLayout) getLayout();
        if (compactNow) {
            for (Component child : getComponents()) {
                wideConstraints.computeIfAbsent(child,
                        component -> layout.getConstraints(component));
            }
            int row = 0;
            for (Component child : getComponents()) {
                GridBagConstraints constraints = layout.getConstraints(child);
                constraints.gridx = 0;
                constraints.gridy = row++;
                constraints.gridwidth = 1;
                constraints.weightx = 1.0;
                constraints.weighty = 0.0;
                layout.setConstraints(child, constraints);
            }
        } else if (compact) {
            for (Map.Entry<Component, GridBagConstraints> entry
                    : wideConstraints.entrySet()) {
                layout.setConstraints(entry.getKey(), entry.getValue());
            }
            wideConstraints.clear();
        }
        compact = compactNow;
        super.doLayout();
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect,
            int orientation, int direction) {
        return 16;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visibleRect,
            int orientation, int direction) {
        int extent = orientation == SwingConstants.HORIZONTAL
                ? visibleRect.width : visibleRect.height;
        return Math.max(24, extent);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return false;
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

    @Override
    protected void paintChildren(Graphics graphics) {
        super.paintChildren(graphics);
        if (cpuDiagram == null || memoryDiagram == null) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            paintCpuConnections(g);
        } finally {
            g.dispose();
        }
        // CPU routes are painted above the component children so their pin
        // pads remain visible. Controls and text must still receive topmost
        // paint so routes never reduce their readability.
        paintOverlayControls(this, graphics);
    }

    private void paintOverlayControls(Component component, Graphics graphics) {
        if (component instanceof JButton || component instanceof JTextArea
                || component instanceof JLabel
                || component instanceof DeviceCardPanel
                || component instanceof BusStripPanel) {
            Rectangle bounds = boundsInBoard(component);
            Graphics componentGraphics = graphics.create(bounds.x, bounds.y,
                    bounds.width, bounds.height);
            try {
                component.paint(componentGraphics);
            } finally {
                componentGraphics.dispose();
            }
            return;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                paintOverlayControls(child, graphics);
            }
        }
    }

    private void paintCpuConnections(Graphics2D g) {
        Rectangle cpu = boundsInBoard(cpuDiagram);
        Rectangle memory = boundsInBoard(memoryDiagram);
        Point[] pins = cpuDiagram.connectionPins();
        if (cpu.width == 0 || memory.width == 0 || pins.length == 0) {
            return;
        }
        int[][] targets = {
                {memory.x + 4, memory.y + 32},
                {memory.x + 4, memory.y + memory.height / 2},
                {getWidth() - 18, getHeight() - 18}};
        g.setColor(traceColor());
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        for (int index = 0; index < pins.length; index++) {
            int startX = cpu.x + pins[index].x;
            int startY = cpu.y + pins[index].y;
            int targetX = targets[index][0];
            int targetY = targets[index][1];
            int middleX = cpu.x + cpu.width + 18 + index * 8;
            trace(g, new int[] {startX, middleX, middleX, targetX},
                    new int[] {startY, startY, targetY, targetY});
        }
    }

    private Rectangle boundsInBoard(Component component) {
        int x = 0;
        int y = 0;
        Component current = component;
        while (current != null && current != this) {
            x += current.getX();
            y += current.getY();
            current = current.getParent();
        }
        if (current != this) {
            return new Rectangle();
        }
        return new Rectangle(x, y, component.getWidth(), component.getHeight());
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
