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
 * Reports that the machine attempts to deliver an exception vector
 * (vectors 0-31, AGENTS.md section 4.3). The event is emitted when the
 * delivery starts, before the trap frame is built, so a failed delivery
 * and the resulting double-fault cascade are distinguishable in the
 * event log: the original vector's event is followed by the
 * {@code #DF} vector's event instead of by trap-frame writes.
 *
 * <p>Device interrupts (vectors 32-47) and software interrupts through
 * {@code int n} with n >= 32 do not produce this event; the logical
 * timestamp is assigned by the event log when it records the event.
 */
public class ExceptionDeliveryEvent implements CpuEvent {

    private final int vector;
    private final int errorCode;
    private final int returnEip;

    /**
     * Creates the event.
     *
     * @param vector the delivered exception vector (0-31)
     * @param errorCode the error code, or {@code -1} when the vector
     *            carries none (vectors other than 8, 13 and 14)
     * @param returnEip the faulting instruction address for exceptions,
     *            or the return address for {@code int n}
     */
    public ExceptionDeliveryEvent(int vector, int errorCode, int returnEip) {
        this.vector = vector;
        this.errorCode = errorCode;
        this.returnEip = returnEip;
    }

    /**
     * The kind of this event: {@link Kind#EXCEPTION_DELIVERY}.
     *
     * @return the kind of this event
     */
    @Override
    public Kind getKind() {
        return Kind.EXCEPTION_DELIVERY;
    }

    /**
     * The delivered exception vector.
     *
     * @return the vector, 0-31
     */
    public int getVector() {
        return vector;
    }

    /**
     * The error code pushed with the trap frame.
     *
     * @return the error code, or {@code -1} when the vector carries
     *         none
     */
    public int getErrorCode() {
        return errorCode;
    }

    /**
     * Whether this vector carries an error code in the trap frame.
     *
     * @return true for vectors 8, 13 and 14
     */
    public boolean hasErrorCode() {
        return errorCode >= 0;
    }

    /**
     * The address the delivered handler returns to: the faulting
     * instruction for precise exceptions, the following instruction
     * for {@code int n}.
     *
     * @return the return EIP of the delivery
     */
    public int getReturnEip() {
        return returnEip;
    }

    /**
     * A stable one-line description of this event, used by golden tests
     * and the event list in the UI. Vectors without an error code are
     * described with {@code error=none}.
     *
     * @return the description
     */
    @Override
    public String describe() {
        String error = hasErrorCode() ? String.format("%08X", errorCode)
                : "none";
        return String.format("exception vector=%d error=%s returnEIP=%08X",
                vector, error, returnEip);
    }
}
