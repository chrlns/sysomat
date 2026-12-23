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

import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Installs the retro colour themes (issue #48) on top of FlatLaf, the
 * look-and-feel library AGENTS.md section 2.6 allows for the UI module.
 * This is the only place that touches the look-and-feel, so the view
 * model stays headless.
 *
 * <p>The application never crashes when a theme cannot be installed; it
 * then restores the previous look-and-feel.</p>
 */
final class Themes {

    private Themes() {
    }

    /**
     * Installs the look-and-feel and palette of one theme. Call this before
     * the first window is shown; for a runtime switch call
     * {@link #apply(Theme)} and afterwards
     * {@link SwingUtilities#updateComponentTreeUI} on the visible window.
     *
     * @param theme the theme to install, {@code null} selects
     *        {@link Theme#WORKBENCH}
     */
    static void apply(Theme theme) {
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            UIManager.setLookAndFeel(theme == Theme.PHOSPHOR
                    ? new com.formdev.flatlaf.FlatDarkLaf()
                    : new com.formdev.flatlaf.FlatLightLaf());
            applyPalette(RetroPalette.forTheme(theme));
        } catch (Exception | LinkageError e) {
            restore(previous);
            System.err.println("theme not applied, keeping the current "
                    + "look and feel: " + e);
        }
    }

    private static void restore(LookAndFeel previous) {
        if (previous == null) {
            return;
        }
        try {
            UIManager.setLookAndFeel(previous);
        } catch (Exception | LinkageError e) {
            System.err.println("previous look and feel could not be restored: "
                    + e);
        }
    }

    private static void applyPalette(RetroPalette palette) {
        UIManager.put("background", palette.background());
        UIManager.put("foreground", palette.ink());
        UIManager.put("control", palette.panel());
        UIManager.put("controlHighlight", palette.inkBright());
        UIManager.put("controlShadow", palette.line());
        UIManager.put("controlDisabled", palette.panelRecessed());
        UIManager.put("info", palette.panelRecessed());
        UIManager.put("infoForeground", palette.ink());
        UIManager.put("text", palette.panelRecessed());
        UIManager.put("textForeground", palette.ink());
        UIManager.put("textInactive", palette.panel());
        UIManager.put("textInactiveForeground", palette.inkDim());
        UIManager.put("textHighlight", palette.accent());
        UIManager.put("textHighlightForeground", palette.inkBright());

        UIManager.put("TextComponent.background", palette.panelRecessed());
        UIManager.put("TextComponent.foreground", palette.ink());
        UIManager.put("TextComponent.caretColor", palette.inkBright());
        UIManager.put("TextComponent.selectionBackground", palette.accent());
        UIManager.put("TextComponent.selectionForeground", palette.inkBright());
        UIManager.put("TextComponent.font", palette.machineFont());
        UIManager.put("Label.foreground", palette.ink());
        UIManager.put("Label.disabledForeground", palette.inkDim());
        UIManager.put("Panel.background", palette.panel());
        UIManager.put("Panel.foreground", palette.ink());

        UIManager.put("Button.background", palette.panel());
        UIManager.put("Button.foreground", palette.ink());
        UIManager.put("Button.defaultBackground", palette.accent());
        UIManager.put("Button.defaultForeground", palette.inkBright());
        UIManager.put("Button.pressedBackground", palette.panelRecessed());
        UIManager.put("Button.pressedForeground", palette.inkBright());
        UIManager.put("Button.borderColor", palette.line());
        UIManager.put("Button.focusedBorderColor", palette.accent());

        UIManager.put("TabbedPane.background", palette.panel());
        UIManager.put("TabbedPane.foreground", palette.ink());
        UIManager.put("TabbedPane.selectedBackground", palette.panelRecessed());
        UIManager.put("TabbedPane.selectedForeground", palette.inkBright());
        UIManager.put("TabbedPane.shadow", palette.line());
        UIManager.put("TabbedPane.highlight", palette.inkBright());

        UIManager.put("Table.background", palette.panelRecessed());
        UIManager.put("Table.foreground", palette.ink());
        UIManager.put("Table.selectionBackground", palette.accent());
        UIManager.put("Table.selectionForeground", palette.inkBright());
        UIManager.put("Table.gridColor", palette.line());
        UIManager.put("Table.font", palette.machineFont());
        UIManager.put("Tree.background", palette.panelRecessed());
        UIManager.put("Tree.foreground", palette.ink());
        UIManager.put("Tree.selectionBackground", palette.accent());
        UIManager.put("Tree.selectionForeground", palette.inkBright());
        UIManager.put("Tree.textBackground", palette.panelRecessed());
        UIManager.put("Tree.textForeground", palette.ink());
        UIManager.put("Tree.font", palette.machineFont());

        UIManager.put("ScrollBar.background", palette.panel());
        UIManager.put("ScrollBar.foreground", palette.ink());
        UIManager.put("ScrollBar.thumb", palette.line());
        UIManager.put("ScrollBar.thumbHighlight", palette.inkDim());
        UIManager.put("ScrollBar.thumbShadow", palette.line());
        UIManager.put("ScrollBar.track", palette.panelRecessed());
        UIManager.put("ScrollBar.trackHighlight", palette.panel());

        UIManager.put("TitledBorder.titleColor", palette.ink());
        UIManager.put("TitledBorder.border", palette.line());
        UIManager.put("Separator.foreground", palette.line());
        UIManager.put("Separator.background", palette.panel());
        UIManager.put("ToolTip.background", palette.panelRecessed());
        UIManager.put("ToolTip.foreground", palette.ink());
        UIManager.put("PopupMenu.background", palette.panel());
        UIManager.put("PopupMenu.foreground", palette.ink());
        UIManager.put("Menu.background", palette.panel());
        UIManager.put("Menu.foreground", palette.ink());
        UIManager.put("Menu.selectionBackground", palette.accent());
        UIManager.put("Menu.selectionForeground", palette.inkBright());
        UIManager.put("MenuItem.background", palette.panel());
        UIManager.put("MenuItem.foreground", palette.ink());
        UIManager.put("MenuItem.selectionBackground", palette.accent());
        UIManager.put("MenuItem.selectionForeground", palette.inkBright());
        UIManager.put("CheckBox.background", palette.panel());
        UIManager.put("CheckBox.foreground", palette.ink());
        UIManager.put("RadioButton.background", palette.panel());
        UIManager.put("RadioButton.foreground", palette.ink());
    }
}
