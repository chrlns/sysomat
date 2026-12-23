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

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.RenderingHints;

import javax.swing.JPanel;

/**
 * PCB-style container for the components of the start-page mainboard.
 * The grid is decorative; all live values remain in the existing cards and
 * hardware illustrations.
 */
final class MainboardPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final int GRID_STEP = 24;

    MainboardPanel() {
        super(new GridBagLayout());
        setOpaque(true);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            Color foreground = getForeground();
            if (foreground != null) {
                g.setColor(new Color(foreground.getRed(), foreground.getGreen(),
                        foreground.getBlue(), 24));
                for (int x = GRID_STEP; x < getWidth(); x += GRID_STEP) {
                    g.drawLine(x, 0, x, getHeight());
                }
                for (int y = GRID_STEP; y < getHeight(); y += GRID_STEP) {
                    g.drawLine(0, y, getWidth(), y);
                }
                g.setColor(foreground);
                g.drawRect(6, 6, Math.max(0, getWidth() - 13),
                        Math.max(0, getHeight() - 13));
            }
        } finally {
            g.dispose();
        }
    }
}
