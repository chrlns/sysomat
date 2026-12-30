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

import java.awt.Font;

import javax.swing.UIManager;

/**
 * Central factory for UI fonts that scale with the system font and HiDPI
 * settings. Replaces hardcoded pixel sizes with relative scaling derived
 * from the default UI font, so text remains readable on HiDPI/4K displays
 * (issue #94).
 */
public final class UiFonts {

    /**
     * Returns a monospaced font at the default UI font size.
     *
     * @return a monospaced font scaled to the default UI font size
     */
    public static Font mono() {
        return mono(1.0f);
    }

    /**
     * Returns a monospaced font scaled relative to the default UI font.
     *
     * @param scale the scale factor relative to the default UI font size
     * @return a monospaced font with the scaled size
     */
    public static Font mono(float scale) {
        Font uiFont = UIManager.getFont("Label.font");
        if (uiFont == null) {
            uiFont = new Font(Font.DIALOG, Font.PLAIN, 12);
        }
        int size = Math.max(8, Math.round(uiFont.getSize() * scale));
        return new Font(Font.MONOSPACED, Font.PLAIN, size);
    }

    /**
     * Returns a sans-serif font at the default UI font size.
     *
     * @return a sans-serif font scaled to the default UI font size
     */
    public static Font sans() {
        return sans(1.0f);
    }

    /**
     * Returns a sans-serif font scaled relative to the default UI font.
     *
     * @param scale the scale factor relative to the default UI font size
     * @return a sans-serif font with the scaled size
     */
    public static Font sans(float scale) {
        Font uiFont = UIManager.getFont("Label.font");
        if (uiFont == null) {
            uiFont = new Font(Font.DIALOG, Font.PLAIN, 12);
        }
        int size = Math.max(8, Math.round(uiFont.getSize() * scale));
        return new Font(Font.SANS_SERIF, Font.PLAIN, size);
    }

    /**
     * Derives a font from the given base font with a relative scale factor.
     * Replaces {@code deriveFont(<literal>)} calls with fixed pixel sizes.
     *
     * @param base the base font to derive from
     * @param scale the scale factor relative to the base font size
     * @return a new font with the scaled size
     */
    public static Font derive(Font base, float scale) {
        int size = Math.max(8, Math.round(base.getSize() * scale));
        return base.deriveFont((float) size);
    }

    private UiFonts() {
    }
}
