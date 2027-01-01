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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects the {@link ProcessTiming} records of all processes (task
 * T5.3). The kernel feeds one tracker; the records answer the
 * scheduling questions in logical time (AGENTS.md section 4.7):
 * waiting time, sojourn time, dispatch counts. The tracker keeps no
 * machine state and is safe to query while the machine runs.
 */
public class ProcessTimingTracker {

    // Cross-thread visibility: the simulation thread mutates this map while
    // the UI thread reads it via getAll()/get(). Use a synchronized map
    // (java.util.concurrent is forbidden in core for TeaVM compatibility),
    // mirroring the pattern in PageFaultHandler (issue #103).
    private final Map<Integer, ProcessTiming> timings =
            Collections.synchronizedMap(new HashMap<>());

    /**
     * Creates an empty tracker without any process records.
     */
    public ProcessTimingTracker() {
    }

    /**
     * Returns the timing record of a process, creating it on first use.
     *
     * @param pid the process identifier
     * @return the timing record, created on first use
     */
    public ProcessTiming timingFor(int pid) {
        ProcessTiming timing = timings.get(pid);
        if (timing == null) {
            timing = new ProcessTiming(pid);
            timings.put(pid, timing);
        }
        return timing;
    }

    // --- kernel hooks ---------------------------------------------------

    /**
     * Records the submission of a process at the given logical time.
     *
     * @param pid         the process identifier
     * @param logicalTime the current logical time
     */
    public void submitted(int pid, long logicalTime) {
        timingFor(pid).submitted(logicalTime);
    }

    /**
     * Records a dispatch. {@code wasReady} marks a process that waited
     * in the ready state (its waiting time closes here); the first
     * dispatch of a process closes the submission-to-first-run period.
     *
     * @param pid         the process identifier
     * @param logicalTime the current logical time
     * @param wasReady    whether the process waited in the ready state
     *                    before this dispatch
     */
    public void dispatched(int pid, long logicalTime, boolean wasReady) {
        timingFor(pid).dispatched(logicalTime, wasReady);
    }

    /**
     * Records that a running process left the CPU.
     *
     * @param pid         the process identifier
     * @param logicalTime the current logical time
     */
    public void leftRunning(int pid, long logicalTime) {
        timingFor(pid).leftRunning(logicalTime);
    }

    /**
     * Records that a blocked process became ready again.
     *
     * @param pid         the process identifier
     * @param logicalTime the current logical time
     */
    public void becameReady(int pid, long logicalTime) {
        timingFor(pid).becameReady(logicalTime);
    }

    /**
     * Records the termination of a process.
     *
     * @param pid         the process identifier
     * @param logicalTime the current logical time
     */
    public void finished(int pid, long logicalTime) {
        timingFor(pid).finished(logicalTime);
    }

    /**
     * Restores one record from snapshot data (task T5.4).
     *
     * @param pid             the process identifier
     * @param submittedAt     logical time of submission, {@code -1} if unknown
     * @param firstDispatchAt logical time of the first dispatch, {@code -1} if never run
     * @param finishedAt      logical time of termination, {@code -1} while alive
     * @param runTicks        accumulated run time in logical ticks
     * @param waitTicks       accumulated wait time in logical ticks
     * @param blockedTicks    accumulated blocked time in logical ticks
     * @param dispatchCount   number of dispatches
     * @param sinceMark       logical time of the last state change
     */
    public void restoreTiming(int pid, long submittedAt, long firstDispatchAt,
            long finishedAt, long runTicks, long waitTicks, long blockedTicks,
            int dispatchCount, long sinceMark) {
        timingFor(pid).restoreAll(submittedAt, firstDispatchAt, finishedAt,
                runTicks, waitTicks, blockedTicks, dispatchCount, sinceMark);
    }

    /**
     * Returns the record of a process without creating it.
     *
     * @param pid the process identifier
     * @return the record of a process, or {@code null} when unknown
     */
    public ProcessTiming get(int pid) {
        return timings.get(pid);
    }

    /**
     * Returns the records of all known processes.
     *
     * @return the records of all known processes, sorted by PID ascending
     */
    public List<ProcessTiming> getAll() {
        List<ProcessTiming> all;
        synchronized (timings) {
            all = new ArrayList<>(timings.values());
        }
        all.sort((a, b) -> Integer.compare(a.getPid(), b.getPid()));
        return all;
    }

    /**
     * Drops all records (machine rebuild).
     */
    public void reset() {
        timings.clear();
    }
}
