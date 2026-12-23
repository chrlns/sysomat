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

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.text.JTextComponent;

/**
 * A read-only analog CRT monitor with a 4:3 screen, a thick bezel and an
 * optional stand. The content is laid out inside the screen; painting never
 * reads the machine and never starts an animation.
 */
final class CrtMonitorPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final int BEZEL = 18;
    private static final int BOTTOM_BEZEL = 26;
    private static final int STAND_HEIGHT = 34;
    private static final int SCREEN_ARC = 18;
    private static final int SCANLINE_ALPHA = 48;
    private static final int GLOW_ALPHA = 30;

    private final JComponent content;
    private boolean standVisible;
    private Theme theme = Theme.WORKBENCH;
    private RetroPalette palette = RetroPalette.WORKBENCH;

    /**
     * @param content the console component displayed inside the screen
     * @param standVisible whether the painted stand foot is reserved
     */
    CrtMonitorPanel(JComponent content, boolean standVisible) {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        this.content = content;
        this.standVisible = standVisible;
        setLayout(null);
        setOpaque(true);
        add(content);
        applyTheme(Theme.WORKBENCH);
    }

    /** Enables or disables the painted stand and its reserved space. */
    void setStandVisible(boolean visible) {
        if (standVisible != visible) {
            standVisible = visible;
            revalidate();
            repaint();
        }
    }

    /** @return whether the stand foot is painted */
    boolean isStandVisible() {
        return standVisible;
    }

    /** Applies the central palette to the monitor and its text content. */
    void applyTheme(Theme theme) {
        this.theme = theme == null ? Theme.WORKBENCH : theme;
        palette = RetroPalette.forTheme(this.theme);
        setBackground(palette.panel());
        setForeground(palette.ink());
        styleContent();
        revalidate();
        repaint();
    }

    private void styleContent() {
        content.setBackground(screenBackground());
        content.setForeground(screenForeground());
        content.setFont(palette.machineFont());
        if (content instanceof JScrollPane scroll) {
            scroll.getViewport().setBackground(screenBackground());
            Component view = scroll.getViewport().getView();
            if (view instanceof JComponent component) {
                component.setBackground(screenBackground());
                component.setForeground(screenForeground());
                component.setFont(palette.machineFont());
            }
            if (view instanceof JTextComponent text) {
                styleText(text);
            }
        } else if (content instanceof JTextComponent text) {
            styleText(text);
        }
    }

    private void styleText(JTextComponent text) {
        text.setBackground(screenBackground());
        text.setForeground(screenForeground());
        text.setCaretColor(screenForeground());
        text.setSelectionColor(palette.accent());
        text.setSelectedTextColor(palette.inkBright());
        text.setFont(palette.machineFont());
    }

    private Color screenBackground() {
        return theme == Theme.PHOSPHOR ? palette.background()
                : palette.inkBright();
    }

    private Color screenForeground() {
        return theme == Theme.PHOSPHOR ? palette.ink() : palette.accent();
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension preferred = content.getPreferredSize();
        int screenWidth = Math.max(240, preferred.width);
        int screenHeight = screenWidth * 3 / 4;
        if (screenHeight < preferred.height) {
            screenHeight = preferred.height;
            screenWidth = screenHeight * 4 / 3;
        }
        return new Dimension(screenWidth + 2 * BEZEL,
                screenHeight + BEZEL + BOTTOM_BEZEL
                        + (standVisible ? STAND_HEIGHT : 0));
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(240, 240 + (standVisible ? STAND_HEIGHT : 0));
    }

    @Override
    public void doLayout() {
        content.setBounds(screenBounds());
    }

    /** @return the current screen rectangle, primarily for layout tests */
    Rectangle screenBounds() {
        Rectangle casing = casingBounds();
        if (casing.width == 0 || casing.height == 0) {
            return new Rectangle();
        }
        return new Rectangle(casing.x + BEZEL, casing.y + BEZEL,
                casing.width - 2 * BEZEL,
                casing.height - BEZEL - BOTTOM_BEZEL);
    }

    /** @return the current outer monitor rectangle, primarily for tests */
    Rectangle casingBounds() {
        int stand = standVisible ? STAND_HEIGHT : 0;
        int availableHeight = Math.max(0, getHeight() - stand);
        if (getWidth() < 2 * BEZEL + 40
                || availableHeight < BEZEL + BOTTOM_BEZEL + 40) {
            return new Rectangle();
        }
        int maxScreenWidth = getWidth() - 2 * BEZEL;
        int maxScreenHeight = availableHeight - BEZEL - BOTTOM_BEZEL;
        int screenWidth = maxScreenWidth;
        int screenHeight = screenWidth * 3 / 4;
        if (screenHeight > maxScreenHeight) {
            screenHeight = maxScreenHeight;
            screenWidth = screenHeight * 4 / 3;
        }
        int casingWidth = screenWidth + 2 * BEZEL;
        int casingHeight = screenHeight + BEZEL + BOTTOM_BEZEL;
        return new Rectangle((getWidth() - casingWidth) / 2,
                (availableHeight - casingHeight) / 2,
                casingWidth, casingHeight);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Rectangle casing = casingBounds();
        if (casing.width == 0 || casing.height == 0) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            if (standVisible) {
                paintStand(g, casing);
            }
            g.setColor(palette.panelRecessed());
            g.fillRoundRect(casing.x, casing.y, casing.width, casing.height,
                    24, 24);
            g.setColor(palette.panel());
            g.setStroke(new BasicStroke(3.0f));
            g.drawRoundRect(casing.x + 2, casing.y + 2,
                    casing.width - 5, casing.height - 5, 22, 22);
            Rectangle screen = screenBounds();
            g.setColor(screenBackground());
            g.fillRoundRect(screen.x, screen.y, screen.width, screen.height,
                    SCREEN_ARC, SCREEN_ARC);
            g.setColor(palette.line());
            g.setStroke(new BasicStroke(2.0f));
            g.drawRoundRect(screen.x, screen.y, screen.width, screen.height,
                    SCREEN_ARC, SCREEN_ARC);
        } finally {
            g.dispose();
        }
    }

    private void paintStand(Graphics2D g, Rectangle casing) {
        int casingBottom = casing.y + casing.height;
        int baseY = getHeight() - 10;
        if (baseY <= casingBottom) {
            return;
        }
        int center = casing.x + casing.width / 2;
        int baseWidth = Math.max(70, casing.width / 3);
        int neckWidth = Math.max(24, casing.width / 10);
        g.setColor(palette.panelRecessed());
        g.fillPolygon(
                new int[] {center - neckWidth / 2, center + neckWidth / 2,
                        center + baseWidth / 3, center - baseWidth / 3},
                new int[] {casingBottom - 3, casingBottom - 3, baseY, baseY},
                4);
        g.fillRoundRect(center - baseWidth / 2, baseY, baseWidth, 10, 8, 8);
        g.setColor(palette.line());
        g.drawRoundRect(center - baseWidth / 2, baseY, baseWidth, 10, 8, 8);
    }

    @Override
    protected void paintChildren(Graphics graphics) {
        Rectangle screen = screenBounds();
        if (screen.width <= 0 || screen.height <= 0) {
            return;
        }
        RoundRectangle2D clip = new RoundRectangle2D.Float(screen.x, screen.y,
                screen.width, screen.height, SCREEN_ARC, SCREEN_ARC);
        Graphics2D children = (Graphics2D) graphics.create();
        try {
            children.clip(clip);
            super.paintChildren(children);
        } finally {
            children.dispose();
        }
        Graphics2D overlay = (Graphics2D) graphics.create();
        try {
            overlay.clip(clip);
            paintOptics(overlay, screen);
        } finally {
            overlay.dispose();
        }
    }

    private void paintOptics(Graphics2D g, Rectangle screen) {
        g.setColor(new Color(0, 0, 0, SCANLINE_ALPHA));
        for (int y = screen.y + 3; y < screen.y + screen.height - 3; y += 3) {
            g.fillRect(screen.x + 3, y, screen.width - 6, 1);
        }
        Color foreground = screenForeground();
        g.setColor(new Color(foreground.getRed(), foreground.getGreen(),
                foreground.getBlue(), GLOW_ALPHA));
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(screen.x + 4, screen.y + 4,
                screen.width - 9, screen.height - 9, 12, 12);
        g.setColor(palette.line());
        g.setStroke(new BasicStroke(2.0f));
        g.drawRoundRect(screen.x, screen.y, screen.width, screen.height,
                SCREEN_ARC, SCREEN_ARC);
    }
}
