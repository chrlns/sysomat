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
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;

/**
 * A recessed LCD display for machine-state values (issue #48, part A.3).
 * The colours and the monospace font come from {@link RetroPalette}; the
 * component never introduces a theme colour of its own.
 *
 * <p>The same styling is available for text areas, lists and tables through
 * {@link #applyTo(JComponent, Theme)}. Swing's default list and table
 * renderers inherit those component colours, so a whole view can use the
 * LCD appearance without replacing its model or renderer.</p>
 */
final class LcdLabel extends JLabel {

    private static final long serialVersionUID = 1L;

    private Theme theme = Theme.WORKBENCH;

    /** Creates an empty LCD label. */
    LcdLabel() {
        this(null);
    }

    /**
     * Creates an LCD label with the given text.
     *
     * @param text the initial text, may be {@code null}
     */
    LcdLabel(String text) {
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
        setBackground(palette.lcdBackground());
        setForeground(palette.lcdForeground());
        setFont(palette.machineFont());
        applyBorder(palette.lcdBorder());
    }

    private void applyBorder(Color border) {
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(border),
                BorderFactory.createEmptyBorder(3, 6, 3, 6)));
    }

    /**
     * Applies the LCD palette to a machine-state component. Text components
     * also receive matching caret and selection colours; lists and tables
     * receive matching selection colours for their default renderers.
     *
     * @param component the component to style, not {@code null}
     * @param theme the theme to use, {@code null} selects Workbench
     */
    static void applyTo(JComponent component, Theme theme) {
        if (component == null) {
            throw new IllegalArgumentException("component must not be null");
        }
        if (component instanceof LcdLabel label) {
            label.applyTheme(theme);
            return;
        }
        RetroPalette palette = RetroPalette.forTheme(
                theme == null ? Theme.WORKBENCH : theme);
        component.setOpaque(true);
        component.setBackground(palette.lcdBackground());
        component.setForeground(palette.lcdForeground());
        component.setFont(palette.machineFont());
        component.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(palette.lcdBorder()),
                BorderFactory.createEmptyBorder(3, 6, 3, 6)));
        if (component instanceof JTextComponent text) {
            text.setCaretColor(palette.lcdForeground());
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
        // Read the newly installed defaults as well as the explicitly
        // selected theme. This keeps standalone labels correct after a LAF
        // switch; MachineViews additionally reapplies its model theme.
        Color background = UIManager.getColor("Lcd.background");
        Color foreground = UIManager.getColor("Lcd.foreground");
        Color border = UIManager.getColor("Lcd.border");
        if (background != null && foreground != null && border != null) {
            setBackground(background);
            setForeground(foreground);
            Font font = UIManager.getFont("Lcd.font");
            setFont(font == null
                    ? RetroPalette.forTheme(theme).machineFont() : font);
            applyBorder(border);
        } else {
            applyTheme(theme);
        }
    }
}
