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
package pub.source.sysomat.machine.devices;

import java.util.ArrayDeque;
import java.util.List;

/**
 * A deterministic keyboard with a bounded FIFO of external input events.
 * Events carry their logical input timestamp and remain visible until the
 * guest acknowledges them. Polling needs no interrupt; when enabled, the
 * device requests vector {@value #INTERRUPT_VECTOR} once for each event
 * that becomes visible after the previous acknowledgement.
 *
 * <p>Register 0 reads the current character, register 1 reports available
 * input and an outstanding interrupt, register 2 controls interrupt
 * generation, register 3 reads the key code, registers 4 and 5 read the
 * low and high words of the logical timestamp, and a write to register 6
 * acknowledges the current event. All registers except control and
 * acknowledge are read-only.</p>
 *
 * <p>The FIFO is bounded ({@link #MAX_PENDING_EVENTS} entries). When full,
 * the oldest event is dropped and {@link #getOverflowCount()} increases,
 * matching the {@link ConsoleDevice} overflow policy and preventing an
 * exception from escaping into the protocol caller.</p>
 */
public class KeyboardDevice implements Device {

    /** The interrupt vector requested for keyboard input. */
    public static final int INTERRUPT_VECTOR = 33;

    /** Register index of the current event's character. */
    public static final int REG_DATA = 0;
    /** Register index of the input status. */
    public static final int REG_STATUS = 1;
    /** Register index of the interrupt control word. */
    public static final int REG_CONTROL = 2;
    /** Register index of the current event's key code. */
    public static final int REG_KEY_CODE = 3;
    /** Register index of the low timestamp word. */
    public static final int REG_TIME_LOW = 4;
    /** Register index of the high timestamp word. */
    public static final int REG_TIME_HIGH = 5;
    /** Register index of the write-only acknowledgement command. */
    public static final int REG_ACK = 6;

    /** Status bit set while at least one event is pending. */
    public static final int STATUS_AVAILABLE = 1;
    /** Status bit set after an interrupt was requested for the current event. */
    public static final int STATUS_INTERRUPT_PENDING = 2;
    /** Control bit enabling keyboard interrupts. */
    public static final int CONTROL_INTERRUPT_ENABLE = 1;
    /** Maximum number of buffered events. */
    public static final int MAX_PENDING_EVENTS = 256;

    private static final int PORT_BASE = 0x64;
    private static final int MMIO_BASE = 0xF0003000;

    private final ArrayDeque<KeyboardEvent> pending = new ArrayDeque<>();
    private boolean interruptEnabled;
    private boolean interruptOutstanding;
    private long overflowCount;

    /**
     * Creates an empty keyboard with interrupts disabled.
     */
    public KeyboardDevice() {
    }

    /** {@inheritDoc} */
    @Override
    public int getPortBase() {
        return PORT_BASE;
    }

    /** {@inheritDoc} */
    @Override
    public int getMmioBase() {
        return MMIO_BASE;
    }

    /** {@inheritDoc} */
    @Override
    public int getRegisterCount() {
        return 7;
    }

    /** {@inheritDoc} */
    @Override
    public int readRegister(int index) {
        KeyboardEvent current = pending.peek();
        switch (index) {
            case REG_DATA:
                return current == null ? 0 : current.getCharacter();
            case REG_STATUS:
                return (current == null ? 0 : STATUS_AVAILABLE)
                        | (interruptOutstanding ? STATUS_INTERRUPT_PENDING : 0);
            case REG_CONTROL:
                return interruptEnabled ? CONTROL_INTERRUPT_ENABLE : 0;
            case REG_KEY_CODE:
                return current == null ? 0 : current.getKeyCode();
            case REG_TIME_LOW:
                return current == null ? 0 : (int) current.getLogicalTime();
            case REG_TIME_HIGH:
                return current == null ? 0
                        : (int) (current.getLogicalTime() >>> 32);
            case REG_ACK:
                return 0;
            default:
                throw new IllegalArgumentException(
                        "keyboard register out of range: " + index);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void writeRegister(int index, int value) {
        switch (index) {
            case REG_CONTROL:
                setInterruptEnabled((value & CONTROL_INTERRUPT_ENABLE) != 0);
                break;
            case REG_ACK:
                acknowledge();
                break;
            case REG_DATA:
            case REG_STATUS:
            case REG_KEY_CODE:
            case REG_TIME_LOW:
            case REG_TIME_HIGH:
                break;
            default:
                throw new IllegalArgumentException(
                        "keyboard register out of range: " + index);
        }
    }

    /** {@inheritDoc} */
    @Override
    public int tick() {
        if (!interruptEnabled || pending.isEmpty() || interruptOutstanding) {
            return -1;
        }
        interruptOutstanding = true;
        return INTERRUPT_VECTOR;
    }

    /**
     * Appends one external input event to the FIFO. When the bounded queue
     * is full, the oldest event is dropped and {@link #getOverflowCount()}
     * increases, matching the {@link ConsoleDevice} overflow policy.
     *
     * @param event the event, not {@code null}
     */
    public void enqueue(KeyboardEvent event) {
        if (event == null) {
            throw new IllegalArgumentException(
                    "keyboard event must not be null");
        }
        if (pending.size() >= MAX_PENDING_EVENTS) {
            pending.poll();
            overflowCount++;
        }
        pending.add(event);
    }

    /**
     * Removes and returns the current event, if any. Acknowledging rearms
     * interrupt generation for the next queued event.
     *
     * @return the removed event, or {@code null} when the queue is empty
     */
    public KeyboardEvent acknowledge() {
        KeyboardEvent removed = pending.poll();
        interruptOutstanding = false;
        return removed;
    }

    /**
     * Returns the current event without removing it.
     *
     * @return the current event, or {@code null} when the queue is empty
     */
    public KeyboardEvent getNextEvent() {
        return pending.peek();
    }

    /**
     * Returns an immutable snapshot of the pending FIFO.
     *
     * @return the pending events in acknowledgement order
     */
    public List<KeyboardEvent> getPendingEvents() {
        return List.copyOf(pending);
    }

    /**
     * Returns the number of pending events.
     *
     * @return the queue size
     */
    public int getPendingCount() {
        return pending.size();
    }

    /**
     * Returns the number of events dropped because the bounded FIFO was
     * full. The drop-oldest policy matches {@link ConsoleDevice}.
     *
     * @return the cumulative overflow count
     */
    public long getOverflowCount() {
        return overflowCount;
    }

    /**
     * Enables or disables interrupt generation. Disabling rearms the
     * device; enabling with queued input requests the IRQ on the next tick.
     *
     * @param enabled whether keyboard interrupts are enabled
     */
    public void setInterruptEnabled(boolean enabled) {
        interruptEnabled = enabled;
        if (!enabled) {
            interruptOutstanding = false;
        }
    }

    /**
     * Returns whether interrupt generation is enabled.
     *
     * @return the interrupt-enable state
     */
    public boolean isInterruptEnabled() {
        return interruptEnabled;
    }

    /**
     * Returns whether an IRQ was requested and not yet acknowledged.
     *
     * @return the outstanding-interrupt state
     */
    public boolean isInterruptOutstanding() {
        return interruptOutstanding;
    }

    /**
     * Restores keyboard state for a snapshot.
     *
     * @param events the pending events in FIFO order, not {@code null}
     * @param enabled the interrupt-enable state
     * @param outstanding the outstanding-interrupt state
     */
    public void restoreState(List<KeyboardEvent> events, boolean enabled,
            boolean outstanding) {
        if (events == null || events.size() > MAX_PENDING_EVENTS
                || events.stream().anyMatch(event -> event == null)) {
            throw new IllegalArgumentException("invalid keyboard event queue");
        }
        if (outstanding && (!enabled || events.isEmpty())) {
            throw new IllegalArgumentException(
                    "outstanding keyboard IRQ requires enabled, pending input");
        }
        pending.clear();
        pending.addAll(events);
        interruptEnabled = enabled;
        interruptOutstanding = outstanding;
    }

    /**
     * Clears all pending input and disables interrupts on a fresh load.
     */
    public void reset() {
        pending.clear();
        interruptEnabled = false;
        interruptOutstanding = false;
        overflowCount = 0;
    }
}
