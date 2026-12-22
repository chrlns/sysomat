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
 * The device registry of the machine: it resolves I/O ports and
 * memory-mapped addresses to device registers (AGENTS.md section 4.5).
 *
 * <p>Port and MMIO ranges of two devices must not overlap. Access to an
 * unknown port reads as zero and is ignored on write; an MMIO address
 * outside every device range is not a device access at all (the
 * {@link DeviceBus} then serves it from RAM or reports a range error).</p>
 */
public class DeviceSpace {

    private final List<Device> devices = new ArrayList<>();

    /**
     * Creates an empty device registry.
     */
    public DeviceSpace() {
    }

    /**
     * Registers a device.
     *
     * @param device the device, not {@code null}
     * @throws IllegalArgumentException if the device is {@code null} or
     *             its port or MMIO range overlaps an existing device
     */
    public void addDevice(Device device) {
        if (device == null) {
            throw new IllegalArgumentException("device must not be null");
        }
        for (Device existing : devices) {
            if (rangesOverlap(existing, device)) {
                throw new IllegalArgumentException("device at port 0x"
                        + Integer.toHexString(device.getPortBase())
                        + " overlaps an existing device");
            }
        }
        devices.add(device);
    }

    /**
     * The registered devices.
     *
     * @return an unmodifiable view of the registered devices, in
     *         registration order
     */
    public List<Device> getDevices() {
        return Collections.unmodifiableList(devices);
    }

    /**
     * Reads one I/O port. Unknown ports read as zero.
     *
     * @param port the port address
     * @return the 32-bit register value
     */
    public int readPort(int port) {
        int index = indexOfPort(port);
        return index < 0 ? 0 : devices.get(index).readRegister(
                port - devices.get(index).getPortBase());
    }

    /**
     * Writes one I/O port. Writes to unknown ports are ignored.
     *
     * @param port  the port address
     * @param value the 32-bit value
     */
    public void writePort(int port, int value) {
        int index = indexOfPort(port);
        if (index >= 0) {
            devices.get(index).writeRegister(
                    port - devices.get(index).getPortBase(), value);
        }
    }

    /**
     * Reads one memory-mapped register.
     *
     * @param address the MMIO address, 4-byte aligned and inside a
     *            device range
     * @return the 32-bit register value
     * @throws IllegalArgumentException if the address is unaligned or
     *             outside every device range
     */
    public int readMmio(int address) {
        int index = indexOfMmio(address);
        if (index < 0) {
            throw new IllegalArgumentException("no device at MMIO address 0x"
                    + Integer.toHexString(address));
        }
        return devices.get(index).readRegister(mmioRegisterOffset(devices.get(index), address));
    }

    /**
     * Writes one memory-mapped register.
     *
     * @param address the MMIO address, 4-byte aligned and inside a
     *            device range
     * @param value   the 32-bit value
     * @throws IllegalArgumentException if the address is unaligned or
     *             outside every device range
     */
    public void writeMmio(int address, int value) {
        int index = indexOfMmio(address);
        if (index < 0) {
            throw new IllegalArgumentException("no device at MMIO address 0x"
                    + Integer.toHexString(address));
        }
        devices.get(index).writeRegister(mmioRegisterOffset(devices.get(index), address), value);
    }

    /**
     * Tests whether an aligned address can be routed to a device
     * register. Use {@link #isMmioRangeAddress(int)} for an
     * alignment-independent range test.
     *
     * @param address an address
     * @return true when the address is aligned and lies inside the MMIO
     *         range of a device
     */
    public boolean isMmioAddress(int address) {
        return indexOfMmio(address) >= 0;
    }

    /**
     * Tests whether an address lies inside any device MMIO range,
     * regardless of alignment. This is the range test for rejecting
     * illegal byte and unaligned word accesses before they reach RAM.
     *
     * @param address an address
     * @return true when the address lies inside a device MMIO range
     */
    public boolean isMmioRangeAddress(int address) {
        for (Device device : devices) {
            long offset = (long) address - device.getMmioBase();
            if (offset >= 0 && offset < (long) device.getRegisterCount() * 4) {
                return true;
            }
        }
        return false;
    }

    private int indexOfPort(int port) {
        for (int i = 0; i < devices.size(); i++) {
            Device device = devices.get(i);
            int offset = port - device.getPortBase();
            if (offset >= 0 && offset < device.getRegisterCount()) {
                return i;
            }
        }
        return -1;
    }

    private int indexOfMmio(int address) {
        if ((address & 0x3) != 0) {
            return -1;
        }
        for (int i = 0; i < devices.size(); i++) {
            Device device = devices.get(i);
            int offset = address - device.getMmioBase();
            if (offset >= 0 && offset < device.getRegisterCount() * 4) {
                return i;
            }
        }
        return -1;
    }

    private static int mmioRegisterOffset(Device device, int address) {
        return (address - device.getMmioBase()) >>> 2;
    }

    private static boolean rangesOverlap(Device a, Device b) {
        return portsOverlap(a, b) || mmioOverlap(a, b);
    }

    private static boolean portsOverlap(Device a, Device b) {
        return a.getPortBase() < b.getPortBase() + b.getRegisterCount()
                && b.getPortBase() < a.getPortBase() + a.getRegisterCount();
    }

    private static boolean mmioOverlap(Device a, Device b) {
        int aBase = a.getMmioBase();
        int bBase = b.getMmioBase();
        int aEnd = aBase + a.getRegisterCount() * 4;
        int bEnd = bBase + b.getRegisterCount() * 4;
        // Integer overflow at the top of the address space would hide an
        // overlap, so compare the spans as unsigned 64-bit values.
        return Integer.compareUnsigned(aBase, bEnd) < 0
                && Integer.compareUnsigned(bBase, aEnd) < 0;
    }
}