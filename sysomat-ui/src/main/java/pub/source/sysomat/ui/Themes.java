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

import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.FontUIResource;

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

    /**
     * Registers colours as UI resources so a later LAF switch can replace them.
     */
    private static void putColor(String key, Color color) {
        UIManager.put(key, new ColorUIResource(color));
    }

    /** Registers fonts as UI resources for the same reason as putColor. */
    private static void putFont(String key, Font font) {
        UIManager.put(key, new FontUIResource(font));
    }

    private static void applyPalette(RetroPalette palette) {
        putColor("background", palette.background());
        putColor("foreground", palette.ink());
        putColor("control", palette.panel());
        putColor("controlHighlight", palette.inkBright());
        putColor("controlShadow", palette.line());
        putColor("controlDisabled", palette.panelRecessed());
        putColor("info", palette.panelRecessed());
        putColor("infoForeground", palette.ink());
        putColor("text", palette.panelRecessed());
        putColor("textForeground", palette.ink());
        putColor("textInactive", palette.panel());
        putColor("textInactiveForeground", palette.inkDim());
        putColor("textHighlight", palette.accent());
        putColor("textHighlightForeground", palette.inkBright());

        putColor("Crt.background", palette.crtBackground());
        putColor("Crt.foreground", palette.crtForeground());
        putColor("Crt.border", palette.crtBorder());
        putFont("Crt.font", palette.machineFont());
        putColor("Pcb.background", palette.pcbBackground());
        putColor("Pcb.trace", palette.pcbTrace());
        putColor("Pcb.pad", palette.pcbPad());
        putColor("Pcb.silk", palette.pcbSilk());

        // FlatLaf resolves several component colours while installing the
        // LAF, before the generic Swing keys above can influence them.
        // Set the concrete keys as well so the standard component surfaces
        // follow the retro palette instead of FlatLaf's default white/gray.
        putColor("RootPane.background", palette.background());
        putColor("SplitPane.background", palette.background());
        putColor("Label.background", palette.panel());
        putColor("Slider.background", palette.panel());
        putColor("ToolBar.background", palette.panel());
        putColor("ToolBar.foreground", palette.ink());
        putColor("OptionPane.background", palette.panel());
        putColor("OptionPane.foreground", palette.ink());
        applySurfacePalette(palette);

        putColor("TextComponent.background", palette.panelRecessed());
        putColor("TextComponent.foreground", palette.ink());
        putColor("TextComponent.caretColor", palette.inkBright());
        putColor("TextComponent.selectionBackground", palette.accent());
        putColor("TextComponent.selectionForeground", palette.inkBright());
        putFont("TextComponent.font", palette.machineFont());
        applyTextPalette(palette);
        putColor("Label.foreground", palette.ink());
        putColor("Label.disabledForeground", palette.inkDim());
        putColor("Panel.background", palette.panel());
        putColor("Panel.foreground", palette.ink());

        putColor("Button.background", palette.panel());
        putColor("Button.foreground", palette.ink());
        putColor("Button.defaultBackground", palette.accent());
        putColor("Button.defaultForeground", palette.inkBright());
        putColor("Button.pressedBackground", palette.panelRecessed());
        putColor("Button.pressedForeground", palette.inkBright());
        putColor("Button.borderColor", palette.line());
        putColor("Button.focusedBorderColor", palette.accent());

        putColor("TabbedPane.background", palette.panel());
        putColor("TabbedPane.foreground", palette.ink());
        putColor("TabbedPane.selectedBackground", palette.panelRecessed());
        putColor("TabbedPane.selectedForeground", palette.inkBright());
        putColor("TabbedPane.shadow", palette.line());
        putColor("TabbedPane.highlight", palette.inkBright());

        putColor("Table.background", palette.panelRecessed());
        putColor("Table.foreground", palette.ink());
        putColor("Table.selectionBackground", palette.accent());
        putColor("Table.selectionForeground", palette.inkBright());
        putColor("Table.gridColor", palette.line());
        putFont("Table.font", palette.machineFont());
        putColor("TableHeader.background", palette.surface());
        putColor("TableHeader.foreground", palette.ink());
        putColor("TableHeader.focusCellBackground", palette.surface());
        putColor("Tree.background", palette.panelRecessed());
        putColor("Tree.foreground", palette.ink());
        putColor("Tree.selectionBackground", palette.accent());
        putColor("Tree.selectionForeground", palette.inkBright());
        putColor("Tree.textBackground", palette.panelRecessed());
        putColor("Tree.textForeground", palette.ink());
        putFont("Tree.font", palette.machineFont());

        putColor("ScrollBar.background", palette.panel());
        putColor("ScrollBar.foreground", palette.ink());
        putColor("ScrollBar.thumb", palette.line());
        putColor("ScrollBar.thumbHighlight", palette.inkDim());
        putColor("ScrollBar.thumbShadow", palette.line());
        putColor("ScrollBar.track", palette.panelRecessed());
        putColor("ScrollBar.trackHighlight", palette.panel());

        putColor("TitledBorder.titleColor", palette.ink());
        putColor("TitledBorder.border", palette.line());
        putColor("Separator.foreground", palette.line());
        putColor("Separator.background", palette.panel());
        putColor("ToolTip.background", palette.panelRecessed());
        putColor("ToolTip.foreground", palette.ink());
        putColor("MenuBar.background", palette.surface());
        putColor("MenuBar.foreground", palette.ink());
        putColor("MenuBar.hoverBackground", palette.panelRecessed());
        putColor("PopupMenu.background", palette.panel());
        putColor("PopupMenu.foreground", palette.ink());
        putColor("Menu.background", palette.panel());
        putColor("Menu.foreground", palette.ink());
        putColor("Menu.selectionBackground", palette.accent());
        putColor("Menu.selectionForeground", palette.inkBright());
        putColor("MenuItem.background", palette.panel());
        putColor("MenuItem.foreground", palette.ink());
        putColor("MenuItem.selectionBackground", palette.accent());
        putColor("MenuItem.selectionForeground", palette.inkBright());
        putColor("CheckBoxMenuItem.background", palette.panel());
        putColor("CheckBoxMenuItem.foreground", palette.ink());
        putColor("CheckBoxMenuItem.selectionBackground", palette.accent());
        putColor("CheckBoxMenuItem.selectionForeground", palette.inkBright());
        putColor("RadioButtonMenuItem.background", palette.panel());
        putColor("RadioButtonMenuItem.foreground", palette.ink());
        putColor("RadioButtonMenuItem.selectionBackground", palette.accent());
        putColor("RadioButtonMenuItem.selectionForeground", palette.inkBright());
        putColor("CheckBox.background", palette.panel());
        putColor("CheckBox.foreground", palette.ink());
        putColor("RadioButton.background", palette.panel());
        putColor("RadioButton.foreground", palette.ink());
    }

    /** Colours for FlatLaf surfaces that do not inherit the Swing defaults. */
    private static void applySurfacePalette(RetroPalette palette) {
        putColor("List.background", palette.surface());
        putColor("List.foreground", palette.ink());
        putColor("List.selectionBackground", palette.accent());
        putColor("List.selectionForeground", palette.inkBright());
        putColor("List.selectionInactiveBackground", palette.panelRecessed());
        putColor("List.selectionInactiveForeground", palette.ink());
        putColor("ScrollPane.background", palette.surface());
        putColor("ScrollPane.foreground", palette.ink());
        putColor("Viewport.background", palette.surface());
        putColor("Viewport.foreground", palette.ink());
        putColor("ComboBox.background", palette.surface());
        putColor("ComboBox.foreground", palette.ink());
        putColor("ComboBox.buttonBackground", palette.surface());
        putColor("ComboBox.buttonEditableBackground", palette.surface());
        putColor("ComboBox.disabledBackground", palette.panelRecessed());
        putColor("ComboBox.disabledForeground", palette.inkDim());
        putColor("ComboBox.selectionBackground", palette.accent());
        putColor("ComboBox.selectionForeground", palette.inkBright());
        putColor("Spinner.background", palette.surface());
        putColor("Spinner.foreground", palette.ink());
        putColor("Spinner.buttonBackground", palette.surface());
        putColor("Spinner.disabledBackground", palette.panelRecessed());
        putColor("Spinner.disabledForeground", palette.inkDim());
    }

    /** Applies the same surface and ink to each FlatLaf text component. */
    private static void applyTextPalette(RetroPalette palette) {
        String[] components = {"TextField", "FormattedTextField",
                "PasswordField", "TextArea", "TextPane", "EditorPane"};
        for (String component : components) {
            putColor(component + ".background", palette.surface());
            putColor(component + ".foreground", palette.ink());
            putColor(component + ".inactiveBackground", palette.surface());
            putColor(component + ".inactiveForeground", palette.inkDim());
            putColor(component + ".disabledBackground",
                    palette.panelRecessed());
            putColor(component + ".disabledForeground", palette.inkDim());
            putColor(component + ".caretForeground", palette.inkBright());
            putColor(component + ".selectionBackground", palette.accent());
            putColor(component + ".selectionForeground", palette.inkBright());
        }
    }
}
