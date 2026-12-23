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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The simulated physical RAM: a flat byte array with 32-bit little-endian
 * word access, configurable size and access listeners. The default size is
 * 64 MiB, the maximum 256 MiB (AGENTS.md section 4.4).
 *
 * <p>This class implements {@link MemoryBus} directly. Once the MMU exists,
 * the CPU will talk to a paged bus that sits in front of an instance of
 * this class; with {@code cr0.PG = 0} the MMU forwards accesses unchanged.
 * Word access may be unaligned, like on real x86 hardware.</p>
 */
public class PhysicalMemory implements MemoryBus {

    /** Default physical memory size: 64 MiB. */
    public static final int DEFAULT_SIZE = 64 * 1024 * 1024;

    /** Maximum physical memory size: 256 MiB. */
    public static final int MAX_SIZE = 256 * 1024 * 1024;

    private final int size;
    private final byte[] ram;
    private final List<MemoryAccessListener> listeners = new ArrayList<>();

    /**
     * Creates memory with the default size of 64 MiB.
     */
    public PhysicalMemory() {
        this(DEFAULT_SIZE);
    }

    /**
     * Creates memory with the given size.
     *
     * @param size size in bytes, at least 1 and at most {@link #MAX_SIZE}
     * @throws IllegalArgumentException if the size is out of range
     */
    public PhysicalMemory(int size) {
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException(
                    "physical memory size must be within 1.." + MAX_SIZE + ", was " + size);
        }
        this.size = size;
        this.ram = new byte[size];
    }

    /**
     * Returns the size of the physical memory in bytes.
     *
     * @return the size of the physical memory in bytes
     */
    public int size() {
        return size;
    }

    /**
     * Reads one byte and notifies all registered listeners after the
     * access has been carried out.
     *
     * @param address byte address
     * @return the byte, zero-extended to 0..255
     * @throws MemoryRangeException if the address is outside the bus
     */
    @Override
    public int readByte(int address) {
        checkRange(address, 1);
        int value = ram[address] & 0xFF;
        fire(new MemoryAccessEvent(MemoryAccessEvent.Kind.READ, address, 1, value, value));
        return value;
    }

    /**
     * Reads one 32-bit word, little endian, and notifies all registered
     * listeners after the access has been carried out. Unaligned addresses
     * are allowed, like on real x86 hardware.
     *
     * @param address address of the first (least significant) byte
     * @return the 32-bit value
     * @throws MemoryRangeException if any of the four bytes is outside
     *         the bus
     */
    @Override
    public int readWord(int address) {
        checkRange(address, 4);
        int value = (ram[address] & 0xFF)
                | (ram[address + 1] & 0xFF) << 8
                | (ram[address + 2] & 0xFF) << 16
                | (ram[address + 3] & 0xFF) << 24;
        fire(new MemoryAccessEvent(MemoryAccessEvent.Kind.READ, address, 4, value, value));
        return value;
    }

    /**
     * Writes one byte and notifies all registered listeners after the
     * access has been carried out.
     *
     * @param address byte address
     * @param value   value, only the low 8 bits are stored
     * @throws MemoryRangeException if the address is outside the bus
     */
    @Override
    public void writeByte(int address, int value) {
        checkRange(address, 1);
        int oldValue = ram[address] & 0xFF;
        ram[address] = (byte) value;
        fire(new MemoryAccessEvent(MemoryAccessEvent.Kind.WRITE, address, 1, oldValue, value & 0xFF));
    }

    /**
     * Writes one 32-bit word, little endian, and notifies all registered
     * listeners after the access has been carried out. Unaligned addresses
     * are allowed. The write is atomic: a range violation leaves memory
     * unchanged.
     *
     * @param address address of the first (least significant) byte
     * @param value   the 32-bit value
     * @throws MemoryRangeException if any of the four bytes is outside
     *         the bus
     */
    @Override
    public void writeWord(int address, int value) {
        checkRange(address, 4);
        int oldValue = readWordUnchecked(address);
        ram[address] = (byte) value;
        ram[address + 1] = (byte) (value >>> 8);
        ram[address + 2] = (byte) (value >>> 16);
        ram[address + 3] = (byte) (value >>> 24);
        fire(new MemoryAccessEvent(MemoryAccessEvent.Kind.WRITE, address, 4, oldValue, value));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This check only validates the range and does not emit an event.</p>
     */
    @Override
    public void checkAccess(int address, int length, boolean write) {
        if (length < 1) {
            throw new IllegalArgumentException("length must be at least 1");
        }
        checkRange(address, length);
    }

    /**
     * Clears the whole memory. The size and the registered listeners are
     * kept.
     */
    public void reset() {
        Arrays.fill(ram, (byte) 0);
    }

    /**
     * Returns a copy of the whole RAM image, as needed for the machine
     * snapshots of task T5.4.
     *
     * @return a copy of the whole RAM image
     */
    public byte[] dump() {
        return ram.clone();
    }

    /**
     * Overwrites the RAM from a complete image (snapshot restore).
     *
     * @param image exactly {@link #size()} bytes
     * @throws IllegalArgumentException if the image has the wrong length
     */
    public void load(byte[] image) {
        if (image == null || image.length != ram.length) {
            throw new IllegalArgumentException(
                    "memory image must have exactly " + ram.length + " bytes");
        }
        System.arraycopy(image, 0, ram, 0, ram.length);
    }

    /**
     * Registers an access listener. The same listener instance may only be
     * registered once.
     *
     * @param listener the listener to add
     * @throws IllegalArgumentException if the listener is already registered
     */
    public void addListener(MemoryAccessListener listener) {
        if (listeners.contains(listener)) {
            throw new IllegalArgumentException("listener already registered");
        }
        listeners.add(listener);
    }

    /**
     * Removes a previously registered access listener.
     *
     * @param listener the listener to remove
     * @throws IllegalArgumentException if the listener is not registered
     */
    public void removeListener(MemoryAccessListener listener) {
        if (!listeners.remove(listener)) {
            throw new IllegalArgumentException("listener not registered");
        }
    }

    private int readWordUnchecked(int address) {
        return (ram[address] & 0xFF)
                | (ram[address + 1] & 0xFF) << 8
                | (ram[address + 2] & 0xFF) << 16
                | (ram[address + 3] & 0xFF) << 24;
    }

    private void checkRange(int address, int length) {
        long end = (long) address + length;
        if (address < 0 || end > size) {
            throw new MemoryRangeException(address, length);
        }
    }

    private void fire(MemoryAccessEvent event) {
        for (MemoryAccessListener listener : listeners) {
            listener.onMemoryAccess(event);
        }
    }
}