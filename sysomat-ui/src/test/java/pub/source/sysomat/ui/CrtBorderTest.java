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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import javax.swing.JPanel;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Pixel-level tests for the static analog-CRT border. */
class CrtBorderTest {

    @Test
    @DisplayName("the CRT border paints visible scanlines over the display")
    void paintsScanlinesOverDisplay() {
        BufferedImage image = new BufferedImage(120, 60,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(0x20, 0x40, 0x20));
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            new CrtBorder(Color.GREEN, Color.GRAY).paintBorder(new JPanel(),
                    graphics, 0, 0, image.getWidth(), image.getHeight());
        } finally {
            graphics.dispose();
        }

        // Scanlines are drawn every three pixels. Compare a line with the
        // adjacent unmarked row in the centre of the display.
        assertNotEquals(image.getRGB(60, 9), image.getRGB(60, 10),
                "the scanline must change the painted display pixels");
    }

    @Test
    @DisplayName("Swing paints the CRT optics over a real text component")
    void swingPaintsCrtOpticsOverTextComponent() {
        JTextArea area = new JTextArea();
        CrtLabel.applyTo(area, Theme.PHOSPHOR);
        area.setSize(240, 100);
        BufferedImage image = new BufferedImage(240, 100,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            area.paint(graphics);
        } finally {
            graphics.dispose();
        }

        assertNotEquals(image.getRGB(120, 21), image.getRGB(120, 22),
                "the component paint must include the scanline overlay");
    }

    @Test
    @DisplayName("the CRT label installs the optical border and display insets")
    void labelInstallsCrtBorder() {
        CrtLabel label = new CrtLabel("0x00400000");

        assertTrue(label.getBorder() instanceof CrtBorder);
        assertEquals(8, label.getBorder().getBorderInsets(label).top);
        assertEquals(10, label.getBorder().getBorderInsets(label).left);
    }
}
