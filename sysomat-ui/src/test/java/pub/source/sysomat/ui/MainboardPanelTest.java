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

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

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
}
