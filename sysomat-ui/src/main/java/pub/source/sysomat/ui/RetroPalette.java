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
            new Color(0xE6E1D7), new Color(0xCEC7B6), new Color(0x2B2B26),
            new Color(0x6A675E), new Color(0x111111),
            new Color(0xE86A17), new Color(0x8F897C),
            new Color(0x101810), new Color(0x7DFF9B),
            new Color(0x6A675E), new Color(0xA8D5BA),
            new Color(0x2E7D32), new Color(0xD6B25E),
            new Color(0x2B2B26), new Color(0x4B5862),
            new Color(0xDEE7EE), new Color(0xCDE2D6),
            new Color(0xC0392B), new Color(0x1F4EC4),
            new Color(0x1E7B34));
    static final RetroPalette PHOSPHOR = new RetroPalette(
            new Color(0x061106), new Color(0x0A1A0C),
            new Color(0x0D2410), new Color(0x0D2410), new Color(0x4DFF7A),
            new Color(0x2E9948), new Color(0xC8FFD6),
            new Color(0x7DFF9B), new Color(0x1D5A2C),
            new Color(0x020803), new Color(0x4DFF7A),
            new Color(0x1D5A2C), new Color(0x0D2410),
            new Color(0x4DFF7A), new Color(0x7DFF9B),
            new Color(0xC8FFD6), new Color(0xA5B4BE),
            new Color(0x283744), new Color(0x143230),
            new Color(0xFF8A80), new Color(0x8AB4FF),
            new Color(0x7DFF9B));

    private final Color background;
    private final Color panel;
    private final Color surface;
    private final Color panelRecessed;
    private final Color ink;
    private final Color inkDim;
    private final Color inkBright;
    private final Color accent;
    private final Color line;
    private final Color crtBackground;
    private final Color crtForeground;
    private final Color crtBorder;
    private final Color pcbBackground;
    private final Color pcbTrace;
    private final Color pcbPad;
    private final Color pcbSilk;
    private final Color hardwareMuted;
    private final Color chipFill;
    private final Color boardFill;
    private final Color chartGlobal;
    private final Color chartProcess;
    private final Color chartWorkingSet;
    private final Font machineFont = new Font(Font.MONOSPACED,
            Font.PLAIN, 13);

    private RetroPalette(Color background, Color panel, Color surface,
            Color panelRecessed, Color ink, Color inkDim, Color inkBright,
            Color accent, Color line, Color crtBackground,
            Color crtForeground, Color crtBorder, Color pcbBackground,
            Color pcbTrace, Color pcbPad, Color pcbSilk,
            Color hardwareMuted, Color chipFill, Color boardFill,
            Color chartGlobal, Color chartProcess, Color chartWorkingSet) {
        this.background = background;
        this.panel = panel;
        this.surface = surface;
        this.panelRecessed = panelRecessed;
        this.ink = ink;
        this.inkDim = inkDim;
        this.inkBright = inkBright;
        this.accent = accent;
        this.line = line;
        this.crtBackground = crtBackground;
        this.crtForeground = crtForeground;
        this.crtBorder = crtBorder;
        this.pcbBackground = pcbBackground;
        this.pcbTrace = pcbTrace;
        this.pcbPad = pcbPad;
        this.pcbSilk = pcbSilk;
        this.hardwareMuted = hardwareMuted;
        this.chipFill = chipFill;
        this.boardFill = boardFill;
        this.chartGlobal = chartGlobal;
        this.chartProcess = chartProcess;
        this.chartWorkingSet = chartWorkingSet;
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

    /** @return the surface used by menus, lists and input controls */
    Color surface() {
        return surface;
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

    /** @return the near-black background of an analog CRT display */
    Color crtBackground() {
        return crtBackground;
    }

    /** @return the phosphor text colour of an analog CRT display */
    Color crtForeground() {
        return crtForeground;
    }

    /** @return the display-bezel colour of an analog CRT display */
    Color crtBorder() {
        return crtBorder;
    }

    /** @return the green solder-mask background of the mainboard */
    Color pcbBackground() {
        return pcbBackground;
    }

    /** @return the copper-trace colour of the mainboard */
    Color pcbTrace() {
        return pcbTrace;
    }

    /** @return the pad and mounting-hole colour of the mainboard */
    Color pcbPad() {
        return pcbPad;
    }

    /** @return the silkscreen/outline colour of the mainboard */
    Color pcbSilk() {
        return pcbSilk;
    }

    /** @return secondary text colour for hardware illustrations */
    Color hardwareMuted() {
        return hardwareMuted;
    }

    /** @return fill colour of a hardware chip */
    Color chipFill() {
        return chipFill;
    }

    /** @return fill colour of a hardware board */
    Color boardFill() {
        return boardFill;
    }

    /** @return high-contrast colour of the global chart series */
    Color chartGlobal() {
        return chartGlobal;
    }

    /** @return high-contrast colour of the selected-process chart series */
    Color chartProcess() {
        return chartProcess;
    }

    /** @return high-contrast colour of the working-set chart series */
    Color chartWorkingSet() {
        return chartWorkingSet;
    }

    Font machineFont() {
        return machineFont;
    }
}
