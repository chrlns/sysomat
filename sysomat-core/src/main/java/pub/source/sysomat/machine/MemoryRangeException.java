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
 * Raised for a physical memory or bus-range access failure. The access
 * leaves the memory unchanged. Subclasses distinguish specific bus rules,
 * such as illegal MMIO width or alignment, from an address outside RAM.
 */
public class MemoryRangeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Start address of the failed access. */
    private final int address;

    /** Number of bytes the failed access wanted to touch. */
    private final int length;

    /**
     * Creates the exception for a memory access that reaches outside the
     * physical memory; the access itself leaves memory unchanged.
     *
     * @param address start address of the failed access
     * @param length  number of bytes the access wanted to touch
     */
    public MemoryRangeException(int address, int length) {
        this("memory access outside physical memory: address=" + address
                + " length=" + length, address, length);
    }

    /**
     * Creates a range exception with a more specific message for a
     * subclass, such as an MMIO rule violation.
     *
     * @param message a human readable cause
     * @param address start address of the failed access
     * @param length  number of bytes the access wanted to touch
     */
    protected MemoryRangeException(String message, int address, int length) {
        super(message);
        this.address = address;
        this.length = length;
    }

    /**
     * Returns the start address of the failed access.
     *
     * @return the start address of the failed access
     */
    public int getAddress() {
        return address;
    }

    /**
     * Returns the number of bytes the failed access wanted to touch.
     *
     * @return the number of bytes the access wanted to touch
     */
    public int getLength() {
        return length;
    }
}