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

import pub.source.sysomat.lang.Loader;

/**
 * Hexdump view over the selected virtual or physical address space
 * (task T7.2). The model is deliberately lazy: it reports a total row
 * count in constant time and formats a single row only when it is asked
 * for, so a Swing {@code JList} can virtualise the display and stay
 * responsive even when the range spans thousands of rows. Each line
 * shows the selected address, the translated physical address, sixteen
 * bytes and their ASCII rendering. Unmapped memory is shown as {@code --}
 * bytes and a dashed physical address. The class is headless.
 */
public final class HexdumpModel {

    /** Bytes shown per row. */
    public static final int BYTES_PER_ROW = 16;

    private static final long ADDRESS_SPACE_SIZE = 0x1_0000_0000L;
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private final MemoryReader reader;
    private final int[] buffer = new int[BYTES_PER_ROW];
    private final StringBuilder line = new StringBuilder(128);

    private int baseAddress;
    private int rowCount;
    private MemoryReader.AddressSpace addressSpace =
            MemoryReader.AddressSpace.VIRTUAL;

    /**
     * Creates a new hexdump model observing the given machine.
     *
     * @param loader the machine to observe, not {@code null}
     */
    public HexdumpModel(Loader loader) {
        this.reader = new MemoryReader(loader);
    }

    /**
     * Sets the virtual address of the first row.
     *
     * @param baseAddress the new virtual base address
     */
    public void setBaseAddress(int baseAddress) {
        setBaseAddress(baseAddress, MemoryReader.AddressSpace.VIRTUAL);
    }

    /**
     * Sets the address of the first row in the selected address space.
     *
     * @param baseAddress  the new base address
     * @param addressSpace virtual or physical address space
     */
    public void setBaseAddress(int baseAddress,
            MemoryReader.AddressSpace addressSpace) {
        if (addressSpace == null) {
            throw new IllegalArgumentException(
                    "addressSpace must not be null");
        }
        this.baseAddress = baseAddress;
        this.addressSpace = addressSpace;
    }

    /**
     * Returns the address of the first row.
     *
     * @return the virtual or physical base address
     */
    public int getBaseAddress() {
        return baseAddress;
    }

    /**
     * Returns the address space of the first row.
     *
     * @return virtual or physical address space
     */
    public MemoryReader.AddressSpace getAddressSpace() {
        return addressSpace;
    }

    /**
     * Sets the number of rows.
     *
     * @param rowCount the new row count, clamped to zero and above
     */
    public void setRowCount(int rowCount) {
        this.rowCount = Math.max(0, rowCount);
    }

    /**
     * Returns the total number of rows, computed in constant time
     * without touching memory.
     *
     * @return the total number of rows, computed without touching
     *         memory (constant time)
     */
    public int getRowCount() {
        return rowCount;
    }

    /**
     * Refresh hook. Rows are read live, so nothing is cached; the
     * method exists so callers can refresh all views uniformly.
     */
    public void refresh() {
        // live reads, nothing to do
    }

    /**
     * The physical address of the first byte of a row.
     *
     * @param index the row index
     * @return the physical address, or {@link MemoryReader#UNMAPPED}
     */
    public int physicalAddressOf(int index) {
        long address = addressOf(index);
        if (index < 0 || address < 0 || address >= ADDRESS_SPACE_SIZE) {
            return MemoryReader.UNMAPPED;
        }
        return reader.translate((int) address, addressSpace);
    }

    /**
     * Formats one row: the selected virtual or physical address, the
     * translated physical address, sixteen bytes and their ASCII
     * rendering. MMIO registers are shown as little-endian register
     * words when the row contains complete aligned words.
     *
     * @param index the row index, {@code 0 <= index < getRowCount()}
     * @return the formatted line
     */
    public String getRow(int index) {
        long addressLong = addressOf(index);
        boolean valid = index >= 0 && addressLong >= 0
                && addressLong < ADDRESS_SPACE_SIZE;
        int address = valid ? (int) addressLong : 0;
        if (valid) {
            reader.readBytes(address, BYTES_PER_ROW, buffer, addressSpace);
        } else {
            for (int i = 0; i < BYTES_PER_ROW; i++) {
                buffer[i] = -1;
            }
        }
        int physicalAddress = valid
                ? reader.translate(address, addressSpace) : MemoryReader.UNMAPPED;
        line.setLength(0);
        if (valid) {
            appendHex8(line, address);
        } else {
            line.append("--------");
        }
        line.append("  ");
        if (physicalAddress == MemoryReader.UNMAPPED) {
            line.append("--------");
        } else {
            appendHex8(line, physicalAddress);
        }
        line.append("  ");
        for (int i = 0; i < BYTES_PER_ROW; i++) {
            int value = buffer[i];
            if (value < 0) {
                line.append("--");
            } else {
                line.append(HEX[value >>> 4]);
                line.append(HEX[value & 0xF]);
            }
            line.append(i == BYTES_PER_ROW - 1 ? "  " : ' ');
        }
        for (int i = 0; i < BYTES_PER_ROW; i++) {
            int value = buffer[i];
            line.append(value >= 0x20 && value <= 0x7E ? (char) value : '.');
        }
        return line.toString();
    }

    private long addressOf(int index) {
        return Integer.toUnsignedLong(baseAddress)
                + (long) index * BYTES_PER_ROW;
    }

    private static void appendHex8(StringBuilder target, int value) {
        for (int shift = 28; shift >= 0; shift -= 4) {
            target.append(HEX[(value >>> shift) & 0xF]);
        }
    }
}