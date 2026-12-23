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
package pub.source.sysomat.machine;

/**
 * The only access path between the CPU and memory. The MMU (and later the
 * device area) is inserted into this bus; the CPU never sees raw RAM.
 *
 * <p>Addresses are unsigned 32-bit values passed as signed Java {@code int}.
 * Words are 32-bit and stored little endian. Byte values returned by
 * {@link #readByte(int)} are zero-extended to {@code int} (0..255); word
 * values are the full 32-bit pattern.</p>
 */
public interface MemoryBus {

    /**
     * Reads one byte.
     *
     * @param address byte address
     * @return the byte, zero-extended to 0..255
     * @throws MemoryRangeException if the address is outside the bus
     */
    int readByte(int address);

    /**
     * Reads one 32-bit word, little endian. Unaligned addresses are
     * allowed, like on real x86 hardware.
     *
     * @param address address of the first (least significant) byte
     * @return the 32-bit value
     * @throws MemoryRangeException if any of the four bytes is outside
     *         the bus
     */
    int readWord(int address);

    /**
     * Writes one byte.
     *
     * @param address byte address
     * @param value   value, only the low 8 bits are stored
     * @throws MemoryRangeException if the address is outside the bus
     */
    void writeByte(int address, int value);

    /**
     * Writes one 32-bit word, little endian. Unaligned addresses are
     * allowed. The write is atomic: a range violation leaves memory
     * unchanged.
     *
     * @param address address of the first (least significant) byte
     * @param value   the 32-bit value
     * @throws MemoryRangeException if any of the four bytes is outside
     *         the bus
     */
    void writeWord(int address, int value);

    /**
     * Checks whether an access can be carried out without performing the
     * data access itself or emitting data-access events. Implementations
     * use this to preserve atomicity when a multi-byte access is split
     * into several physical accesses. Address translation and its
     * documented page-table updates are separate from the data access.
     *
     * @param address start address of the access
     * @param length  number of bytes to check, at least 1
     * @param write   true for a write access, false for a read
     * @throws MemoryRangeException if the access is outside the available
     *             resources or violates a bus rule
     * @throws IllegalArgumentException if {@code length} is less than 1
     */
    void checkAccess(int address, int length, boolean write);
}