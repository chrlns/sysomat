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

import java.util.Locale;

import pub.source.sysomat.lang.Loader;

/**
 * Stack view (task T7.2). The stack grows downwards, so the view shows
 * the dwords from the current, 4-byte aligned {@code esp} upwards
 * towards the stack base — the saved registers, return addresses and
 * arguments of the current call frame. The row holding {@code esp} is
 * marked with a {@code >}. Unmapped memory is shown as a dashed value.
 * The class is headless.
 */
public final class StackModel {

    private final Loader loader;
    private final MemoryReader reader;
    private final int[] dword = new int[4];

    private Messages messages = Messages.forLocale(Locale.ENGLISH);
    private int entryCount;

    /**
     * Creates a new stack view model observing the given machine.
     *
     * @param loader the machine to observe, not {@code null}
     */
    public StackModel(Loader loader) {
        this.loader = loader;
        this.reader = new MemoryReader(loader);
    }

    /** Sets the messages used for localized view markers. */
    void setMessages(Messages messages) {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        this.messages = messages;
    }

    /**
     * Sets the number of dwords to show.
     *
     * @param entryCount the new count, clamped to zero and above
     */
    public void setEntryCount(int entryCount) {
        this.entryCount = Math.max(0, entryCount);
    }

    /**
     * Returns the number of dwords shown.
     *
     * @return the number of dwords shown
     */
    public int getEntryCount() {
        return entryCount;
    }

    /**
     * Returns the current stack pointer, aligned down to a dword
     * boundary. This is the address of row 0.
     *
     * @return the current stack pointer, aligned down to a dword
     *         boundary; this is the address of row 0
     */
    public int getStackPointer() {
        return loader.getRegisters().getEsp() & ~3;
    }

    /**
     * Refresh hook. Rows are read live, so nothing is cached; the
     * method exists so callers can refresh all views uniformly.
     */
    public void refresh() {
        // live reads, nothing to do
    }

    /**
     * Formats one stack entry: an {@code esp} marker on row 0, the
     * address, the dword in hex and in decimal.
     *
     * @param index the entry index, {@code 0 <= index <
     *              getEntryCount()}
     * @return the formatted line
     */
    public String getRow(int index) {
        int address = getStackPointer() + index * 4;
        reader.readBytes(address, 4, dword);
        StringBuilder line = new StringBuilder();
        line.append(index == 0 ? "> " : "  ");
        line.append(String.format("%08X", address));
        line.append(":  ");
        if (dword[0] < 0) {
            line.append("--------  ").append(messages.get("view.unmapped"));
        } else {
            int value = dword[0] | (dword[1] << 8) | (dword[2] << 16)
                    | (dword[3] << 24);
            line.append(String.format("%08X", value));
            line.append("  (").append(value).append(')');
        }
        return line.toString();
    }
}