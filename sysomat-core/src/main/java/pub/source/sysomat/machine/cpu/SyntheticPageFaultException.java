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
package pub.source.sysomat.machine.cpu;

/**
 * Requests synthetic delivery of a page fault detected inside a Java
 * interrupt handler. The CPU restores the interrupted context before it
 * delivers the fault and retries the instruction that invoked the Java
 * handler. A present IDT entry still takes precedence over the supplied
 * Java handler, exactly as for a hardware-raised #PF.
 *
 * <p>This is a control-flow request, not a fault raised by the
 * interpreter itself. It lets the kernel use the ordinary exception
 * delivery path without inventing a guest instruction for a memory access
 * that the Java kernel performed on its behalf.</p>
 */
public final class SyntheticPageFaultException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient PageFaultException fault;
    private final transient InterruptHandler handler;

    /**
     * Creates the delivery request.
     *
     * @param fault the page fault to deliver, not {@code null}
     * @param handler the Java handler to use when no IDT entry is present,
     *                not {@code null}
     */
    public SyntheticPageFaultException(PageFaultException fault,
            InterruptHandler handler) {
        super(fault == null ? "missing page fault" : fault.getMessage());
        if (fault == null || handler == null) {
            throw new IllegalArgumentException("fault and handler must not be null");
        }
        this.fault = fault;
        this.handler = handler;
    }

    /**
     * The page fault to deliver.
     *
     * @return the fault, never {@code null}
     */
    public PageFaultException getFault() {
        return fault;
    }

    /**
     * The fallback Java handler for a delivery without an IDT entry.
     *
     * @return the handler, never {@code null}
     */
    public InterruptHandler getHandler() {
        return handler;
    }
}
