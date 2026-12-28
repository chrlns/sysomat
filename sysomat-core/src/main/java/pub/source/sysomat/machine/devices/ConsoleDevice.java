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
 */
public class ConsoleDevice implements Device {

    /** Register index of the data register (output character). */
    public static final int REG_DATA = 0;
    /** Register index of the status register (always ready). */
    public static final int REG_STATUS = 1;

    /** The status value meaning "ready". */
    public static final int STATUS_READY = 1;

    private static final int PORT_BASE = 0x60;
    private static final int MMIO_BASE = 0xF0001000;

    private final List<Integer> output = new ArrayList<>();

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
                output.add(value & 0xFF);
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
     * The characters written to the console so far.
     *
     * @return an unmodifiable view of the output buffer: the written
     *         characters, each 0..255, in write order
     */
    public List<Integer> getOutput() {
        return Collections.unmodifiableList(output);
    }

    /**
     * Replaces the output buffer (snapshot restore, task T5.4).
     *
     * @param values the characters written so far, in order;
     *               {@code null} clears the buffer
     */
    public void restoreOutput(List<Integer> values) {
        output.clear();
        if (values != null) {
            output.addAll(values);
        }
    }

    /**
     * The output buffer as text, one Latin-1 character per byte. Useful
     * for assertions and for the UI later.
     *
     * @return the written characters as a string
     */
    public String getOutputText() {
        StringBuilder text = new StringBuilder(output.size());
        for (int character : output) {
            text.append((char) character);
        }
        return text.toString();
    }
}