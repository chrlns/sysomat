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
import java.awt.Font;

/**
 * Central colours and typography for the retro themes (issue #48).
 * Swing components receive these values through {@link Themes}; view
 * classes must not introduce their own theme colours.
 */
final class RetroPalette {

    static final RetroPalette WORKBENCH = new RetroPalette(
            new Color(0xB8B0A1), new Color(0xD8D2C4),
            new Color(0xCEC7B6), new Color(0x2B2B26),
            new Color(0x6A675E), new Color(0x111111),
            new Color(0xE86A17), new Color(0x8F897C),
            new Color(0x26261C), new Color(0x7DFF9B),
            new Color(0x6A675E));
    static final RetroPalette PHOSPHOR = new RetroPalette(
            new Color(0x061106), new Color(0x0A1A0C),
            new Color(0x0D2410), new Color(0x4DFF7A),
            new Color(0x2E9948), new Color(0xC8FFD6),
            new Color(0x7DFF9B), new Color(0x1D5A2C),
            new Color(0x0D2410), new Color(0x4DFF7A),
            new Color(0x1D5A2C));

    private final Color background;
    private final Color panel;
    private final Color panelRecessed;
    private final Color ink;
    private final Color inkDim;
    private final Color inkBright;
    private final Color accent;
    private final Color line;
    private final Color lcdBackground;
    private final Color lcdForeground;
    private final Color lcdBorder;
    private final Font machineFont = new Font(Font.MONOSPACED,
            Font.PLAIN, 13);

    private RetroPalette(Color background, Color panel,
            Color panelRecessed, Color ink, Color inkDim, Color inkBright,
            Color accent, Color line, Color lcdBackground,
            Color lcdForeground, Color lcdBorder) {
        this.background = background;
        this.panel = panel;
        this.panelRecessed = panelRecessed;
        this.ink = ink;
        this.inkDim = inkDim;
        this.inkBright = inkBright;
        this.accent = accent;
        this.line = line;
        this.lcdBackground = lcdBackground;
        this.lcdForeground = lcdForeground;
        this.lcdBorder = lcdBorder;
    }

    /** @return the palette of the theme, with {@code null} selecting Workbench */
    static RetroPalette forTheme(Theme theme) {
        return theme == Theme.PHOSPHOR ? PHOSPHOR : WORKBENCH;
    }

    Color background() {
        return background;
    }

    Color panel() {
        return panel;
    }

    Color panelRecessed() {
        return panelRecessed;
    }

    Color ink() {
        return ink;
    }

    Color inkDim() {
        return inkDim;
    }

    Color inkBright() {
        return inkBright;
    }

    Color accent() {
        return accent;
    }

    Color line() {
        return line;
    }

    /** @return the recessed background of an LCD machine-state display */
    Color lcdBackground() {
        return lcdBackground;
    }

    /** @return the green text colour of an LCD machine-state display */
    Color lcdForeground() {
        return lcdForeground;
    }

    /** @return the border colour of an LCD machine-state display */
    Color lcdBorder() {
        return lcdBorder;
    }

    Font machineFont() {
        return machineFont;
    }
}
