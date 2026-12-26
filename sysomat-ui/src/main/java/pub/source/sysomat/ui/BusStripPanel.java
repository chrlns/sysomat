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

import java.awt.Component;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/** Read-only bus statistics strip for the hardware mainboard. */
final class BusStripPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final JLabel title = new JLabel();
    private final JLabel accesses = new JLabel();
    private final JLabel hitRate = new JLabel();
    private final JTextArea lastAccess = new JTextArea(2, 24);
    private Messages messages;
    private BusStripModel.Snapshot snapshot;
    private Runnable detailHandler = () -> { };

    BusStripPanel() {
        super(new GridLayout(2, 2, 8, 2));
        lastAccess.setEditable(false);
        lastAccess.setFocusable(false);
        lastAccess.setLineWrap(true);
        lastAccess.setWrapStyleWord(true);
        lastAccess.setBorder(BorderFactory.createEmptyBorder());
        title.setName("bus.title");
        accesses.setName("bus.accesses");
        hitRate.setName("bus.hitRate");
        lastAccess.setName("bus.lastAccess");
        setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        add(title);
        add(accesses);
        add(hitRate);
        add(lastAccess);
        MouseAdapter click = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                detailHandler.run();
            }
        };
        for (Component component : new Component[] {this, title, accesses,
                hitRate, lastAccess}) {
            component.addMouseListener(click);
        }
        applyTheme(Theme.WORKBENCH);
    }

    /** Sets the action invoked when the strip or one of its labels is clicked. */
    void setDetailHandler(Runnable handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        detailHandler = handler;
    }

    /** Sets the bundle used for subsequently rendered labels. */
    void setMessages(Messages messages) {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        if (this.messages != null
                && this.messages.getLocale().equals(messages.getLocale())) {
            return;
        }
        this.messages = messages;
        render();
    }

    /** Sets the immutable values to display. */
    void setSnapshot(BusStripModel.Snapshot snapshot) {
        if (snapshot == null ? this.snapshot != null
                : !snapshot.equals(this.snapshot)) {
            this.snapshot = snapshot;
            render();
        }
    }

    /** Applies the central palette of the selected theme. */
    void applyTheme(Theme theme) {
        RetroPalette palette = RetroPalette.forTheme(theme);
        setBackground(palette.panelRecessed());
        setForeground(palette.ink());
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(palette.line()),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        for (JLabel label : new JLabel[] {title, accesses, hitRate}) {
            label.setForeground(palette.ink());
            label.setOpaque(false);
        }
        lastAccess.setForeground(palette.ink());
        lastAccess.setBackground(palette.panelRecessed());
        lastAccess.setFont(palette.machineFont().deriveFont(10.0f));
        title.setForeground(palette.accent());
        render();
        repaint();
    }

    private void render() {
        if (messages == null) {
            return;
        }
        setText(title, messages.get("overview.hardware.bus.title"));
        long count = snapshot == null ? 0 : snapshot.getDataAccesses();
        double rate = snapshot == null ? 0.0 : snapshot.getTlbHitRate();
        String last = snapshot == null ? "" : snapshot.getLastAccess();
        setText(accesses, messages.get("overview.hardware.bus.accesses", count));
        setText(hitRate, messages.get("overview.hardware.bus.tlbHitRate",
                messages.formatDecimal(rate * 100.0, 1)));
        setText(lastAccess, messages.get("overview.hardware.bus.lastAccess",
                last.isEmpty() ? messages.get("overview.hardware.bus.noAccess")
                        : last));
        String tooltip = last.isEmpty() ? null : last;
        if (tooltip == null ? lastAccess.getToolTipText() != null
                : !tooltip.equals(lastAccess.getToolTipText())) {
            lastAccess.setToolTipText(tooltip);
        }
    }

    private static void setText(JLabel label, String text) {
        if (!text.equals(label.getText())) {
            label.setText(text);
        }
    }

    private static void setText(JTextArea area, String text) {
        if (!text.equals(area.getText())) {
            area.setText(text);
        }
    }
}
