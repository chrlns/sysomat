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
 * Double fault (#DF, vector 8): the delivery of an exception or
 * interrupt failed, for example because the trap frame could not be
 * built on an unmapped stack. On the Teneon T386-SX this vector also
 * reports a paging-infrastructure failure: an unreadable PDE/PTE, an
 * unreadable CR3/table pointer, or a present mapping whose target does not
 * exist. The error code is always 0 (AGENTS.md section 4.3,
 * {@code docs/ISA.md} section 5). A failed #DF delivery leaves the
 * machine crashed.
 */
public class DoubleFaultException extends CpuFaultException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the fault.
     *
     * @param reason a human readable cause
     */
    public DoubleFaultException(String reason) {
        super(8, reason);
    }

    /**
     * Creates the fault and retains the lower-level cause for
     * diagnostics.
     *
     * @param reason a human readable cause
     * @param cause  the lower-level failure, never {@code null}
     */
    public DoubleFaultException(String reason, Throwable cause) {
        super(8, reason, cause);
    }

    /**
     * The error code pushed into the trap frame for this fault.
     *
     * @return always 0 for #DF
     */
    @Override
    public int getErrorCode() {
        return 0;
    }
}
