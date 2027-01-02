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
 * The contract every simulated processor fulfils, whatever its profile.
 * Teneon T386-SX (see AGENTS.md section 4) is the first implementation; a
 * faithful 80386 profile may follow as a second implementation without changes to
 * the rest of the system.
 */
public interface Cpu {

    /**
     * The register file of this CPU. The object is mutable and reflects
     * the live state; the UI and the kernel read it, the instruction
     * interpreter writes it.
     *
     * @return the register file, never {@code null}
     */
    Registers getRegisters();

    /**
     * The current execution state.
     *
     * @return the state, never {@code null}
     */
    CpuState getState();

    /**
     * Pauses the CPU execution. The CPU enters {@link CpuState#PAUSED}
     * and stops executing instructions until {@link #resume()} is called.
     * This is a user-controlled pause, not a machine state like
     * {@link CpuState#STOPPED} or {@link CpuState#WAITING}.
     *
     * <p>If the CPU is already paused, this method has no effect.
     * If the CPU is in a terminal state ({@link CpuState#STOPPED},
     * {@link CpuState#CRASHED}), this method has no effect.</p>
     */
    void pause();

    /**
     * Resumes a paused CPU. The CPU returns to {@link CpuState#RUNNING}
     * and continues executing instructions.
     *
     * <p>If the CPU is not paused, this method has no effect.</p>
     */
    void resume();

    /**
     * Executes exactly one instruction at {@code eip}, or one pending
     * interrupt delivery when the CPU runs with interrupts enabled
     * (AGENTS.md section 4.3). After {@code sti}, the following instruction
     * executes before a pending maskable interrupt is delivered. Instruction
     * fetch does not emit events; every state change is reported to the
     * registered {@link CpuListener}s with old and new values.
     *
     * <p>Faults are precise (AGENTS.md section 4.3): they are raised
     * before partial changes and leave {@code eip} pointing at the
     * faulting instruction; the machine then delivers the exception
     * through the IDT. A delivery without any handler cascades to the
     * double-fault vector and, when that fails too, into the
     * {@link CpuState#CRASHED} state.</p>
     *
     * <p>A {@link CpuState#CRASHED} CPU does nothing; a
     * {@link CpuState#WAITING} CPU only wakes up for a pending
     * interrupt.</p>
     */
    void step();

    /**
     * Resets the CPU to its power-on state: all registers zero, CPL 0,
     * state {@link CpuState#RUNNING}, logical time zero, no pending
     * interrupts and no STI interrupt shadow. Memory, breakpoints and
     * registered Java handlers are not touched here.
     */
    void reset();

    /**
     * Runs machine steps until {@code maxInstructions} have run, the CPU
     * reaches a terminal or waiting state, or {@code eip} reaches a
     * breakpoint (checked before the step). A step is one
     * {@link #step()} call: an instruction execution or an interrupt
     * delivery. The CPU stops when it is {@link CpuState#CRASHED} or
     * {@link CpuState#STOPPED}, or when it is {@link CpuState#WAITING}
     * with no pending interrupt.
     *
     * <p>This never blocks and never uses a thread of its own: the
     * caller decides how often and when to call it (AGENTS.md task
     * T1.5). A CPU that cannot progress makes no progress and returns
     * {@code 0}.</p>
     *
     * @param maxInstructions the maximum number of machine steps to
     *            execute, not negative
     * @return the number of machine steps executed in this call
     * @throws IllegalArgumentException if {@code maxInstructions} is
     *             negative
     */
    int run(int maxInstructions);

    /**
     * The logical time of this CPU in instruction ticks and idle cycles,
     * never wall-clock time (AGENTS.md section 4.7). Every executed
     * instruction advances it by one; {@link #idle()} adds idle cycles.
     *
     * @return the logical time, zero after {@link #reset()}
     */
    long getLogicalTime();

    /**
     * Advances the logical time by one idle cycle and lets the devices
     * tick once, so a waiting CPU does not stall the timer. The caller
     * uses this when the machine has no work to do, for example while
     * the CPU waits for an interrupt that has not arrived yet.
     */
    void idle();

    /**
     * Adds a breakpoint: {@link #run(int)} stops before executing the
     * instruction at {@code address}. Adding the same address twice has
     * no further effect. {@link #step()} ignores breakpoints.
     *
     * @param address the instruction address
     */
    void addBreakpoint(int address);

    /**
     * Removes a breakpoint.
     *
     * @param address the instruction address
     * @throws IllegalArgumentException if no breakpoint is set there
     */
    void removeBreakpoint(int address);

    /**
     * Registers an event listener. The same instance may only be
     * registered once.
     *
     * @param listener the listener to add
     * @throws IllegalArgumentException if already registered
     */
    void addCpuListener(CpuListener listener);

    /**
     * Removes a previously registered event listener.
     *
     * @param listener the listener to remove
     * @throws IllegalArgumentException if not registered
     */
    void removeCpuListener(CpuListener listener);

    /**
     * Registers a Java-side handler for a vector, used when the IDT
     * entry of the vector is not present (AGENTS.md section 3.3). The
     * machine builds the same trap frame for a Java handler as for a
     * guest handler; after the handler returns, the interrupted context
     * is restored from the (possibly edited) frame.
     *
     * @param vector  the vector, 0 to 255
     * @param dpl     the DPL a ring-3 {@code int} needs to reach the
     *            handler, 0 or 3
     * @param handler the handler, not {@code null}
     * @throws IllegalArgumentException if the vector is out of range,
     *             the DPL is neither 0 nor 3, the handler is
     *             {@code null}, or a handler is already registered for
     *             the vector
     */
    void registerInterruptHandler(int vector, int dpl, InterruptHandler handler);

    /**
     * Removes a Java handler registration.
     *
     * @param vector the vector
     * @throws IllegalArgumentException if no handler is registered there
     */
    void unregisterInterruptHandler(int vector);

    /**
     * Requests an external interrupt: the vector becomes pending and is
     * delivered at the next {@link #step()} with interrupts enabled, subject
     * to the STI interrupt shadow (lowest vector first when several are
     * pending, AGENTS.md section 4.3). A pending interrupt also wakes a
     * {@link CpuState#WAITING}
     * CPU. Requesting the same vector twice has no further effect.
     *
     * @param vector the vector, 0 to 255
     * @throws IllegalArgumentException if the vector is out of range
     */
    void requestInterrupt(int vector);

    /**
     * Whether an interrupt is pending delivery for the vector.
     *
     * @param vector the vector, 0 to 255
     * @return true when the vector is pending delivery
     * @throws IllegalArgumentException if the vector is out of range
     */
    boolean isInterruptPending(int vector);
}