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
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.mmu.Mmu;

/**
 * Read-only memory access for the machine views (task T7.2). It
 * translates a virtual address to its physical address by walking the
 * page tables <em>without</em> side effects — unlike
 * {@link Mmu#translateAddress}, which updates the A/D bits and the TLB
 * and throws on absent pages. The views must observe the machine
 * without changing it, so this class only reads.
 *
 * <p>With paging disabled ({@code cr0.PG == 0}) the translation is the
 * identity (AGENTS.md section 4.4). An unmapped or swapped address
 * translates to {@link #UNMAPPED} and reads to {@code -1} instead of
 * throwing. Physical-address observation is also available; it bypasses
 * translation and therefore does not depend on the current address
 * space.</p>
 *
 * <p>Device registers are observed through {@code DeviceSpace}, never
 * through the guest {@code DeviceBus} access path. The current device
 * implementations have pure register reads. Aligned 32-bit MMIO words
 * are returned directly; byte and unaligned MMIO accesses are invalid
 * and are shown as unmapped. A batched read renders complete aligned
 * MMIO registers as little-endian bytes so the hexdump can display them,
 * without performing a guest memory access or changing device state.</p>
 *
 * <p>The class is headless.</p>
 */
public final class MemoryReader {

    /** Returned by {@link #translate} for an unmapped address. */
    public static final int UNMAPPED = -1;

    private static final long ADDRESS_SPACE_SIZE = 0x1_0000_0000L;

    /** The address space used by an observation or navigation request. */
    public enum AddressSpace {
        /** Translate through the current virtual address space. */
        VIRTUAL,
        /** Use the supplied address directly as a physical address. */
        PHYSICAL
    }

    private final Loader loader;

    /**
     * Creates a read-only memory accessor for the given machine.
     *
     * @param loader the machine to read, not {@code null}
     */
    public MemoryReader(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        this.loader = loader;
    }

    /**
     * Translates one virtual address to its physical address by a
     * side-effect-free page walk with the current {@code cr3}.
     *
     * @param virtualAddress the virtual address
     * @return the physical address, or {@link #UNMAPPED} if the walk
     *         finds no present entry or no readable backing
     */
    public int translate(int virtualAddress) {
        return translate(virtualAddress, AddressSpace.VIRTUAL);
    }

    /**
     * Translates an address in the selected address space. Virtual
     * addresses use the current page tables; physical addresses are
     * checked directly against RAM and the device registry. Device
     * ranges take precedence over RAM, as they do on the machine bus.
     *
     * @param address the virtual or physical address
     * @param addressSpace the address space of {@code address}
     * @return the physical address, including an MMIO register address,
     *         or {@link #UNMAPPED} if there is no readable backing
     */
    public int translate(int address, AddressSpace addressSpace) {
        requireAddressSpace(addressSpace);
        if (addressSpace == AddressSpace.PHYSICAL) {
            return translatePhysical(address);
        }
        Registers registers = loader.getRegisters();
        if ((registers.getCr0() & Registers.CR0_PG) == 0) {
            if (isMmioRangeAddress(address)) {
                return address;
            }
            return inRam(address, 1) ? address : UNMAPPED;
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
        if (isMmioRangeAddress(physical)) {
            return physical;
        }
        return inRam(physical, 1) ? physical : UNMAPPED;
    }

    private int translatePhysical(int address) {
        if (isMmioRangeAddress(address)) {
            return address;
        }
        return inRam(address, 1) ? address : UNMAPPED;
    }

    /**
     * Reads one byte at a virtual address.
     *
     * @param virtualAddress the virtual address
     * @return the byte as {@code 0..255}, or {@code -1} if the address
     *         is unmapped or is an invalid MMIO byte access
     */
    public int readByte(int virtualAddress) {
        return readByte(virtualAddress, AddressSpace.VIRTUAL);
    }

    /**
     * Reads one byte in the selected address space. MMIO registers are
     * 32-bit only, so a byte access to their range returns {@code -1}.
     *
     * @param address the virtual or physical address
     * @param addressSpace the address space of {@code address}
     * @return the byte as {@code 0..255}, or {@code -1} if it cannot be
     *         observed as a legal byte read
     */
    public int readByte(int address, AddressSpace addressSpace) {
        int physical = translate(address, addressSpace);
        return physical == UNMAPPED ? -1 : readPhysicalByte(physical);
    }

    /**
     * Reads one 32-bit word (little endian) at a virtual address.
     *
     * @param virtualAddress the virtual address
     * @return the word, or {@code 0} if any byte is unmapped or the
     *         access is not a valid aligned MMIO register read
     */
    public int readWord(int virtualAddress) {
        return readWord(virtualAddress, AddressSpace.VIRTUAL);
    }

    /**
     * Reads one 32-bit word in the selected address space. An aligned
     * MMIO register is read directly from {@code DeviceSpace}; unaligned
     * or partial MMIO accesses return {@code 0}.
     *
     * @param address the virtual or physical address
     * @param addressSpace the address space of {@code address}
     * @return the word, or {@code 0} if it cannot be observed
     */
    public int readWord(int address, AddressSpace addressSpace) {
        int physical = translate(address, addressSpace);
        if (physical == UNMAPPED) {
            return 0;
        }
        if (isMmioRangeAddress(physical)) {
            if ((physical & 3) != 0
                    || !loader.getDeviceSpace().isMmioAddress(physical)) {
                return 0;
            }
            return loader.getDeviceSpace().readMmio(physical);
        }
        int value = 0;
        long unsignedAddress = Integer.toUnsignedLong(address);
        for (int i = 0; i < 4; i++) {
            long current = unsignedAddress + i;
            if (current >= ADDRESS_SPACE_SIZE) {
                return 0;
            }
            int byteValue = readByte((int) current, addressSpace);
            if (byteValue < 0) {
                return 0;
            }
            value |= byteValue << (8 * i);
        }
        return value;
    }

    /**
     * Reads {@code count} bytes starting at a virtual address into
     * {@code into}, re-translating at virtual or physical page boundaries.
     * Unmapped bytes are stored as {@code -1}. Complete aligned MMIO
     * registers are rendered as their little-endian bytes; partial or
     * unaligned MMIO accesses are stored as {@code -1}. This is observation
     * formatting, not a guest bus access.
     *
     * @param virtualAddress the first virtual address
     * @param count          the number of bytes to read
     * @param into           the target array, at least {@code count}
     *                       entries long
     */
    public void readBytes(int virtualAddress, int count, int[] into) {
        readBytes(virtualAddress, count, into, AddressSpace.VIRTUAL);
    }

    /**
     * Reads {@code count} bytes in the selected address space. RAM reads
     * retain the page-wise fast path. MMIO reads use complete aligned
     * 32-bit registers and never call {@code DeviceBus} or device writes.
     *
     * @param address       the first virtual or physical address
     * @param count         the number of bytes to read
     * @param into          the target array, at least {@code count}
     *                      entries long
     * @param addressSpace  the address space of {@code address}
     */
    public void readBytes(int address, int count, int[] into,
            AddressSpace addressSpace) {
        requireAddressSpace(addressSpace);
        if (count < 0 || into == null || into.length < count) {
            throw new IllegalArgumentException("invalid read buffer");
        }
        long unsignedAddress = Integer.toUnsignedLong(address);
        int cursor = 0;
        while (cursor < count) {
            long currentLong = unsignedAddress + cursor;
            if (currentLong >= ADDRESS_SPACE_SIZE) {
                while (cursor < count) {
                    into[cursor++] = -1;
                }
                break;
            }
            int current = (int) currentLong;
            int physical = translate(current, addressSpace);
            if (physical == UNMAPPED) {
                into[cursor++] = -1;
                continue;
            }
            if (isMmioRangeAddress(physical)) {
                if ((physical & 3) == 0 && count - cursor >= 4
                        && loader.getDeviceSpace().isMmioAddress(physical)) {
                    int word = loader.getDeviceSpace().readMmio(physical);
                    for (int i = 0; i < 4; i++) {
                        into[cursor + i] = (word >>> (8 * i)) & 0xFF;
                    }
                    cursor += 4;
                } else {
                    into[cursor++] = -1;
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
                into[cursor + i] = readPhysicalByte(physical + i);
            }
            cursor += run;
        }
    }

    private int readPhysicalByte(int physical) {
        if (isMmioRangeAddress(physical)) {
            return -1;
        }
        return inRam(physical, 1)
                ? loader.getMemory().readByte(physical) & 0xFF : -1;
    }

    private boolean isMmioRangeAddress(int address) {
        return loader.getDeviceSpace().isMmioRangeAddress(address);
    }

    private static void requireAddressSpace(AddressSpace addressSpace) {
        if (addressSpace == null) {
            throw new IllegalArgumentException(
                    "addressSpace must not be null");
        }
    }

    private static int readPhysicalWord(PhysicalMemory memory, int address) {
        if (!inRamStatic(memory, address, 4)) {
            return 0;
        }
        return memory.readWord(address);
    }

    private static boolean inRamStatic(PhysicalMemory memory, int address,
            int length) {
        if (address < 0 || length < 0) {
            return false;
        }
        return address <= memory.size() - length;
    }

    private boolean inRam(int address, int length) {
        return inRamStatic(loader.getMemory(), address, length);
    }
}
