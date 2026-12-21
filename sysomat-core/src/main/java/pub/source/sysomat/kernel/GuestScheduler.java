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

import pub.source.sysomat.scheduler.Scheduler;

/**
 * Lets a SysC {@code sched_pick} function steer the scheduling (AGENTS.md
 * section 3.3, task T6.6): the kernel runs the guest function through
 * the {@link UpcallGateway} and takes its PID when the answer is valid.
 * A result is valid when it names a ready process, keeps the running
 * process, or says that no process is ready ({@code -1}); anything else
 * — an invalid result, an exception in the guest, a budget overrun —
 * falls back to the Java scheduler and is reported as a kernel event.
 *
 * <p>Until the guest function's address is set ({@link
 * #setFunctionAddress}, after loading the kernel module), the decisions
 * come from the fallback alone.</p>
 */
public class GuestScheduler implements Scheduler {

    private final UpcallGateway gateway;
    private final Scheduler fallback;
    private int functionAddress = -1;

    /**
     * Creates the scheduler that delegates to a guest {@code
     * sched_pick} function through the upcall gateway.
     *
     * @param gateway         the kernel side of the upcall, not
     *                        {@code null}
     * @param fallback        the Java scheduler that decides when the
     *                        guest does not, not {@code null}
     * @param functionAddress the guest {@code sched_pick} address, or
     *                        {@code -1} until the module is loaded
     * @throws IllegalArgumentException if an argument is {@code null}
     */
    public GuestScheduler(UpcallGateway gateway, Scheduler fallback,
            int functionAddress) {
        if (gateway == null || fallback == null) {
            throw new IllegalArgumentException(
                    "gateway and fallback must not be null");
        }
        this.gateway = gateway;
        this.fallback = fallback;
        this.functionAddress = functionAddress;
    }

    /**
     * Sets the guest function's address (after loading the kernel
     * module).
     *
     * @param functionAddress the address, or {@code -1} to let the Java
     *        scheduler decide again
     */
    public void setFunctionAddress(int functionAddress) {
        this.functionAddress = functionAddress;
    }

    /**
     * Returns the guest function address, or {@code -1} when no function is
     * installed. Session snapshots use this to reattach the scheduler.
     *
     * @return the guest function address
     */
    public int getFunctionAddress() {
        return functionAddress;
    }

    /**
     * Returns the Java scheduler that decides while no guest function
     * is installed or whenever the guest answer is rejected. The UI
     * uses this to restore the plain Java strategy when the user
     * removes an installed guest scheduler module (GUI-5).
     *
     * @return the fallback scheduler, never {@code null}
     */
    public Scheduler getFallback() {
        return fallback;
    }

    /**
     * {@inheritDoc}
     *
     * <p>When a guest function is installed, its answer is validated;
     * an invalid result, a guest exception or a budget overrun is
     * reported and the decision falls back to the Java scheduler.
     */
    @Override
    public int pick(int currentPid, int[] readyPids) {
        // Kernel-module addresses live above 0x80000000 and are
        // negative ints, so only -1 means "no function installed".
        if (functionAddress != -1) {
            try {
                int pid = gateway.schedPick(functionAddress, currentPid,
                        readyPids);
                if (isValid(pid, currentPid, readyPids)) {
                    return pid;
                }
                gateway.reportUpcallFallback(
                        "invalid sched_pick result: " + pid);
            } catch (UpcallFailedException e) {
                gateway.reportUpcallFallback("sched_pick upcall failed: "
                        + e.getReason() + (e.getVector() >= 0
                                ? " (vector " + e.getVector() + ")"
                                : ""));
            }
        }
        return fallback.pick(currentPid, readyPids);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Only the Java fallback keeps history; the guest function is
     * stateless from the kernel's point of view.
     */
    @Override
    public void reset() {
        fallback.reset();
    }

    /**
     * A guest answer is valid when it names a ready process, keeps the
     * running process or reports that no process is ready. AGENTS.md
     * section 3.3 demands "the PID is ready"; keeping the running
     * process and {@code -1} are the conservative additions, because
     * the timer and yield paths read {@code -1} as "keep the CPU"
     * (see {@code docs/upcalls.md} and the open question in
     * {@code TASKS.md}).
     */
    private static boolean isValid(int pid, int currentPid, int[] readyPids) {
        if (pid == -1 || pid == currentPid) {
            return true;
        }
        for (int candidate : readyPids) {
            if (candidate == pid) {
                return true;
            }
        }
        return false;
    }
}