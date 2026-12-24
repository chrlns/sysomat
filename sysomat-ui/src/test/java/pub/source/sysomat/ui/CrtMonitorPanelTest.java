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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;

import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Geometry and painting tests for the start-page CRT monitor. */
class CrtMonitorPanelTest {

    @Test
    @DisplayName("the screen keeps a 4:3 ratio inside a thick bezel")
    void screenHasFourByThreeRatioAndThickBezel() {
        CrtMonitorPanel panel = new CrtMonitorPanel(new JTextArea(), true);
        panel.setSize(800, 600);
        panel.doLayout();

        Rectangle screen = panel.screenBounds();
        Rectangle casing = panel.casingBounds();
        assertEquals(4.0 / 3.0, (double) screen.width / screen.height, 0.01);
        assertEquals(18, screen.x - casing.x);
        assertEquals(18, screen.y - casing.y);
        assertEquals(26, casing.y + casing.height
                - (screen.y + screen.height));
    }

    @Test
    @DisplayName("the stand foot reserves space and can be switched off")
    void standReservesSpaceAndCanBeDisabled() {
        CrtMonitorPanel panel = new CrtMonitorPanel(new JTextArea(), true);
        panel.setSize(800, 400);
        panel.doLayout();
        Rectangle withStand = panel.screenBounds();
        assertTrue(panel.isStandVisible());

        panel.setStandVisible(false);
        panel.doLayout();
        Rectangle withoutStand = panel.screenBounds();
        assertFalse(panel.isStandVisible());
        assertTrue(withoutStand.height > withStand.height,
                "removing the stand gives the 4:3 screen more height");
    }

    @Test
    @DisplayName("the monitor paints scanlines and a visible stand foot")
    void monitorPaintsScanlinesAndStand() {
        CrtMonitorPanel panel = new CrtMonitorPanel(new JTextArea(), true);
        panel.applyTheme(Theme.PHOSPHOR);
        panel.setSize(400, 400);
        panel.doLayout();
        BufferedImage image = new BufferedImage(400, 400,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            panel.paint(graphics);
        } finally {
            graphics.dispose();
        }

        Rectangle screen = panel.screenBounds();
        int centerX = screen.x + screen.width / 2;
        int scanlineY = screen.y + 9;
        assertNotEquals(image.getRGB(centerX, scanlineY),
                image.getRGB(centerX, scanlineY + 1),
                "scanlines must be visible in the painted screen");

        int background = panel.getBackground().getRGB();
        int standPixels = 0;
        for (int y = panel.getHeight() - 34; y < panel.getHeight(); y++) {
            for (int x = 0; x < panel.getWidth(); x++) {
                if (image.getRGB(x, y) != background) {
                    standPixels++;
                }
            }
        }
        assertTrue(standPixels > 20, "the stand foot must be painted");
    }
}
