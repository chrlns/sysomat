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

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.EnumMap;
import java.util.Locale;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.SwapDevice;

/** Three live, read-only device cards for the hardware mainboard. */
final class DeviceCardPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /** Device kinds and their fixed Teneon T386-SX register addresses. */
    enum DeviceKind {
        /** Timer device. */
        TIMER(0x40, 0xF0000000, "timer"),
        /** Console device. */
        CONSOLE(0x60, 0xF0001000, "console"),
        /** Swap device. */
        SWAP(0x70, 0xF0002000, "swap");

        private final int port;
        private final int mmio;
        private final String key;

        DeviceKind(int port, int mmio, String key) {
            this.port = port;
            this.mmio = mmio;
            this.key = key;
        }
    }

    private final EnumMap<DeviceKind, DeviceCard> cards =
            new EnumMap<>(DeviceKind.class);
    private Messages messages;
    private SystemOverviewModel.Snapshot snapshot;
    private SystemOverviewModel.Snapshot previous;
    private RetroPalette palette = RetroPalette.WORKBENCH;
    private Consumer<SystemOverviewPanel.Detail> detailHandler = detail -> { };

    DeviceCardPanel() {
        super(new GridLayout(1, 3, 6, 6));
        for (DeviceKind kind : DeviceKind.values()) {
            DeviceCard card = new DeviceCard(kind);
            cards.put(kind, card);
            add(card.panel);
        }
        applyTheme(Theme.WORKBENCH);
    }

    /** Sets the recipient of device detail requests. */
    void setDetailHandler(
            Consumer<SystemOverviewPanel.Detail> handler) {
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
        this.messages = messages;
        for (DeviceCard card : cards.values()) {
            card.applyMessages();
        }
        render();
    }

    /**
     * Publishes a new immutable machine snapshot. A card is highlighted only
     * while its values differ from the preceding snapshot; the next refresh
     * clears that highlight, so there is no wall-clock animation.
     */
    void setSnapshot(SystemOverviewModel.Snapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        boolean timerChanged = previous != null && timerChanged(previous,
                snapshot);
        boolean consoleChanged = previous != null && consoleChanged(previous,
                snapshot);
        boolean swapChanged = previous != null && swapChanged(previous,
                snapshot);
        cards.get(DeviceKind.TIMER).setActive(timerChanged);
        cards.get(DeviceKind.CONSOLE).setActive(consoleChanged);
        cards.get(DeviceKind.SWAP).setActive(swapChanged);
        previous = snapshot;
        this.snapshot = snapshot;
        render();
    }

    /** Applies the central palette of the selected theme. */
    void applyTheme(Theme theme) {
        palette = RetroPalette.forTheme(theme);
        for (DeviceCard card : cards.values()) {
            card.applyTheme();
        }
        repaint();
    }

    /** @return whether the selected card currently shows a change highlight */
    boolean isActive(DeviceKind kind) {
        return cards.get(kind).active;
    }

    private void render() {
        if (messages == null || snapshot == null) {
            return;
        }
        for (DeviceCard card : cards.values()) {
            card.render();
        }
    }

    private static boolean timerChanged(
            SystemOverviewModel.Snapshot before,
            SystemOverviewModel.Snapshot after) {
        return before.isTimerEnabled() != after.isTimerEnabled()
                || before.getTimerReload() != after.getTimerReload()
                || before.getTimerCounter() != after.getTimerCounter();
    }

    private static boolean consoleChanged(
            SystemOverviewModel.Snapshot before,
            SystemOverviewModel.Snapshot after) {
        return before.getConsoleOutputCount() != after.getConsoleOutputCount()
                || before.getConsoleStatus() != after.getConsoleStatus();
    }

    private static boolean swapChanged(
            SystemOverviewModel.Snapshot before,
            SystemOverviewModel.Snapshot after) {
        return before.getSwapStatus() != after.getSwapStatus()
                || before.getSwapSlot() != after.getSwapSlot()
                || before.getSwapFrame() != after.getSwapFrame()
                || before.getSwapSlots() != after.getSwapSlots();
    }

    private static JTextArea textArea(int rows, int columns) {
        JTextArea text = new JTextArea(rows, columns);
        text.setEditable(false);
        text.setFocusable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        text.setBorder(BorderFactory.createEmptyBorder());
        text.setOpaque(false);
        return text;
    }

    /** One device card with a state LED, live values and a detail link. */
    private final class DeviceCard {

        private final DeviceKind kind;
        private final JPanel panel = new JPanel(new BorderLayout(2, 2));
        private final JLabel title = new JLabel();
        private final JLabel address = new JLabel();
        private final JLabel led = new JLabel("●");
        private final JTextArea values;
        private final JButton details = new JButton();
        private boolean active;

        private DeviceCard(DeviceKind kind) {
            this.kind = kind;
            values = textArea(3, 12);
            String prefix = "device." + kind.key;
            panel.setName(prefix);
            title.setName(prefix + ".title");
            address.setName(prefix + ".address");
            led.setName(prefix + ".led");
            values.setName(prefix + ".values");
            details.setName(prefix + ".details");
            JPanel heading = new JPanel(new BorderLayout());
            heading.setOpaque(false);
            heading.add(title, BorderLayout.CENTER);
            heading.add(led, BorderLayout.EAST);
            JPanel text = new JPanel(new BorderLayout(0, 2));
            text.setOpaque(false);
            text.add(address, BorderLayout.NORTH);
            text.add(values, BorderLayout.CENTER);
            panel.add(heading, BorderLayout.NORTH);
            panel.add(text, BorderLayout.CENTER);
            panel.add(details, BorderLayout.SOUTH);
            details.addActionListener(event ->
                    detailHandler.accept(SystemOverviewPanel.Detail.DEVICES));
            MouseAdapter click = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent event) {
                    detailHandler.accept(SystemOverviewPanel.Detail.DEVICES);
                }
            };
            for (Component component : new Component[] {panel, title, address,
                    led, values}) {
                component.addMouseListener(click);
            }
        }

        private void applyMessages() {
            if (messages == null) {
                return;
            }
            title.setText(messages.get("overview.device."
                    + kind.key + ".title"));
            address.setText(messages.get("overview.device.address",
                    String.format(Locale.ROOT, "0x%02X", kind.port),
                    String.format(Locale.ROOT, "0x%08X", kind.mmio)));
            details.setText(messages.get("overview.detail.devices"));
        }

        private void applyTheme() {
            panel.setOpaque(true);
            panel.setBackground(palette.panelRecessed());
            panel.setForeground(palette.ink());
            panel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(palette.line()),
                    BorderFactory.createEmptyBorder(4, 4, 4, 4)));
            for (JLabel label : new JLabel[] {title, address, led}) {
                label.setOpaque(false);
                label.setForeground(palette.ink());
            }
            values.setOpaque(false);
            values.setForeground(palette.ink());
            values.setBackground(palette.panelRecessed());
            values.setFont(palette.machineFont().deriveFont(10.0f));
            title.setForeground(palette.accent());
            details.setForeground(palette.ink());
            renderLed();
        }

        private void setActive(boolean active) {
            this.active = active;
            renderLed();
        }

        private void render() {
            if (messages == null || snapshot == null) {
                return;
            }
            switch (kind) {
                case TIMER -> values.setText(messages.get(
                        "overview.device.timer.detail",
                        enabled(snapshot.isTimerEnabled()),
                        snapshot.getTimerReload(), snapshot.getTimerCounter()));
                case CONSOLE -> values.setText(messages.get(
                        "overview.device.console.detail",
                        snapshot.getConsoleOutputCount(),
                        snapshot.getConsoleStatus()));
                case SWAP -> values.setText(messages.get(
                        "overview.device.swap.detail",
                        snapshot.getSwapStatus(), snapshot.getSwapSlot(),
                        hex(snapshot.getSwapFrame()), snapshot.getSwapSlots()));
                default -> throw new IllegalStateException(
                        "unknown device kind: " + kind);
            }
            values.setToolTipText(values.getText());
            renderLed();
        }

        private void renderLed() {
            if (snapshot == null || messages == null) {
                led.setForeground(palette.inkDim());
                led.setToolTipText(null);
                return;
            }
            boolean online = switch (kind) {
                case TIMER -> snapshot.isTimerEnabled();
                case CONSOLE -> snapshot.getConsoleStatus()
                        == ConsoleDevice.STATUS_READY;
                case SWAP -> snapshot.getSwapStatus() == SwapDevice.STATUS_OK;
                default -> false;
            };
            led.setForeground(active ? palette.accent()
                    : online ? palette.inkBright() : palette.inkDim());
            led.setToolTipText(active ? messages.get("overview.device.changed")
                    : online ? messages.get("overview.device.online")
                    : messages.get("overview.device.offline"));
        }

        private String enabled(boolean value) {
            return messages.get(value ? "overview.enabled"
                    : "overview.disabled");
        }

        private static String hex(int value) {
            return String.format(Locale.ROOT, "0x%08X", value);
        }
    }
}
