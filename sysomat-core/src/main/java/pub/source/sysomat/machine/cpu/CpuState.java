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
 * Execution states of the simulated CPU (AGENTS.md task T1.5).
 */
public enum CpuState {

    /** The CPU executes instructions. */
    RUNNING,

    /** The CPU waits, for example in {@code hlt} with interrupts enabled. */
    WAITING,

    /** The CPU stopped, for example in {@code hlt} with interrupts disabled. */
    STOPPED,

    /** The CPU is paused by the user; execution is suspended but can resume. */
    PAUSED,

    /**
     * The machine reached an undefined state after a failed exception
     * delivery; only a reset brings it back.
     */
    CRASHED
}