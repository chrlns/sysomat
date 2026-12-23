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
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;

import javax.swing.border.AbstractBorder;

/**
 * Static analog-CRT optics for a machine-state display (issue #48).
 * The border paints scanlines and a restrained phosphor glow over the
 * component after its text has been painted. It does not animate and does
 * not intercept mouse or keyboard events.
 */
final class CrtBorder extends AbstractBorder {

    private static final long serialVersionUID = 1L;
    private static final int SCANLINE_ALPHA = 48;
    private static final int GLOW_ALPHA = 32;
    private static final int GLASS_ALPHA = 12;

    private final Color phosphor;
    private final Color bezel;

    /**
     * @param phosphor the palette's phosphor text colour
     * @param bezel the palette's display-frame colour
     */
    CrtBorder(Color phosphor, Color bezel) {
        if (phosphor == null || bezel == null) {
            throw new IllegalArgumentException("CRT colours must not be null");
        }
        this.phosphor = phosphor;
        this.bezel = bezel;
    }

    @Override
    public Insets getBorderInsets(Component component) {
        return new Insets(8, 10, 8, 10);
    }

    @Override
    public Insets getBorderInsets(Component component, Insets insets) {
        insets.top = 8;
        insets.left = 10;
        insets.bottom = 8;
        insets.right = 10;
        return insets;
    }

    @Override
    public boolean isBorderOpaque() {
        return false;
    }

    @Override
    public void paintBorder(Component component, Graphics graphics,
            int x, int y, int width, int height) {
        if (width < 12 || height < 12) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g.setClip(x, y, width, height);

            // Fine dark scanlines make the display read as an analog CRT
            // rather than as a flat panel. They remain static while paused.
            g.setColor(new Color(0, 0, 0, SCANLINE_ALPHA));
            for (int lineY = y + 3; lineY < y + height - 3; lineY += 3) {
                g.fillRect(x + 3, lineY, width - 6, 1);
            }

            // A faint glass reflection and phosphor halo suggest the
            // curved face of an analog monitor without hiding the values.
            g.setColor(new Color(phosphor.getRed(), phosphor.getGreen(),
                    phosphor.getBlue(), GLASS_ALPHA));
            g.fillRect(x + 5, y + 3, width - 10, 1);
            g.setColor(new Color(phosphor.getRed(), phosphor.getGreen(),
                    phosphor.getBlue(), GLOW_ALPHA));
            g.setStroke(new BasicStroke(1.2f));
            g.drawRoundRect(x + 4, y + 4, width - 9, height - 9, 10, 10);

            g.setColor(bezel);
            g.setStroke(new BasicStroke(2.0f));
            g.drawRoundRect(x + 1, y + 1, width - 3, height - 3, 14, 14);
        } finally {
            g.dispose();
        }
    }
}
