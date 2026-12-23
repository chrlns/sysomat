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

import pub.source.sysomat.machine.MemoryBus;

/**
 * A memory bus that serves device registers from their MMIO ranges and
 * everything else from the backing memory (AGENTS.md sections 4.4 and
 * 4.5). This is what makes memory-mapped I/O work for ordinary loads and
 * stores, including ring-3 code that only reaches the console through
 * MMIO.
 *
 * <p>Device accesses are 32-bit and aligned (AGENTS.md section 4.5):
 * byte accesses and unaligned word accesses inside a device range raise
 * a {@link MmioAccessException} instead of touching a register.</p>
 */
public class DeviceBus implements MemoryBus {

    private final MemoryBus backing;
    private final DeviceSpace deviceSpace;

    /**
     * Creates a bus that serves device registers from their MMIO ranges
     * and all other addresses from the backing memory.
     *
     * @param backing     the memory served for all non-device addresses;
     *                    never {@code null}
     * @param deviceSpace the device registry; never {@code null}
     */
    public DeviceBus(MemoryBus backing, DeviceSpace deviceSpace) {
        if (backing == null) {
            throw new IllegalArgumentException("backing memory must not be null");
        }
        if (deviceSpace == null) {
            throw new IllegalArgumentException("device space must not be null");
        }
        this.backing = backing;
        this.deviceSpace = deviceSpace;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Byte reads inside a device MMIO range raise a {@link
     * MmioAccessException}: device registers are 32-bit only.
     */
    @Override
    public int readByte(int address) {
        if (deviceSpace.isMmioRangeAddress(address)) {
            throw new MmioAccessException(address, 1);
        }
        return backing.readByte(address);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Word reads inside a device MMIO range are served from the
     * addressed device register.
     */
    @Override
    public int readWord(int address) {
        if (deviceSpace.isMmioRangeAddress(address)) {
            if ((address & 0x3) != 0) {
                throw new MmioAccessException(address, 4);
            }
            return deviceSpace.readMmio(address);
        }
        return backing.readWord(address);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Byte writes inside a device MMIO range raise a {@link
     * MmioAccessException}: device registers are 32-bit only.
     */
    @Override
    public void writeByte(int address, int value) {
        if (deviceSpace.isMmioRangeAddress(address)) {
            throw new MmioAccessException(address, 1);
        }
        backing.writeByte(address, value);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Word writes inside a device MMIO range are served to the
     * addressed device register.
     */
    @Override
    public void writeWord(int address, int value) {
        if (deviceSpace.isMmioRangeAddress(address)) {
            if ((address & 0x3) != 0) {
                throw new MmioAccessException(address, 4);
            }
            deviceSpace.writeMmio(address, value);
            return;
        }
        backing.writeWord(address, value);
    }

    /**
     * {@inheritDoc}
     *
     * <p>MMIO ranges accept only aligned 32-bit accesses. The check does
     * not read or write a device register.</p>
     */
    @Override
    public void checkAccess(int address, int length, boolean write) {
        if (length < 1) {
            throw new IllegalArgumentException("length must be at least 1");
        }
        if (deviceSpace.isMmioRangeAddress(address)) {
            if (length != 4 || (address & 0x3) != 0
                    || !deviceSpace.isMmioAddress(address)) {
                throw new MmioAccessException(address, length);
            }
            return;
        }
        backing.checkAccess(address, length, write);
    }
}