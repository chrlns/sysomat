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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The console of AGENTS.md section 4.5: an output device with an
 * observable buffer. Writing the data register appends the low byte of
 * the value to the output buffer; the status register always reports
 * ready, the simulation has no flow control.
 *
 * <p>The buffer is what the tests and the UI observe; there is no
 * rendering here. Keyboard input belongs to the separate {@link
 * KeyboardDevice}; reading the console data register therefore returns
 * zero.</p>
 *
 * <p>Because the console sits behind MMIO, ring-3 code can write it with
 * ordinary stores even though {@code out} is privileged.</p>
 *
 * <p>The output buffer is a bounded ring buffer ({@link #MAX_OUTPUT_CHARS}
 * entries). When full, the oldest characters are dropped and {@link
 * #getOverflowCount()} increases, preventing unbounded heap growth from
 * a guest that spins on console output (AGENTS.md section 3.3).</p>
 */
public class ConsoleDevice implements Device {

    /** Register index of the data register (output character). */
    public static final int REG_DATA = 0;
    /** Register index of the status register (always ready). */
    public static final int REG_STATUS = 1;

    /** The status value meaning "ready". */
    public static final int STATUS_READY = 1;

    /**
     * Maximum number of characters retained in the output buffer.
     * 64K characters is far beyond typical console output for teaching
     * exercises while bounding heap growth.
     */
    public static final int MAX_OUTPUT_CHARS = 65536;

    private static final int PORT_BASE = 0x60;
    private static final int MMIO_BASE = 0xF0001000;

    private final int[] buffer = new int[MAX_OUTPUT_CHARS];
    private int head = 0;
    private int size = 0;
    private long overflowCount = 0;

    /**
     * Creates a console with an empty output buffer.
     */
    public ConsoleDevice() {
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
        return 2;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Reading {@link #REG_DATA} returns zero because input belongs to
     * {@link KeyboardDevice}; reading {@link #REG_STATUS} returns {@link
     * #STATUS_READY}.
     *
     * @throws IllegalArgumentException if the register index is out of
     *         range
     */
    @Override
    public int readRegister(int index) {
        switch (index) {
            case REG_DATA:
                return 0;
            case REG_STATUS:
                return STATUS_READY;
            default:
                throw new IllegalArgumentException(
                        "console register out of range: " + index);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Writing {@link #REG_DATA} appends the low byte of the value to
     * the output buffer; writing {@link #REG_STATUS} is ignored (the
     * register is read-only).
     *
     * @throws IllegalArgumentException if the register index is out of
     *         range
     */
    @Override
    public void writeRegister(int index, int value) {
        switch (index) {
            case REG_DATA:
                if (size < MAX_OUTPUT_CHARS) {
                    buffer[(head + size) % MAX_OUTPUT_CHARS] = value & 0xFF;
                    size++;
                } else {
                    // Buffer full: drop oldest (ring buffer) and count
                    // the overflow so the loss is visible.
                    buffer[head] = value & 0xFF;
                    head = (head + 1) % MAX_OUTPUT_CHARS;
                    overflowCount++;
                }
                break;
            case REG_STATUS:
                // read-only
                break;
            default:
                throw new IllegalArgumentException(
                        "console register out of range: " + index);
        }
    }

    /** {@inheritDoc} */
    @Override
    public int tick() {
        return -1;
    }

    /**
     * The characters currently retained in the output buffer.
     *
     * <p>When the buffer has overflowed, this returns the most recent
     * {@link #MAX_OUTPUT_CHARS} characters; earlier characters were
     * dropped. Use {@link #getOverflowCount()} to detect loss.</p>
     *
     * @return an unmodifiable list of the retained characters, each
     *         0..255, in write order
     */
    public List<Integer> getOutput() {
        List<Integer> result = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            result.add(buffer[(head + i) % MAX_OUTPUT_CHARS]);
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * The number of characters dropped because the buffer was full.
     *
     * @return the overflow counter (0 when no characters were dropped)
     */
    public long getOverflowCount() {
        return overflowCount;
    }

    /**
     * Replaces the output buffer (snapshot restore, task T5.4).
     *
     * <p>If {@code values} exceeds {@link #MAX_OUTPUT_CHARS}, only the
     * most recent characters are retained and the overflow counter is
     * increased accordingly.</p>
     *
     * @param values the characters written so far, in order;
     *               {@code null} clears the buffer
     */
    public void restoreOutput(List<Integer> values) {
        head = 0;
        size = 0;
        overflowCount = 0;
        if (values == null) {
            return;
        }
        int start = Math.max(0, values.size() - MAX_OUTPUT_CHARS);
        if (start > 0) {
            overflowCount = start;
        }
        for (int i = start; i < values.size(); i++) {
            buffer[size++] = values.get(i) & 0xFF;
        }
    }

    /**
     * The retained output buffer as text, one Latin-1 character per
     * byte. Useful for assertions and for the UI later.
     *
     * @return the retained characters as a string
     */
    public String getOutputText() {
        StringBuilder text = new StringBuilder(size);
        for (int i = 0; i < size; i++) {
            text.append((char) buffer[(head + i) % MAX_OUTPUT_CHARS]);
        }
        return text.toString();
    }
}