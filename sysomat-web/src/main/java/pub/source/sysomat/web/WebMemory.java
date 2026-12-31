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
package pub.source.sysomat.web;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.mmu.Mmu;

/**
 * Read-only hexdump rows for the browser machine view.
 *
 * <p>The Swing UI has the same observation rules in its UI-only
 * {@code MemoryReader}. This web-local model keeps that behavior without
 * making the browser module depend on Swing. Virtual addresses are walked
 * through the current page tables without changing A/D bits or the TLB;
 * physical addresses bypass translation. Unmapped bytes and invalid MMIO
 * accesses are represented by {@code -1} and rendered as dashes.</p>
 */
final class WebMemory {

    /** Address-space selector for virtual addresses. */
    static final int VIRTUAL = 0;
    /** Address-space selector for physical addresses. */
    static final int PHYSICAL = 1;
    /** Number of bytes in one hexdump row. */
    static final int BYTES_PER_ROW = 16;

    private static final int UNMAPPED = -1;
    private static final int MAX_ROWS = 4096;
    private static final long ADDRESS_SPACE_SIZE = 0x1_0000_0000L;
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private WebMemory() {
    }

    /**
     * Formats a bounded number of rows, separated by newline characters.
     *
     * @param loader machine to observe
     * @param baseAddress first address, interpreted as a 32-bit pattern
     * @param rowCount number of rows, from zero through {@value #MAX_ROWS}
     * @param addressSpace {@link #VIRTUAL} or {@link #PHYSICAL}
     * @return formatted rows, or an empty string for zero rows
     */
    static String rows(Loader loader, int baseAddress, int rowCount,
            int addressSpace) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        if (rowCount < 0 || rowCount > MAX_ROWS) {
            throw new IllegalArgumentException("rowCount must be 0.." + MAX_ROWS);
        }
        if (addressSpace != VIRTUAL && addressSpace != PHYSICAL) {
            throw new IllegalArgumentException("invalid address space");
        }
        StringBuilder result = new StringBuilder(rowCount * 80);
        int[] buffer = new int[BYTES_PER_ROW];
        for (int index = 0; index < rowCount; index++) {
            if (index > 0) {
                result.append('\n');
            }
            result.append(row(loader, baseAddress, index, addressSpace, buffer));
        }
        return result.toString();
    }

    private static String row(Loader loader, int baseAddress, int index,
            int addressSpace, int[] buffer) {
        long addressLong = Integer.toUnsignedLong(baseAddress)
                + (long) index * BYTES_PER_ROW;
        boolean valid = index >= 0 && addressLong >= 0
                && addressLong < ADDRESS_SPACE_SIZE;
        int address = valid ? (int) addressLong : 0;
        if (valid) {
            readBytes(loader, address, BYTES_PER_ROW, buffer, addressSpace);
        } else {
            for (int i = 0; i < BYTES_PER_ROW; i++) {
                buffer[i] = UNMAPPED;
            }
        }
        int physicalAddress = valid
                ? translate(loader, address, addressSpace) : UNMAPPED;

        StringBuilder line = new StringBuilder(128);
        if (valid) {
            appendHex8(line, address);
        } else {
            line.append("--------");
        }
        line.append("  ");
        if (physicalAddress == UNMAPPED) {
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
            if (i == BYTES_PER_ROW - 1) {
                line.append("  ");
            } else {
                line.append(' ');
            }
        }
        for (int i = 0; i < BYTES_PER_ROW; i++) {
            int value = buffer[i];
            line.append(value >= 0x20 && value <= 0x7E ? (char) value : '.');
        }
        return line.toString();
    }

    private static int translate(Loader loader, int address,
            int addressSpace) {
        if (addressSpace == PHYSICAL) {
            return translatePhysical(loader, address);
        }
        Registers registers = loader.getRegisters();
        if ((registers.getCr0() & Registers.CR0_PG) == 0) {
            if (isMmioRangeAddress(loader, address)) {
                return address;
            }
            return inRam(loader, address, 1) ? address : UNMAPPED;
        }
        PhysicalMemory memory = loader.getMemory();
        int directoryBase = registers.getCr3() & Mmu.FRAME_MASK;
        int directoryEntry = readPhysicalWord(memory,
                directoryBase + ((address >>> 22) & 0x3FF) * 4);
        if ((directoryEntry & Mmu.ENTRY_PRESENT) == 0) {
            return UNMAPPED;
        }
        int tableBase = directoryEntry & Mmu.FRAME_MASK;
        int leafEntry = readPhysicalWord(memory,
                tableBase + ((address >>> 12) & 0x3FF) * 4);
        if ((leafEntry & Mmu.ENTRY_PRESENT) == 0) {
            return UNMAPPED;
        }
        int physical = (leafEntry & Mmu.FRAME_MASK)
                | (address & Mmu.OFFSET_MASK);
        if (isMmioRangeAddress(loader, physical)) {
            return physical;
        }
        return inRam(loader, physical, 1) ? physical : UNMAPPED;
    }

    private static int translatePhysical(Loader loader, int address) {
        if (isMmioRangeAddress(loader, address)) {
            return address;
        }
        return inRam(loader, address, 1) ? address : UNMAPPED;
    }

    private static void readBytes(Loader loader, int address, int count,
            int[] into, int addressSpace) {
        long unsignedAddress = Integer.toUnsignedLong(address);
        int cursor = 0;
        while (cursor < count) {
            long currentLong = unsignedAddress + cursor;
            if (currentLong >= ADDRESS_SPACE_SIZE) {
                while (cursor < count) {
                    into[cursor++] = UNMAPPED;
                }
                break;
            }
            int current = (int) currentLong;
            int physical = translate(loader, current, addressSpace);
            if (physical == UNMAPPED) {
                into[cursor++] = UNMAPPED;
                continue;
            }
            if (isMmioRangeAddress(loader, physical)) {
                if ((physical & 3) == 0 && count - cursor >= 4
                        && loader.getDeviceSpace().isMmioAddress(physical)) {
                    int word = loader.getDeviceSpace().readMmio(physical);
                    for (int i = 0; i < 4; i++) {
                        into[cursor + i] = (word >>> (8 * i)) & 0xFF;
                    }
                    cursor += 4;
                } else {
                    into[cursor++] = UNMAPPED;
                }
                continue;
            }
            int virtualPageRemaining = Mmu.PAGE_SIZE
                    - (current & Mmu.OFFSET_MASK);
            int physicalPageRemaining = Mmu.PAGE_SIZE
                    - (physical & Mmu.OFFSET_MASK);
            int run = Math.min(count - cursor,
                    Math.min(virtualPageRemaining, physicalPageRemaining));
            for (int i = 0; i < run; i++) {
                into[cursor + i] = readPhysicalByte(loader, physical + i);
            }
            cursor += run;
        }
    }

    private static int readPhysicalByte(Loader loader, int physical) {
        if (isMmioRangeAddress(loader, physical)) {
            return UNMAPPED;
        }
        return inRam(loader, physical, 1)
                ? loader.getMemory().readByte(physical) & 0xFF : UNMAPPED;
    }

    private static int readPhysicalWord(PhysicalMemory memory, int address) {
        if (!inRamStatic(memory, address, 4)) {
            return 0;
        }
        return memory.readWord(address);
    }

    private static boolean isMmioRangeAddress(Loader loader, int address) {
        return loader.getDeviceSpace().isMmioRangeAddress(address);
    }

    private static boolean inRam(Loader loader, int address, int length) {
        return inRamStatic(loader.getMemory(), address, length);
    }

    private static boolean inRamStatic(PhysicalMemory memory, int address,
            int length) {
        if (address < 0 || length < 0) {
            return false;
        }
        return address <= memory.size() - length;
    }

    private static void appendHex8(StringBuilder target, int value) {
        for (int shift = 28; shift >= 0; shift -= 4) {
            target.append(HEX[(value >>> shift) & 0xF]);
        }
    }
}
