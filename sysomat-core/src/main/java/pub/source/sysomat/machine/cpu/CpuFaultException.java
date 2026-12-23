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
 * Base class of the typed exceptions the interpreter raises for CPU
 * exceptions (#DE, #UD, #GP, #PF, ...). Until the IDT exists (task
 * T2.1) these propagate out of {@code step()}; afterwards the interrupt
 * machinery delivers them and turns undeliverable faults into #DF.
 *
 * <p>Faults are precise: they are raised before any partial change of the
 * machine, so {@code eip} still points at the faulting instruction.</p>
 */
public class CpuFaultException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The exception vector number associated with this fault. */
    private final int vector;

    /**
     * Creates the fault for an exception vector.
     *
     * @param vector  the exception vector (0 = #DE, 6 = #UD, 8 = #DF,
     *                13 = #GP, 14 = #PF)
     * @param message a human readable cause
     */
    public CpuFaultException(int vector, String message) {
        this(vector, message, null);
    }

    /**
     * Creates the fault with a lower-level cause for diagnostics.
     *
     * @param vector  the exception vector
     * @param message a human readable cause
     * @param cause   the lower-level failure, or {@code null}
     */
    protected CpuFaultException(int vector, String message, Throwable cause) {
        super("CPU exception #" + vector + ": " + message, cause);
        this.vector = vector;
    }

    /**
     * The exception vector number this fault was raised for.
     *
     * @return the exception vector number
     */
    public int getVector() {
        return vector;
    }

    /**
     * The error code pushed into the trap frame for this fault, or
     * {@code -1} when the fault has no error code. Only vectors 8, 13
     * and 14 carry error codes (AGENTS.md section 4.3).
     *
     * @return the error code, or {@code -1}
     */
    public int getErrorCode() {
        return -1;
    }
}