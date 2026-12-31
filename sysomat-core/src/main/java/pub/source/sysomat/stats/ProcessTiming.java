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
package pub.source.sysomat.stats;

/**
 * The timing record of one process in logical time (AGENTS.md section
 * 4.7: logical time counts executed instructions and idle cycles,
 * never wall-clock time). The kernel feeds it at every state
 * transition; the values answer the teaching questions of task T5.3:
 * how long did a process wait (READY) and how long did it stay in the
 * system (sojourn, from submission to termination)?
 *
 * <p>Every logical-time tick belongs to exactly one state, so the
 * identity {@code turnaround == runTicks + waitTicks + blockedTicks}
 * holds for a process that never blocks, and blocked time is excluded
 * from both waiting and running.</p>
 *
 * <p>Instances are created and driven exclusively by
 * {@link ProcessTimingTracker}; the mutating methods are
 * package-private kernel hooks.</p>
 */
public class ProcessTiming {

    private final int pid;
    private long submittedAt = -1;
    private long firstDispatchAt = -1;
    private long finishedAt = -1;
    private long runTicks;
    private long waitTicks;
    private long blockedTicks;
    private int dispatchCount;
    /** Logical time the process last became RUNNING or READY. */
    private long sinceMark = -1;

    /**
     * Creates the timing record of one process. Package-private: records
     * are created and owned by {@link ProcessTimingTracker}.
     *
     * @param pid the process identifier
     */
    ProcessTiming(int pid) {
        this.pid = pid;
    }

    // --- kernel hooks (package-private, driven by the kernel) ---------

    /**
     * Records the submission of the process at the given logical time
     * and starts the waiting-time accounting.
     *
     * @param logicalTime the current logical time
     */
    void submitted(long logicalTime) {
        submittedAt = logicalTime;
        sinceMark = logicalTime;
    }

    /**
     * Records a dispatch of the process onto the CPU. When the process
     * waited in the ready state before, its waiting time closes at this
     * point; the first dispatch also fixes the first-dispatch timestamp.
     *
     * @param logicalTime the current logical time
     * @param wasReady    whether the process waited in the ready state
     *                    before this dispatch
     */
    void dispatched(long logicalTime, boolean wasReady) {
        if (wasReady) {
            waitTicks += logicalTime - sinceMark;
        }
        if (firstDispatchAt == -1) {
            firstDispatchAt = logicalTime;
        }
        dispatchCount++;
        sinceMark = logicalTime;
    }

    /**
     * Records that the running process left the CPU: the run time up to
     * the given logical time is accumulated.
     *
     * @param logicalTime the current logical time
     */
    void leftRunning(long logicalTime) {
        runTicks += logicalTime - sinceMark;
        sinceMark = logicalTime;
    }

    /**
     * Records that a blocked process became ready again: the blocked
     * period closes at this point and counts as blocked time, neither
     * as waiting nor as running time.
     *
     * @param logicalTime the current logical time
     */
    void becameReady(long logicalTime) {
        // The blocked period ends here: it counts as blocked, neither
        // as waiting nor as running; the mark restarts at wake-up.
        blockedTicks += logicalTime - sinceMark;
        sinceMark = logicalTime;
    }

    /**
     * Records the termination of the process; only the first
     * termination is kept.
     *
     * @param logicalTime the current logical time
     */
    void finished(long logicalTime) {
        if (finishedAt == -1) {
            finishedAt = logicalTime;
        }
    }

    /**
     * Restores the whole record from snapshot data (task T5.4).
     *
     * @param restoredSubmittedAt     logical time of submission, {@code -1} if unknown
     * @param restoredFirstDispatchAt logical time of the first dispatch, {@code -1} if never run
     * @param restoredFinishedAt      logical time of termination, {@code -1} while alive
     * @param restoredRunTicks        accumulated run time in logical ticks
     * @param restoredWaitTicks       accumulated wait time in logical ticks
     * @param restoredBlockedTicks    accumulated blocked time in logical ticks
     * @param restoredDispatchCount   number of dispatches
     * @param restoredSinceMark       logical time of the last state change
     */
    void restoreAll(long restoredSubmittedAt, long restoredFirstDispatchAt,
            long restoredFinishedAt, long restoredRunTicks,
            long restoredWaitTicks, long restoredBlockedTicks,
            int restoredDispatchCount, long restoredSinceMark) {
        submittedAt = restoredSubmittedAt;
        firstDispatchAt = restoredFirstDispatchAt;
        finishedAt = restoredFinishedAt;
        runTicks = restoredRunTicks;
        waitTicks = restoredWaitTicks;
        blockedTicks = restoredBlockedTicks;
        dispatchCount = restoredDispatchCount;
        sinceMark = restoredSinceMark;
    }

    // --- read side -----------------------------------------------------

    /**
     * Returns the process identifier this record belongs to.
     *
     * @return the process identifier
     */
    public int getPid() {
        return pid;
    }

    /**
     * Returns the logical time of submission (process creation).
     *
     * @return the logical time of submission, {@code -1} if unknown
     */
    public long getSubmittedAt() {
        return submittedAt;
    }

    /**
     * Returns the logical time of the first dispatch onto the CPU.
     *
     * @return the logical time of the first dispatch, {@code -1} if the
     *         process never ran
     */
    public long getFirstDispatchAt() {
        return firstDispatchAt;
    }

    /**
     * Returns the logical time of termination.
     *
     * @return the logical time of termination, {@code -1} while the
     *         process is alive
     */
    public long getFinishedAt() {
        return finishedAt;
    }

    /**
     * Returns how many times the process was dispatched onto the CPU.
     *
     * @return the dispatch count
     */
    public int getDispatchCount() {
        return dispatchCount;
    }

    /**
     * Returns the internal since-mark (snapshot save, task T5.4).
     *
     * @return the logical time the process last changed state
     */
    public long getSinceMark() {
        return sinceMark;
    }

    /**
     * Returns the accumulated time the process ran on the CPU.
     *
     * @return the run time in logical time ticks
     */
    public long getRunTicks() {
        return runTicks;
    }

    /**
     * Returns the accumulated time the process waited in the ready
     * state.
     *
     * @return the waiting time in logical time ticks
     */
    public long getWaitTicks() {
        return waitTicks;
    }

    /**
     * Returns the accumulated time the process was blocked (for example
     * sleeping).
     *
     * @return the blocked time in logical time ticks
     */
    public long getBlockedTicks() {
        return blockedTicks;
    }

    /**
     * Returns the sojourn time (turnaround): from submission to
     * termination.
     *
     * @return the sojourn time in logical time ticks, {@code -1} while
     *         the process is alive or its submission time is unknown
     */
    public long getTurnaroundTime() {
        if (finishedAt == -1 || submittedAt == -1) {
            return -1;
        }
        return finishedAt - submittedAt;
    }
}
