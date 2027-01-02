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
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Rectangle;
import javax.swing.JComponent;
import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;

/**
 * A line-number gutter for a {@link JTextPane}. The gutter shows one-based
 * line numbers aligned with the editor text and stays synchronized when the
 * editor scrolls. It is locale-neutral: only digits are rendered.
 *
 * <p>Issue #99: build errors report line/column, and the gutter makes the
 * error line easy to locate visually.</p>
 */
public final class LineNumberGutter extends JComponent {

    private static final long serialVersionUID = 1L;
    private static final int MARGIN = 6;

    /** The editor whose lines are numbered. */
    private final JTextPane editor;
    /** The font matching the editor. */
    private final Font font;

    /**
     * Creates a gutter for the given editor.
     *
     * @param editor the editor whose lines are numbered, not {@code null}
     * @param font the font matching the editor, not {@code null}
     */
    public LineNumberGutter(JTextPane editor, Font font) {
        if (editor == null || font == null) {
            throw new IllegalArgumentException("editor and font must not be null");
        }
        this.editor = editor;
        this.font = font;
        setFont(font);
        updateWidth();
    }

    /** Recomputes the preferred width from the current line count. */
    public void updateWidth() {
        FontMetrics fm = getFontMetrics(font);
        int lines = editor.getDocument().getDefaultRootElement().getElementCount();
        int digits = Math.max(1, String.valueOf(lines).length());
        int width = fm.charWidth('0') * digits + 2 * MARGIN;
        Dimension size = new Dimension(width, getHeight());
        setPreferredSize(size);
        setMinimumSize(size);
        setMaximumSize(size);
        revalidate();
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        g.setColor(getBackground());
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setColor(getForeground());
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        int ascent = fm.getAscent();

        Element root = editor.getDocument().getDefaultRootElement();
        int lineCount = root.getElementCount();
        for (int i = 0; i < lineCount; i++) {
            Element line = root.getElement(i);
            try {
                Rectangle r = editor.modelToView(line.getStartOffset());
                if (r == null) {
                    continue;
                }
                if (r.y + r.height < 0 || r.y > getHeight()) {
                    continue;
                }
                String text = String.valueOf(i + 1);
                int x = getWidth() - MARGIN - fm.stringWidth(text);
                int y = r.y + ascent;
                g.drawString(text, x, y);
            } catch (BadLocationException e) {
                // Should not happen: the line offsets come from the
                // document's own line map, which is valid by construction.
                // Skip this line if the invariant is ever violated.
            }
        }
    }
}
