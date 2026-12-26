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
import java.awt.Color;
import java.awt.Component;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.SwapDevice;

/** Three live, read-only device cards for the hardware mainboard. */
final class DeviceCardPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Pattern MEMORY_ADDRESS = Pattern.compile(
            "\\[([0-9A-Fa-f]{8})\\]");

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

        int port() {
            return port;
        }

        int mmio() {
            return mmio;
        }

        boolean contains(int address) {
            long value = Integer.toUnsignedLong(address);
            long base = Integer.toUnsignedLong(mmio);
            return value >= base && value < base + 0x1000;
        }
    }

    private final EnumMap<DeviceKind, DeviceCard> cards =
            new EnumMap<>(DeviceKind.class);
    private Messages messages;
    private SystemOverviewModel.Snapshot snapshot;
    private SystemOverviewModel.Snapshot previous;
    private final EnumMap<DeviceKind, Long> activityCounts =
            new EnumMap<>(DeviceKind.class);
    private final EnumMap<DeviceKind, Long> handledCounts =
            new EnumMap<>(DeviceKind.class);
    private long activityGeneration = -1;
    private long handledGeneration = -1;
    /** Desired event source; all other event state is guarded by this panel. */
    private volatile EventListModel observedEvents;
    /** Actually registered source, guarded by this panel's monitor. */
    private EventListModel registeredEvents;
    /** Invalidates callbacks that were already in flight during reset/dispose. */
    private volatile long lifecycleEpoch;
    private final EventListModel.Listener eventListener = this::onEvent;
    private RetroPalette palette = RetroPalette.WORKBENCH;
    private Consumer<DeviceKind> detailHandler = kind -> { };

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
    void setDetailHandler(Consumer<DeviceKind> handler) {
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
        setSnapshot(snapshot, null);
    }

    /**
     * Publishes a snapshot and marks devices accessed by new memory events.
     * The highlight is cleared by the next refresh without new activity.
     */
    void setSnapshot(SystemOverviewModel.Snapshot snapshot,
            EventListModel events) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        boolean timerChanged = previous != null && timerChanged(previous,
                snapshot);
        boolean consoleChanged = previous != null && consoleChanged(previous,
                snapshot);
        boolean swapChanged = previous != null && swapChanged(previous,
                snapshot);
        EnumMap<DeviceKind, Boolean> eventChanges = eventChanges(events);
        cards.get(DeviceKind.TIMER).setActive(timerChanged
                || eventChanges.get(DeviceKind.TIMER));
        cards.get(DeviceKind.CONSOLE).setActive(consoleChanged
                || eventChanges.get(DeviceKind.CONSOLE));
        cards.get(DeviceKind.SWAP).setActive(swapChanged
                || eventChanges.get(DeviceKind.SWAP));
        previous = snapshot;
        this.snapshot = snapshot;
        render();
    }

    /**
     * Reads the generation and activity counters under one event-model
     * monitor, then updates the panel under its monitor. The lock order is
     * always event model before panel, matching listener delivery.
     */
    private EnumMap<DeviceKind, Boolean> eventChanges(EventListModel events) {
        while (true) {
            if (!observeEvents(events)) {
                continue;
            }
            EnumMap<DeviceKind, Boolean> result =
                    new EnumMap<>(DeviceKind.class);
            for (DeviceKind kind : DeviceKind.values()) {
                result.put(kind, false);
            }
            if (events == null) {
                return result;
            }
            synchronized (events) {
                synchronized (this) {
                    if (observedEvents != events
                            || registeredEvents != events) {
                        continue;
                    }
                    long generation = events.getGeneration();
                    if (generation != handledGeneration) {
                        handledGeneration = generation;
                        handledCounts.clear();
                        if (activityGeneration != generation) {
                            activityGeneration = generation;
                            activityCounts.clear();
                        }
                    }
                    for (DeviceKind kind : DeviceKind.values()) {
                        long count = activityCounts.getOrDefault(kind, 0L);
                        long handled = handledCounts.getOrDefault(kind, 0L);
                        result.put(kind, count != handled);
                        handledCounts.put(kind, count);
                    }
                    return result;
                }
            }
        }
    }

    /**
     * Ensures that the desired source and the registered listener agree.
     * A false result asks the caller to retry after a concurrent rebind.
     */
    private boolean observeEvents(EventListModel events) {
        EventListModel oldRegistered;
        long epoch;
        synchronized (this) {
            if (observedEvents == events && registeredEvents == events) {
                return true;
            }
            oldRegistered = registeredEvents;
            observedEvents = events;
            lifecycleEpoch++;
            epoch = lifecycleEpoch;
            clearActivityLocked();
        }

        // Never hold the panel monitor while acquiring an event-model
        // monitor. Listener delivery acquires the panel only after the
        // event-model monitor has already been acquired.
        if (oldRegistered != null) {
            synchronized (oldRegistered) {
                oldRegistered.removeListener(eventListener);
                synchronized (this) {
                    if (registeredEvents == oldRegistered) {
                        registeredEvents = null;
                    }
                }
            }
        }
        if (events == null) {
            synchronized (this) {
                return observedEvents == null && registeredEvents == null
                        && lifecycleEpoch == epoch;
            }
        }
        synchronized (events) {
            synchronized (this) {
                if (observedEvents != events || lifecycleEpoch != epoch) {
                    return false;
                }
                if (registeredEvents == events) {
                    return true;
                }
                events.addListener(eventListener);
                registeredEvents = events;
                long generation = events.getGeneration();
                activityGeneration = generation;
                handledGeneration = generation;
                return true;
            }
        }
    }

    private void onEvent(EventListModel source,
            EventListModel.Record record) {
        if (record == null
                || (record.getKind() != EventLog.Entry.Kind.MEMORY_READ
                && record.getKind() != EventLog.Entry.Kind.MEMORY_WRITE)) {
            return;
        }
        long epoch = lifecycleEpoch;
        int address = memoryAddress(record.getText());
        synchronized (this) {
            // The source and epoch checks must be inside the panel lock:
            // reset/dispose may already have cleared the activity state.
            if (epoch != lifecycleEpoch || source != observedEvents
                    || source != registeredEvents
                    || record.getGeneration() < activityGeneration) {
                return;
            }
            if (record.getGeneration() > activityGeneration) {
                activityGeneration = record.getGeneration();
                activityCounts.clear();
                handledCounts.clear();
            }
            for (DeviceKind kind : DeviceKind.values()) {
                if (kind.contains(address)) {
                    activityCounts.merge(kind, 1L, Long::sum);
                }
            }
        }
    }

    /** Resets value and event baselines when the observed machine changes. */
    void reset() {
        previous = null;
        EventListModel events = observedEvents;
        if (events == null) {
            synchronized (this) {
                lifecycleEpoch++;
                clearActivityLocked();
            }
        } else {
            synchronized (events) {
                synchronized (this) {
                    lifecycleEpoch++;
                    long generation = events.getGeneration();
                    clearActivityLocked();
                    activityGeneration = generation;
                    handledGeneration = generation;
                }
            }
        }
        for (DeviceCard card : cards.values()) {
            card.setActive(false);
        }
    }

    /** Detaches the event listener when the panel is disposed. */
    void dispose() {
        while (true) {
            EventListModel registered;
            synchronized (this) {
                registered = registeredEvents;
                if (registered == null) {
                    observedEvents = null;
                    lifecycleEpoch++;
                    clearActivityLocked();
                    return;
                }
            }
            synchronized (registered) {
                registered.removeListener(eventListener);
                synchronized (this) {
                    if (registeredEvents == registered) {
                        registeredEvents = null;
                    }
                    observedEvents = null;
                    lifecycleEpoch++;
                    clearActivityLocked();
                    if (registeredEvents == null) {
                        return;
                    }
                }
            }
        }
    }

    /** Clears event activity while the panel monitor is held. */
    private void clearActivityLocked() {
        activityCounts.clear();
        handledCounts.clear();
        activityGeneration = -1;
        handledGeneration = -1;
    }

    private static int memoryAddress(String text) {
        Matcher matcher = MEMORY_ADDRESS.matcher(text);
        if (!matcher.find()) {
            return -1;
        }
        return (int) Long.parseLong(matcher.group(1), 16);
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

    /** @return the panel for one device, for layout and interaction tests */
    JPanel getCardPanel(DeviceKind kind) {
        return cards.get(kind).panel;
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

    private static void setText(JLabel label, String text) {
        if (!text.equals(label.getText())) {
            label.setText(text);
        }
    }

    private static JTextArea textArea(int rows, int columns) {
        JTextArea text = new JTextArea(rows, columns);
        text.setEditable(false);
        text.setFocusable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setBorder(BorderFactory.createEmptyBorder());
        text.setOpaque(false);
        return text;
    }

    /** One device card with a state LED, live values and a detail click. */
    private final class DeviceCard {
        private final DeviceKind kind;
        private final JPanel panel = new JPanel(new BorderLayout(2, 2));
        private final JLabel title = new JLabel();
        private final JLabel address = new JLabel();
        private final JLabel led = new JLabel("●");
        private final JTextArea values;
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
            MouseAdapter click = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent event) {
                    detailHandler.accept(DeviceCard.this.kind);
                }
            };
            for (Component component : new Component[] {panel, heading, title,
                    led, text, address, values}) {
                component.addMouseListener(click);
            }
        }

        private void applyMessages() {
            if (messages == null) {
                return;
            }
            setText(title, messages.get("overview.device."
                    + kind.key + ".title"));
            setText(address, messages.get("overview.device.address",
                    String.format(Locale.ROOT, "0x%02X", kind.port),
                    String.format(Locale.ROOT, "0x%08X", kind.mmio)));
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
            renderLed();
        }

        private void setActive(boolean active) {
            if (this.active != active) {
                this.active = active;
                renderLed();
            }
        }

        private void render() {
            if (messages == null || snapshot == null) {
                return;
            }
            String text;
            switch (kind) {
                case TIMER -> text = messages.get(
                        "overview.device.timer.detail",
                        enabled(snapshot.isTimerEnabled()),
                        snapshot.getTimerReload(), snapshot.getTimerCounter());
                case CONSOLE -> text = messages.get(
                        "overview.device.console.detail",
                        snapshot.getConsoleOutputCount(),
                        snapshot.getConsoleStatus());
                case SWAP -> text = messages.get(
                        "overview.device.swap.detail",
                        snapshot.getSwapStatus(), snapshot.getSwapSlot(),
                        hex(snapshot.getSwapFrame()), snapshot.getSwapSlots());
                default -> throw new IllegalStateException(
                        "unknown device kind: " + kind);
            }
            if (!text.equals(values.getText())) {
                values.setText(text);
            }
            if (!text.equals(values.getToolTipText())) {
                values.setToolTipText(text);
            }
            renderLed();
        }

        private void renderLed() {
            if (snapshot == null || messages == null) {
                updateLed(palette.inkDim(), null);
                return;
            }
            boolean online = switch (kind) {
                case TIMER -> snapshot.isTimerEnabled();
                case CONSOLE -> snapshot.getConsoleStatus()
                        == ConsoleDevice.STATUS_READY;
                case SWAP -> snapshot.getSwapStatus() == SwapDevice.STATUS_OK;
                default -> false;
            };
            updateLed(active ? palette.accent()
                    : online ? palette.inkBright() : palette.inkDim(),
                    active ? messages.get("overview.device.changed")
                    : online ? messages.get("overview.device.online")
                    : messages.get("overview.device.offline"));
        }

        private void updateLed(Color color, String tooltip) {
            if (!color.equals(led.getForeground())) {
                led.setForeground(color);
            }
            if (!Objects.equals(tooltip, led.getToolTipText())) {
                led.setToolTipText(tooltip);
            }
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
