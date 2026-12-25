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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.Color;
import java.awt.Font;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;

/** Tests for the central retro palette and FlatLaf theme installation. */
class ThemesTest {

    @Test
    @DisplayName("the palette contains the specified Workbench colours")
    void workbenchPalette() {
        RetroPalette palette = RetroPalette.forTheme(Theme.WORKBENCH);
        assertSame(RetroPalette.WORKBENCH, palette);
        assertEquals(new Color(0xB8B0A1), palette.background());
        assertEquals(new Color(0xD8D2C4), palette.panel());
        assertEquals(new Color(0xE6E1D7), palette.surface());
        assertEquals(new Color(0xCEC7B6), palette.panelRecessed());
        assertEquals(new Color(0x2B2B26), palette.ink());
        assertEquals(new Color(0x6A675E), palette.inkDim());
        assertEquals(new Color(0x111111), palette.inkBright());
        assertEquals(new Color(0xE86A17), palette.accent());
        assertEquals(new Color(0x8F897C), palette.line());
        assertEquals(Font.MONOSPACED, palette.machineFont().getName());
    }

    @Test
    @DisplayName("the palette contains the specified Phosphor colours")
    void phosphorPalette() {
        RetroPalette palette = RetroPalette.forTheme(Theme.PHOSPHOR);
        assertSame(RetroPalette.PHOSPHOR, palette);
        assertEquals(new Color(0x061106), palette.background());
        assertEquals(new Color(0x0A1A0C), palette.panel());
        assertEquals(new Color(0x0D2410), palette.surface());
        assertEquals(new Color(0x0D2410), palette.panelRecessed());
        assertEquals(new Color(0x4DFF7A), palette.ink());
        assertEquals(new Color(0x2E9948), palette.inkDim());
        assertEquals(new Color(0xC8FFD6), palette.inkBright());
        assertEquals(new Color(0x7DFF9B), palette.accent());
        assertEquals(new Color(0x1D5A2C), palette.line());
        assertSame(RetroPalette.WORKBENCH, RetroPalette.forTheme(null));
    }

    @Test
    @DisplayName("Workbench installs FlatLight with palette defaults")
    void workbenchInstallsPalette() {
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            Themes.apply(Theme.WORKBENCH);
            assertInstanceOf(FlatLightLaf.class,
                    UIManager.getLookAndFeel());
            assertEquals(RetroPalette.WORKBENCH.panel(),
                    UIManager.getColor("Panel.background"));
            assertEquals(RetroPalette.WORKBENCH.panelRecessed(),
                    UIManager.getColor("TextComponent.background"));
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    UIManager.getColor("MenuBar.background"));
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    UIManager.getColor("List.background"));
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    UIManager.getColor("TextField.background"));
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    UIManager.getColor("ScrollPane.background"));
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    UIManager.getColor("Viewport.background"));
            assertEquals(RetroPalette.WORKBENCH.ink(),
                    UIManager.getColor("List.foreground"));
            assertEquals(RetroPalette.WORKBENCH.accent(),
                    UIManager.getColor("Button.defaultBackground"));
            assertEquals(Font.MONOSPACED,
                    UIManager.getFont("TextComponent.font").getName());
        } finally {
            restore(previous);
        }
    }

    @Test
    @DisplayName("Phosphor installs FlatDark with palette defaults")
    void phosphorInstallsPalette() {
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            Themes.apply(Theme.PHOSPHOR);
            assertInstanceOf(FlatDarkLaf.class, UIManager.getLookAndFeel());
            assertEquals(RetroPalette.PHOSPHOR.panel(),
                    UIManager.getColor("Panel.background"));
            assertEquals(RetroPalette.PHOSPHOR.ink(),
                    UIManager.getColor("Label.foreground"));
            assertEquals(RetroPalette.PHOSPHOR.surface(),
                    UIManager.getColor("MenuBar.background"));
            assertEquals(RetroPalette.PHOSPHOR.surface(),
                    UIManager.getColor("List.background"));
            assertEquals(RetroPalette.PHOSPHOR.accent(),
                    UIManager.getColor("Table.selectionBackground"));
        } finally {
            restore(previous);
        }
    }

    @Test
    @DisplayName("switching an existing component tree to Phosphor updates colours")
    void switchingExistingTreeToPhosphor() {
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            Themes.apply(Theme.WORKBENCH);
            JPanel root = new JPanel();
            JLabel label = new JLabel("Registers");
            JButton button = new JButton("Run");
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Memory", new JPanel());
            root.add(label);
            root.add(button);
            root.add(tabs);

            Themes.apply(Theme.PHOSPHOR);
            SwingUtilities.updateComponentTreeUI(root);

            assertEquals(RetroPalette.PHOSPHOR.panel(), root.getBackground());
            assertEquals(RetroPalette.PHOSPHOR.ink(), label.getForeground());
            assertEquals(RetroPalette.PHOSPHOR.panel(), button.getBackground());
            assertEquals(RetroPalette.PHOSPHOR.panel(), tabs.getBackground());
            assertEquals(RetroPalette.PHOSPHOR.ink(), tabs.getForeground());

            Themes.apply(Theme.WORKBENCH);
            SwingUtilities.updateComponentTreeUI(root);
            assertEquals(RetroPalette.WORKBENCH.panel(), root.getBackground());
            assertEquals(RetroPalette.WORKBENCH.ink(), label.getForeground());
            assertEquals(RetroPalette.WORKBENCH.panel(), button.getBackground());
            assertEquals(RetroPalette.WORKBENCH.panel(), tabs.getBackground());
            assertEquals(RetroPalette.WORKBENCH.ink(), tabs.getForeground());
        } finally {
            restore(previous);
        }
    }

    @Test
    @DisplayName("menu, list and input surfaces follow runtime theme switches")
    void switchingSurfaceColours() {
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            Themes.apply(Theme.WORKBENCH);
            JPanel root = new JPanel();
            JMenuBar menuBar = new JMenuBar();
            JList<String> list = new JList<>(new String[] {"event"});
            JScrollPane scroll = new JScrollPane(list);
            JTextField input = new JTextField();
            root.add(menuBar);
            root.add(scroll);
            root.add(input);

            Themes.apply(Theme.PHOSPHOR);
            SwingUtilities.updateComponentTreeUI(root);
            assertEquals(RetroPalette.PHOSPHOR.surface(),
                    menuBar.getBackground());
            assertEquals(RetroPalette.PHOSPHOR.surface(), list.getBackground());
            assertEquals(RetroPalette.PHOSPHOR.surface(),
                    scroll.getViewport().getBackground());
            assertEquals(RetroPalette.PHOSPHOR.surface(), input.getBackground());
            assertEquals(RetroPalette.PHOSPHOR.ink(), list.getForeground());

            Themes.apply(Theme.WORKBENCH);
            SwingUtilities.updateComponentTreeUI(root);
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    menuBar.getBackground());
            assertEquals(RetroPalette.WORKBENCH.surface(), list.getBackground());
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    scroll.getViewport().getBackground());
            assertEquals(RetroPalette.WORKBENCH.surface(), input.getBackground());
            assertEquals(RetroPalette.WORKBENCH.ink(), list.getForeground());
        } finally {
            restore(previous);
        }
    }

    private static void restore(LookAndFeel previous) {
        if (previous == null) {
            return;
        }
        try {
            UIManager.setLookAndFeel(previous);
        } catch (Exception e) {
            throw new AssertionError("could not restore look and feel", e);
        }
    }
}
