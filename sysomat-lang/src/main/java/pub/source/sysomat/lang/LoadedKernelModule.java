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
package pub.source.sysomat.lang;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One isolated kernel-module installation owned by a {@link Loader}.
 *
 * <p>The handle keeps the original link-time image and the delta applied at
 * installation time. It therefore resolves entry points without confusing
 * them with addresses in another installation. Virtual pages and frame
 * addresses are parallel lists in ascending virtual-page order; frame
 * addresses are physical byte addresses, not frame numbers.</p>
 */
public final class LoadedKernelModule {

    private final long id;
    private final Program image;
    private final int loadDelta;
    private final int baseAddress;
    private final int endAddress;
    private final List<Integer> virtualPages;
    private final List<Integer> frameAddresses;

    LoadedKernelModule(long id, Program image, int loadDelta,
            int baseAddress, int endAddress, List<Integer> virtualPages,
            List<Integer> frameAddresses) {
        if (image == null || virtualPages == null || frameAddresses == null
                || virtualPages.size() != frameAddresses.size()) {
            throw new IllegalArgumentException("invalid kernel module handle");
        }
        this.id = id;
        this.image = image;
        this.loadDelta = loadDelta;
        this.baseAddress = baseAddress;
        this.endAddress = endAddress;
        this.virtualPages = Collections.unmodifiableList(
                new ArrayList<>(virtualPages));
        this.frameAddresses = Collections.unmodifiableList(
                new ArrayList<>(frameAddresses));
    }

    /**
     * Returns the loader-local installation identifier.
     *
     * @return the loader-local installation identifier
     */
    public long getId() {
        return id;
    }

    /**
     * Returns the original link-time image, including its relocation metadata.
     *
     * @return the immutable original program image
     */
    public Program getImage() {
        return image;
    }

    /**
     * Returns the signed delta added to absolute addresses at installation.
     *
     * @return the signed installation delta
     */
    public int getLoadDelta() {
        return loadDelta;
    }

    /**
     * Returns the first virtual address reserved by this installation.
     *
     * @return the first reserved virtual address
     */
    public int getBaseAddress() {
        return baseAddress;
    }

    /**
     * Returns the exclusive end of the reserved virtual address range.
     *
     * @return the exclusive end of the reserved virtual address range
     */
    public int getEndAddress() {
        return endAddress;
    }

    /**
     * Returns the mapped virtual page base addresses in ascending order.
     *
     * @return the mapped virtual page base addresses in ascending order
     */
    public List<Integer> getVirtualPages() {
        return virtualPages;
    }

    /**
     * Returns the physical frame addresses in virtual-page order.
     *
     * @return the physical frame addresses parallel to {@link #getVirtualPages()}
     */
    public List<Integer> getFrameAddresses() {
        return frameAddresses;
    }

    /**
     * Resolves a symbol in this installation's address space.
     *
     * @param name the symbol name in the original image
     * @return the relocated address, or the unchanged value of a numeric constant
     * @throws IllegalArgumentException if the symbol does not exist or uses
     *         unsupported address algebra
     */
    public int getSymbolAddress(String name) {
        return image.relocateSymbol(name, loadDelta);
    }

    /**
     * Checks whether an address belongs to the reserved installation range.
     *
     * @param address the virtual address to check
     * @return whether the address is inside the range
     */
    public boolean contains(int address) {
        long value = address & 0xFFFFFFFFL;
        return value >= (baseAddress & 0xFFFFFFFFL)
                && value < (endAddress & 0xFFFFFFFFL);
    }
}
