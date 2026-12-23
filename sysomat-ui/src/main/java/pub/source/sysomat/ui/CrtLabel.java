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

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;

/**
 * An analog-CRT display for machine-state values (issue #48, part A.4).
 * The colours and monospace font come from {@link RetroPalette}; the
 * {@link CrtBorder} adds static scanlines, a phosphor glow, and a display
 * bezel. The treatment is entirely CRT-based and has no continuous animation.
 *
 * <p>The same treatment is available for text areas, lists and tables
 * through {@link #applyTo(JComponent, Theme)}. Swing's default list and
 * table renderers inherit those component colours, so the existing models
 * and renderers remain unchanged. Scroll panes get a thin bezel while their
 * content receives the optical treatment.</p>
 */
final class CrtLabel extends JLabel {

    private static final long serialVersionUID = 1L;

    private Theme theme = Theme.WORKBENCH;

    /** Creates an empty CRT label. */
    CrtLabel() {
        this(null);
    }

    /**
     * Creates a CRT label with the given text.
     *
     * @param text the initial text, may be {@code null}
     */
    CrtLabel(String text) {
        super(text);
        setOpaque(true);
        applyTheme(Theme.WORKBENCH);
    }

    /**
     * Applies one of the central retro palettes to this label.
     *
     * @param theme the theme to use, {@code null} selects Workbench
     */
    void applyTheme(Theme theme) {
        this.theme = theme == null ? Theme.WORKBENCH : theme;
        RetroPalette palette = RetroPalette.forTheme(this.theme);
        setBackground(palette.crtBackground());
        setForeground(palette.crtForeground());
        setFont(palette.machineFont());
        setBorder(new CrtBorder(palette.crtForeground(), palette.crtBorder()));
    }

    /**
     * Applies the CRT palette and optics to a machine-state component.
     * Text components also receive matching caret and selection colours;
     * lists and tables receive matching selection colours for their default
     * renderers.
     *
     * @param component the component to style, not {@code null}
     * @param theme the theme to use, {@code null} selects Workbench
     */
    static void applyTo(JComponent component, Theme theme) {
        if (component == null) {
            throw new IllegalArgumentException("component must not be null");
        }
        if (component instanceof CrtLabel label) {
            label.applyTheme(theme);
            return;
        }
        RetroPalette palette = RetroPalette.forTheme(
                theme == null ? Theme.WORKBENCH : theme);
        component.setOpaque(true);
        component.setBackground(palette.crtBackground());
        component.setForeground(palette.crtForeground());
        component.setFont(palette.machineFont());
        if (component instanceof JScrollPane) {
            // The content component paints the scanlines. Keep the scroll
            // pane frame thin so the viewport does not lose unnecessary space.
            component.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(palette.crtBorder(), 2),
                    BorderFactory.createEmptyBorder(2, 2, 2, 2)));
        } else {
            component.setBorder(new CrtBorder(palette.crtForeground(),
                    palette.crtBorder()));
        }
        if (component instanceof JTextComponent text) {
            text.setCaretColor(palette.crtForeground());
            text.setSelectionColor(palette.accent());
            text.setSelectedTextColor(palette.inkBright());
        } else if (component instanceof JList<?> list) {
            list.setSelectionBackground(palette.accent());
            list.setSelectionForeground(palette.inkBright());
        } else if (component instanceof JTable table) {
            table.setSelectionBackground(palette.accent());
            table.setSelectionForeground(palette.inkBright());
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // Read newly installed defaults as well as the explicitly selected
        // theme. MachineViews additionally reapplies its model theme after
        // a runtime theme switch.
        Color background = UIManager.getColor("Crt.background");
        Color foreground = UIManager.getColor("Crt.foreground");
        Color border = UIManager.getColor("Crt.border");
        if (background != null && foreground != null && border != null) {
            setBackground(background);
            setForeground(foreground);
            Font font = UIManager.getFont("Crt.font");
            setFont(font == null
                    ? RetroPalette.forTheme(theme).machineFont() : font);
            setBorder(new CrtBorder(foreground, border));
        } else {
            applyTheme(theme);
        }
    }
}
