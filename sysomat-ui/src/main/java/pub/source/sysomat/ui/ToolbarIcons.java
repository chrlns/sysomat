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
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.swing.Icon;
import javax.swing.ImageIcon;

/**
 * Programmatic toolbar icons for the execution controls (issue #97).
 * Icons are generated at runtime to avoid binary resources and scale
 * with the UI. They use simple, recognizable debugger symbology.
 */
public final class ToolbarIcons {

    private static final int SIZE = 16;
    private static final Color ICON_COLOR = new Color(60, 60, 60);

    private ToolbarIcons() {
    }

    /**
     * Step icon: a right-pointing triangle with a vertical bar.
     *
     * @return the step icon
     */
    public static Icon step() {
        return create(g -> {
            g.fillPolygon(new int[]{4, 4, 12}, new int[]{4, 12, 8}, 3);
            g.fillRect(13, 4, 2, 8);
        });
    }

    /**
     * Micro-step icon: a smaller triangle.
     *
     * @return the micro-step icon
     */
    public static Icon microStep() {
        return create(g -> {
            g.fillPolygon(new int[]{6, 6, 11}, new int[]{5, 11, 8}, 3);
        });
    }

    /**
     * Run icon: a right-pointing triangle.
     *
     * @return the run icon
     */
    public static Icon run() {
        return create(g -> {
            g.fillPolygon(new int[]{4, 4, 13}, new int[]{3, 13, 8}, 3);
        });
    }

    /**
     * Pause icon: two vertical bars.
     *
     * @return the pause icon
     */
    public static Icon pause() {
        return create(g -> {
            g.fillRect(5, 4, 3, 8);
            g.fillRect(9, 4, 3, 8);
        });
    }

    /**
     * Reset icon: a circular arrow.
     *
     * @return the reset icon
     */
    public static Icon reset() {
        return create(g -> {
            g.drawArc(3, 3, 10, 10, 45, 270);
            g.fillPolygon(new int[]{11, 14, 12}, new int[]{3, 6, 7}, 3);
        });
    }

    private static Icon create(IconPainter painter) {
        BufferedImage image = new BufferedImage(SIZE, SIZE,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(ICON_COLOR);
        painter.paint(g);
        g.dispose();
        return new ImageIcon(image);
    }

    @FunctionalInterface
    private interface IconPainter {
        void paint(Graphics2D g);
    }
}
