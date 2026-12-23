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

import pub.source.sysomat.machine.MemoryRangeException;

/**
 * Raised when an MMIO access violates the device-bus rules, in
 * particular a byte access or an unaligned word access to a device
 * register. This is distinct from an address outside the available
 * physical resources: the paging bus must preserve this type so the CPU
 * reports the access as #GP rather than as a paging-infrastructure #DF.
 */
public class MmioAccessException extends MemoryRangeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception for an illegal device access.
     *
     * @param address start address of the failed access
     * @param length  number of bytes the access wanted to touch
     */
    public MmioAccessException(int address, int length) {
        super("illegal MMIO access (aligned 32-bit accesses only): address="
                + address + " length=" + length, address, length);
    }
}
