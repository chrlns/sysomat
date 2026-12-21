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
package pub.source.sysomat.kernel;

/**
 * Lets a SysC {@code page_victim} function choose the page a full frame
 * pool evicts (AGENTS.md section 3.3, task T6.6). The selector runs the
 * guest function through the {@link UpcallGateway}, validates its
 * answer — a candidate index, 0 to n-1 — and turns any failure into a
 * {@link VictimSelectorException}; the {@link PageFaultHandler} then
 * falls back to its own FIFO order and reports the reason.
 *
 * <p>The guest function's address is set once the kernel module is
 * loaded ({@link #setFunctionAddress}); until then the selection
 * fails, which the handler treats like any other selector failure.</p>
 */
public class GuestVictimSelector implements VictimSelector {

    private final UpcallGateway gateway;
    private int functionAddress = -1;

    /**
     * Creates the selector that delegates to a guest {@code
     * page_victim} function through the upcall gateway.
     *
     * @param gateway        the kernel side of the upcall, not
     *                       {@code null}
     * @param functionAddress the guest {@code page_victim} address, or
     *                       {@code -1} until the module is loaded
     * @throws IllegalArgumentException if the gateway is {@code null}
     */
    public GuestVictimSelector(UpcallGateway gateway, int functionAddress) {
        if (gateway == null) {
            throw new IllegalArgumentException("gateway must not be null");
        }
        this.gateway = gateway;
        this.functionAddress = functionAddress;
    }

    /**
     * Sets the guest function's address (after loading the kernel
     * module).
     *
     * @param functionAddress the address, or {@code -1} to disable the
     *        guest selection again
     */
    public void setFunctionAddress(int functionAddress) {
        this.functionAddress = functionAddress;
    }

    /**
     * Returns the guest function address, or {@code -1} when no function is
     * installed. Session snapshots use this to reattach the selector.
     *
     * @return the guest function address
     */
    public int getFunctionAddress() {
        return functionAddress;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Throws a {@link VictimSelectorException} when no guest
     * function is installed, the upcall fails or the returned index is
     * out of range; the {@link PageFaultHandler} then falls back to
     * its own order.
     */
    @Override
    public int select(int n, int[] page, int[] loadedAt, int[] lastAccess,
            int[] accessed) throws VictimSelectorException {
        // Kernel-module addresses live above 0x80000000 and are
        // negative ints, so only -1 means "no function installed".
        if (functionAddress == -1) {
            throw new VictimSelectorException(
                    "no page_victim function installed");
        }
        int index;
        try {
            index = gateway.pageVictim(functionAddress, page, loadedAt,
                    lastAccess, accessed);
        } catch (UpcallFailedException e) {
            throw new VictimSelectorException(
                    "page_victim upcall failed: " + e.getReason()
                            + (e.getVector() >= 0
                                    ? " (vector " + e.getVector() + ")"
                                    : ""));
        }
        if (index < 0 || index >= n) {
            throw new VictimSelectorException(
                    "invalid page_victim result: " + index);
        }
        return index;
    }
}