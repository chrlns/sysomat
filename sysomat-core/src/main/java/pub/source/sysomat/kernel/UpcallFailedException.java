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
 * A guest upcall (AGENTS.md section 3.3, task T6.6) did not produce a
 * usable result. The kernel-side upcall runner throws it; the caller —
 * a {@link GuestScheduler} or a {@link GuestVictimSelector} — decides
 * the Java fallback strategy and reports the reason as an event.
 *
 * <p>The exception carries the typed reason only; the interrupted
 * machine state is fully restored by the runner before the exception
 * leaves, so a fallback decision runs on an untouched machine.</p>
 */
public class UpcallFailedException extends RuntimeException {

    /** Why the upcall produced no result. */
    public enum Reason {
        /** The guest function raised an exception (masked vector). */
        GUEST_EXCEPTION,
        /** The instruction budget ran out before the function returned. */
        BUDGET_EXCEEDED,
        /** The machine crashed or stopped during the upcall. */
        MACHINE_STOPPED,
        /** The exception vectors could not be masked for the upcall. */
        MASKING_FAILED,
        /** No upcall scratch page is set for the argument arrays. */
        NO_SCRATCH,
        /** The argument arrays do not fit the scratch page. */
        STACK_SPACE,
        /** The interrupted kernel stack could not be translated. */
        KERNEL_STACK,
        /** A nested upcall was attempted while one was already active. */
        RE_ENTRANT
    }

    /** Serial version identifier for serialization. */
    private static final long serialVersionUID = 1L;

    /** The typed reason why the upcall produced no result. */
    private final Reason reason;
    /** The exception vector raised by the guest, or {@code -1} if none. */
    private final int vector;

    /**
     * Creates the exception without an exception vector.
     *
     * @param reason why the upcall failed, not {@code null}
     */
    public UpcallFailedException(Reason reason) {
        this(reason, -1);
    }

    /**
     * Creates the exception, naming the vector when the guest raised
     * an exception.
     *
     * @param reason why the upcall failed, not {@code null}
     * @param vector the exception vector the guest raised, or {@code -1}
     */
    public UpcallFailedException(Reason reason, int vector) {
        super("upcall failed: " + reason
                + (vector >= 0 ? " (vector " + vector + ")" : ""));
        this.reason = reason;
        this.vector = vector;
    }

    /**
     * Returns why the upcall produced no result.
     *
     * @return why the upcall failed
     */
    public Reason getReason() {
        return reason;
    }

    /**
     * Returns the vector of the exception the guest raised.
     *
     * @return the exception vector the guest raised, or {@code -1}
     */
    public int getVector() {
        return vector;
    }
}