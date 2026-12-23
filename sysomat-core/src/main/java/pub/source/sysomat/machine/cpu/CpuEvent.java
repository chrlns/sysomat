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
 * A state-relevant step of the machine, reported to {@link CpuListener}s
 * with the changed values (old/new), never as a state copy (AGENTS.md
 * section 6).
 */
public interface CpuEvent {

    /** The kind of state change. */
    enum Kind {
        /** A register changed. */
        REGISTER_WRITE,
        /** A data memory operand was read. */
        MEMORY_READ,
        /** A data memory operand was written. */
        MEMORY_WRITE,
        /** The CPU execution state changed. */
        STATE_CHANGE,
        /** Delivery of an exception vector (0-31) was attempted. */
        EXCEPTION_DELIVERY
    }

    /**
     * The kind of this event.
     *
     * @return the kind of this event
     */
    Kind getKind();

    /**
     * A stable one-line description used by golden tests and the event
     * list in the UI.
     *
     * @return the description
     */
    String describe();
}