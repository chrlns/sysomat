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
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Locale;

import javax.swing.JComponent;

import pub.source.sysomat.machine.cpu.CpuState;

/**
 * Base class for the small hardware illustrations of the system overview.
 * All machine values come from an immutable snapshot; painting never reads
 * the live machine. Colours and fonts are derived from the current Swing
 * component so both colour themes remain usable. Repaints are driven by
 * changes to each panel's own displayed values, not by every machine refresh.
 */
abstract class HardwarePanel extends JComponent {

    private static final long serialVersionUID = 1L;

    private Messages messages;
    private SystemOverviewModel.Snapshot snapshot;

    /** Creates a hardware illustration with a useful initial size. */
    HardwarePanel() {
        setOpaque(true);
        setPreferredSize(new Dimension(340, 290));
        setMinimumSize(new Dimension(240, 240));
        setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
    }

    /**
     * Sets the messages used for subsequently painted labels.
     *
     * @param messages the current message bundle, not {@code null}
     */
    final void setMessages(Messages messages) {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        if (this.messages != null
                && this.messages.getLocale().equals(messages.getLocale())) {
            return;
        }
        this.messages = messages;
        repaint();
    }

    /**
     * Sets the immutable values used for subsequently painted labels.
     *
     * @param snapshot the snapshot to paint, not {@code null}
     */
    final void setSnapshot(SystemOverviewModel.Snapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        SystemOverviewModel.Snapshot previous = this.snapshot;
        this.snapshot = snapshot;
        if (previous == null || displayChanged(previous, snapshot)) {
            repaint();
        }
    }

    /**
     * Returns whether a new snapshot changes values visible in this panel.
     * Implementations compare only their own display values so unrelated
     * machine activity does not cause unnecessary repaints.
     *
     * @param previous the previously published snapshot, not {@code null}
     * @param next the new snapshot, not {@code null}
     * @return {@code true} when the panel needs a repaint
     */
    protected abstract boolean displayChanged(
            SystemOverviewModel.Snapshot previous,
            SystemOverviewModel.Snapshot next);

    /** @return the current messages, or {@code null} before the first set */
    final Messages messages() {
        return messages;
    }

    /** @return the current snapshot, or {@code null} before the first set */
    final SystemOverviewModel.Snapshot snapshot() {
        return snapshot;
    }

    @Override
    protected final void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (messages == null || snapshot == null) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            paintHardware(g);
        } finally {
            g.dispose();
        }
    }

    /**
     * Paints one hardware illustration using the captured snapshot.
     *
     * @param g prepared graphics context
     */
    protected abstract void paintHardware(Graphics2D g);

    /** @return a font derived from the current theme's component font */
    final Font font(int style, float size) {
        Font current = getFont();
        if (current == null) {
            current = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        }
        return current.deriveFont(style, size);
    }

    /** @return the normal text colour of the current theme */
    final Color foreground() {
        Color color = getForeground();
        return color == null ? palette().ink() : color;
    }

    /** @return a subdued text colour suitable for secondary values */
    final Color muted() {
        return palette().hardwareMuted();
    }

    /** @return the fill colour of a CPU or memory chip */
    final Color chipFill() {
        return palette().chipFill();
    }

    /** @return the fill colour of a memory board */
    final Color boardFill() {
        return palette().boardFill();
    }

    /** @return the accent colour used for outlines and highlights */
    final Color accent() {
        return palette().accent();
    }

    /** @return the central palette matching the current component background */
    final RetroPalette palette() {
        return dark() ? RetroPalette.PHOSPHOR : RetroPalette.WORKBENCH;
    }

    /** @return whether the current background is dark */
    final boolean dark() {
        Color color = getBackground();
        if (color == null) {
            return false;
        }
        return (color.getRed() * 299 + color.getGreen() * 587
                + color.getBlue() * 114) / 1000 < 128;
    }

    /** @return a colour with the given alpha, based on the foreground */
    final Color translucent(int alpha) {
        Color color = foreground();
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha);
    }

    /** Draws a rounded hardware board with a subtle shadow. */
    final void drawBoard(Graphics2D g, int x, int y, int width, int height) {
        g.setColor(translucent(35));
        g.fillRoundRect(x + 4, y + 5, width, height, 14, 14);
        g.setColor(boardFill());
        g.fillRoundRect(x, y, width, height, 14, 14);
        g.setColor(accent());
        g.setStroke(new java.awt.BasicStroke(1.4f));
        g.drawRoundRect(x, y, width, height, 14, 14);
    }

    /** Draws a rounded chip with a subtle shadow. */
    final void drawChip(Graphics2D g, int x, int y, int width, int height) {
        g.setColor(translucent(30));
        g.fillRoundRect(x + 2, y + 3, width, height, 7, 7);
        g.setColor(chipFill());
        g.fillRoundRect(x, y, width, height, 7, 7);
        g.setColor(accent());
        g.setStroke(new java.awt.BasicStroke(1.0f));
        g.drawRoundRect(x, y, width, height, 7, 7);
    }

    /** Draws a small theme-aware state LED. */
    final void drawLed(Graphics2D g, int centerX, int centerY, boolean lit) {
        g.setColor(lit ? accent() : muted());
        g.fillOval(centerX - 4, centerY - 4, 8, 8);
        g.setColor(foreground());
        g.drawOval(centerX - 4, centerY - 4, 8, 8);
    }

    /** Draws left-aligned text. */
    final void drawText(Graphics2D g, String text, int x, int baseline,
            Font font, Color color) {
        g.setFont(font);
        g.setColor(color);
        g.drawString(text, x, baseline);
    }

    /** Draws right-aligned text. */
    final void drawRightAligned(Graphics2D g, String text, int right,
            int baseline, Font font, Color color) {
        g.setFont(font);
        g.setColor(color);
        int width = g.getFontMetrics().stringWidth(text);
        g.drawString(text, right - width, baseline);
    }

    /** Formats a 32-bit value as an eight-digit hexadecimal word. */
    final String hex(int value) {
        return String.format(Locale.ROOT, "0x%08X", value);
    }

    /** Formats a CPU state through the current message bundle. */
    final String cpuState(CpuState state) {
        return messages.get("overview.state."
                + state.name().toLowerCase(Locale.ROOT));
    }

}
