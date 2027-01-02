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
package pub.source.sysomat.ui;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.devices.KeyboardEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;

/**
 * The execution controller of task T7.3. A single daemon executor in the
 * UI module owns every machine mutation: single steps, run batches,
 * breakpoint changes and session rebinding. Run executes bounded batches
 * every ten milliseconds and paces them to the selected instructions per
 * second; logical machine time remains independent of wall-clock time.
 *
 * <p>A read/write lock lets the Swing event dispatch thread refresh the
 * existing live views between batches without observing partially
 * updated registers, page tables or device state. The controller never
 * calls Swing itself. Micro-stepping only moves the event selection
 * through the last manually executed instruction; it never changes
 * logical machine time (AGENTS.md section 6).</p>
 */
public final class MachineController implements AutoCloseable {

    /** Lowest selectable run tempo. */
    public static final int MIN_INSTRUCTIONS_PER_SECOND = 1;
    /** Highest selectable run tempo. */
    public static final int MAX_INSTRUCTIONS_PER_SECOND = 10_000;
    /** Initial run tempo. */
    public static final int DEFAULT_INSTRUCTIONS_PER_SECOND = 100;

    static final long TICK_MILLIS = 10;

    /** Why the automatic run loop is not executing. */
    public enum StopReason {
        /** No automatic stop has been recorded. */
        NONE,
        /** The user paused the machine. */
        PAUSED,
        /** A breakpoint was reached before its instruction. */
        BREAKPOINT,
        /** The machine reached its stopped state. */
        STOPPED,
        /** The machine crashed. */
        CRASHED,
        /** A machine action failed; see {@link #getLastError()}. */
        ERROR
    }

    private final ReentrantReadWriteLock lock =
            new ReentrantReadWriteLock();
    private final ScheduledExecutorService executor;
    private final EventListModel events;
    private final Set<Integer> breakpoints = new HashSet<>();

    private Loader loader;
    private EventLog log;
    private long tempoRemainder;
    private List<EventListModel.Record> instructionEvents = List.of();
    private int microStepIndex = -1;
    private Integer resumeBreakpoint;
    private boolean skipBreakpointOnce;

    private volatile boolean running;
    private volatile boolean closed;
    private volatile int instructionsPerSecond =
            DEFAULT_INSTRUCTIONS_PER_SECOND;
    private volatile StopReason stopReason = StopReason.NONE;
    private volatile RuntimeException lastError;
    /** Optional synchronous guard before Step/Start, usually the editor build. */
    private volatile BooleanSupplier executionGuard = () -> true;
    /** Called on the EDT after every state change (step, run, pause, reset). */
    private volatile Runnable stateChangeListener = () -> { };

    /**
     * Creates a controller and attaches its event protocol to the
     * machine. The executor thread is a daemon so a forgotten window
     * cannot keep the JVM alive.
     *
     * @param loader the initial machine, not {@code null}
     */
    public MachineController(Loader loader) {
        this(loader, new EventListModel());
    }

    /** Creates a controller sharing the application's event history. */
    MachineController(Loader loader, EventListModel events) {
        if (loader == null || events == null) {
            throw new IllegalArgumentException(
                    "loader and event model must not be null");
        }
        this.events = events;
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "sysomat-machine");
            thread.setDaemon(true);
            return thread;
        });
        attachLoader(loader, false);
        executor.scheduleAtFixedRate(this::runTickSafely, TICK_MILLIS,
                TICK_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** Attaches a fresh protocol log; called before publication or on
     * the machine executor with the write lock held. */
    private void attachLoader(Loader newLoader,
            boolean preserveEventHistory) {
        loader = newLoader;
        breakpoints.clear();
        breakpoints.addAll(newLoader.getCpu().getBreakpoints());
        log = new EventLog();
        log.attach(newLoader.getCpu());
        newLoader.getKernel().setEventLog(log);
        if (!preserveEventHistory) {
            events.clear();
        }
        clearMicroStepsLocked();
        tempoRemainder = 0;
        resumeBreakpoint = null;
        skipBreakpointOnce = false;
    }

    /**
     * Rebinds the controller after the application model replaced its
     * machine. The call waits until earlier machine actions are done.
     *
     * @param newLoader the new session machine, not {@code null}
     */
    public void setLoader(Loader newLoader) {
        setLoader(newLoader, false);
    }

    /** Rebinds while retaining history already restored by the model. */
    void setLoader(Loader newLoader, boolean preserveEventHistory) {
        if (newLoader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        callLocked(() -> {
            running = false;
            stopReason = StopReason.NONE;
            lastError = null;
            attachLoader(newLoader, preserveEventHistory);
        });
    }

    /**
     * Installs a synchronous guard invoked before every Step and Start.
     * Returning {@code false} cancels that action; returning {@code true}
     * lets it proceed. The guard runs on the caller's thread and may prepare
     * or install a new loader through the controller's serialized methods;
     * it must not recursively invoke Step or Start.
     *
     * @param guard the guard, or {@code null} to remove it
     */
    public void setExecutionGuard(BooleanSupplier guard) {
        executionGuard = guard == null ? () -> true : guard;
    }

    /**
     * Registers a listener invoked on the Swing event dispatch thread after
     * every machine state change (step, run, pause, reset, tempo change).
     * Pass {@code null} to clear the listener.
     *
     * @param listener the listener to invoke, or {@code null} to clear
     */
    public void setStateChangeListener(Runnable listener) {
        stateChangeListener = listener != null ? listener : () -> { };
    }

    /**
     * Executes one instruction asynchronously, ignoring breakpoints. A
     * waiting machine without a pending interrupt advances one idle cycle
     * instead, so the devices can reach the interrupt that wakes it.
     */
    public void step() {
        if (!executionGuard.getAsBoolean()) {
            return;
        }
        executeLocked(() -> {
            if (running) {
                return;
            }
            stopReason = StopReason.NONE;
            lastError = null;
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                stopReason = state == CpuState.STOPPED
                        ? StopReason.STOPPED : StopReason.CRASHED;
                return;
            }
            clearMicroStepsLocked();
            resumeBreakpoint = null;
            skipBreakpointOnce = false;
            long previousSequence = events.getLastSequence();
            if (state == CpuState.WAITING
                    && loader.getCpu().getPendingInterrupts().length == 0) {
                loader.getCpu().idle();
            } else {
                loader.getCpu().step();
            }
            drainLocked();
            instructionEvents = events.recordsSince(previousSequence);
            microStepIndex = -1;
            events.clearSelection();
            updateTerminalReasonLocked();
        });
    }

    /**
     * Advances the selection to the next event of the last manual step.
     * This does not execute an instruction and does not advance logical
     * time.
     */
    public void microStep() {
        executeLocked(() -> {
            if (!running && microStepIndex + 1 < instructionEvents.size()) {
                microStepIndex++;
                events.select(instructionEvents.get(microStepIndex)
                        .getSequence());
            }
        });
    }

    /**
     * Checks whether the last manual step produced another event that
     * the micro-step selection can advance to.
     *
     * @return whether another micro-step event is available
     */
    public boolean canMicroStep() {
        lock.readLock().lock();
        try {
            return !running && microStepIndex + 1 < instructionEvents.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns the current micro-step selection index within the events
     * of the last manually executed instruction.
     *
     * @return the zero-based micro-step index, -1 before the first
     */
    public int getMicroStepIndex() {
        lock.readLock().lock();
        try {
            return microStepIndex;
        } finally {
            lock.readLock().unlock();
        }
    }

    private void clearMicroStepsLocked() {
        instructionEvents = List.of();
        microStepIndex = -1;
        // Keep the selected event when Run resumes. Step clears its own
        // selection after producing the new instruction events; clearing it
        // here would make Run jump back to the tail instead.
    }

    /**
     * Starts or resumes the paced run loop asynchronously. Resuming after
     * a breakpoint executes the instruction at the current {@code eip}
     * once before that breakpoint can stop the run again.
     */
    public void run() {
        if (!executionGuard.getAsBoolean()) {
            return;
        }
        executeLocked(() -> {
            if (running) {
                return;
            }
            stopReason = StopReason.NONE;
            lastError = null;
            clearMicroStepsLocked();
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                stopReason = state == CpuState.STOPPED
                        ? StopReason.STOPPED : StopReason.CRASHED;
                return;
            }
            int eip = loader.getRegisters().getEip();
            skipBreakpointOnce = resumeBreakpoint != null
                    && resumeBreakpoint.intValue() == eip
                    && breakpoints.contains(eip);
            if (!skipBreakpointOnce) {
                resumeBreakpoint = null;
            }
            tempoRemainder = 0;
            running = true;
            loader.getCpu().resume();
            log.recordExternal("run");
            drainLocked();
        });
    }

    /** Pauses the run loop asynchronously after the current batch. */
    public void pause() {
        executeLocked(() -> {
            if (running) {
                running = false;
                stopReason = StopReason.PAUSED;
                loader.getCpu().pause();
                log.recordExternal("pause");
                drainLocked();
            }
        });
    }

    /**
     * Pauses and waits until all earlier machine actions have finished.
     * Session changes use this before replacing or serializing a machine.
     */
    public void pauseAndWait() {
        pause();
        awaitIdle();
    }

    /**
     * Waits until all previously submitted machine actions are done.
     * Primarily useful for headless tests and session changes.
     */
    public void awaitIdle() {
        checkOpen();
        try {
            executor.submit(() -> { }).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting "
                    + "for the machine executor", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("machine action failed",
                    e.getCause());
        }
    }

    /** The scheduled run batch; always confined to the machine executor. */
    private void runTickSafely() {
        if (closed) {
            return;
        }
        List<EventLog.Entry> drained = List.of();
        lock.writeLock().lock();
        try {
            if (!running) {
                return;
            }
            tempoRemainder += (long) instructionsPerSecond * TICK_MILLIS;
            int due = (int) (tempoRemainder / 1000);
            tempoRemainder %= 1000;
            for (int i = 0; i < due && running; i++) {
                if (breakpoints.contains(loader.getRegisters().getEip())) {
                    if (skipBreakpointOnce) {
                        skipBreakpointOnce = false;
                        resumeBreakpoint = null;
                    } else {
                        running = false;
                        stopReason = StopReason.BREAKPOINT;
                        resumeBreakpoint = loader.getRegisters().getEip();
                        log.recordExternal(String.format("breakpoint %08X",
                                loader.getRegisters().getEip()));
                        break;
                    }
                }
                CpuState state = loader.getCpu().getState();
                if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                    running = false;
                    stopReason = state == CpuState.STOPPED
                            ? StopReason.STOPPED : StopReason.CRASHED;
                    break;
                }
                if (state == CpuState.WAITING
                        && loader.getCpu().getPendingInterrupts().length == 0) {
                    loader.getCpu().idle();
                } else {
                    loader.getCpu().step();
                }
                updateTerminalReasonLocked();
                if (stopReason == StopReason.STOPPED
                        || stopReason == StopReason.CRASHED) {
                    running = false;
                }
            }
            drained = log.drainEntries();
        } catch (RuntimeException e) {
            failLocked(e);
        } finally {
            lock.writeLock().unlock();
        }
        // Rebuilding a 100,000-row filter must not hold the machine write
        // lock and thereby stall the Swing view refresh.
        if (!drained.isEmpty()) {
            events.append(drained);
        }
        // If the run loop terminated itself (breakpoint, stopped, crashed,
        // error), notify the UI so the refresh timer can stop.
        if (!running && stopReason != StopReason.NONE
                && stopReason != StopReason.PAUSED) {
            SwingUtilities.invokeLater(stateChangeListener);
        }
    }

    private void updateTerminalReasonLocked() {
        CpuState state = loader.getCpu().getState();
        if (state == CpuState.STOPPED) {
            stopReason = StopReason.STOPPED;
        } else if (state == CpuState.CRASHED) {
            stopReason = StopReason.CRASHED;
        }
    }

    private void failLocked(RuntimeException failure) {
        running = false;
        stopReason = StopReason.ERROR;
        lastError = failure;
        log.recordExternal("error: " + failure);
        drainLocked();
    }

    /** Moves drained protocol entries into the bounded UI event list. */
    private void drainLocked() {
        List<EventLog.Entry> drained = log.drainEntries();
        if (!drained.isEmpty()) {
            events.append(drained);
        }
    }

    /**
     * Toggles a breakpoint asynchronously. Run checks it before the
     * instruction; manual single steps intentionally ignore it.
     *
     * @param address the instruction address
     */
    public void toggleBreakpoint(int address) {
        executeLocked(() -> {
            if (breakpoints.contains(address)) {
                breakpoints.remove(address);
                loader.getCpu().removeBreakpoint(address);
                if (resumeBreakpoint != null
                        && resumeBreakpoint.intValue() == address) {
                    resumeBreakpoint = null;
                }
                log.recordExternal(String.format("breakpoint cleared %08X",
                        address));
            } else {
                breakpoints.add(address);
                loader.getCpu().addBreakpoint(address);
                log.recordExternal(String.format("breakpoint set %08X",
                        address));
            }
            drainLocked();
        });
    }

    /**
     * Returns all currently set breakpoint addresses.
     *
     * @return the sorted breakpoint addresses
     */
    public List<Integer> getBreakpoints() {
        lock.readLock().lock();
        try {
            List<Integer> result = new ArrayList<>(breakpoints);
            result.sort(null);
            return Collections.unmodifiableList(result);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Checks whether a breakpoint is set at the given address.
     *
     * @param address the instruction address
     * @return whether a breakpoint is set there
     */
    public boolean isBreakpoint(int address) {
        lock.readLock().lock();
        try {
            return breakpoints.contains(address);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Changes the pacing without touching logical machine time.
     *
     * @param value instructions per second, within the public limits
     */
    public void setInstructionsPerSecond(int value) {
        if (value < MIN_INSTRUCTIONS_PER_SECOND
                || value > MAX_INSTRUCTIONS_PER_SECOND) {
            throw new IllegalArgumentException("instructions per second "
                    + "must be within " + MIN_INSTRUCTIONS_PER_SECOND
                    + ".." + MAX_INSTRUCTIONS_PER_SECOND + ": " + value);
        }
        instructionsPerSecond = value;
    }

    /**
     * Returns the currently selected run tempo.
     *
     * @return the selected instructions per second
     */
    public int getInstructionsPerSecond() {
        return instructionsPerSecond;
    }

    /**
     * Checks whether the automatic run loop is currently executing.
     *
     * @return whether the automatic run loop is active
     */
    public boolean isRunning() {
        return running;
    }

    /**
     * Returns the reason why the run loop last stopped.
     *
     * @return why the run loop stopped
     */
    public StopReason getStopReason() {
        return stopReason;
    }

    /**
     * Returns the most recent asynchronous machine failure, if any.
     *
     * @return the last asynchronous machine failure, or {@code null}
     */
    public RuntimeException getLastError() {
        return lastError;
    }

    /**
     * Returns the shared event list model that views can observe.
     *
     * @return the shared bounded, filterable event list
     */
    public EventListModel getEventModel() {
        return events;
    }

    /**
     * Runs a view action under the read lock, excluding machine batches.
     *
     * @param action the action, not {@code null}
     */
    public void read(Runnable action) {
        if (action == null) {
            throw new IllegalArgumentException("action must not be null");
        }
        lock.readLock().lock();
        try {
            action.run();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Reads a value under the read lock, excluding machine batches.
     *
     * @param supplier the value supplier, not {@code null}
     * @param <T> the value type
     * @return the supplied value
     */
    public <T> T readValue(Supplier<T> supplier) {
        if (supplier == null) {
            throw new IllegalArgumentException("supplier must not be null");
        }
        lock.readLock().lock();
        try {
            return supplier.get();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Injects one physical or touch keyboard event on the machine executor.
     * The event receives the current logical CPU time and joins the same
     * external protocol as every other deterministic machine intervention.
     *
     * @param keyCode the non-negative numeric key code, at most 0xFFFF
     * @param character the Unicode code point, or zero for no character
     */
    public void injectKeyboardInput(int keyCode, int character) {
        if (keyCode < 0 || keyCode > 0xFFFF
                || !Character.isValidCodePoint(character)) {
            throw new IllegalArgumentException("invalid keyboard input");
        }
        mutate(String.format(Locale.ROOT, "keyboard key=0x%X char=0x%X",
                keyCode, character), loader -> loader.getKeyboard().enqueue(
                        new KeyboardEvent(keyCode, character,
                                loader.getCpu().getLogicalTime())));
    }

    /**
     * Applies an external machine edit on the machine executor under the
     * write lock and records it in the deterministic run protocol. Run
     * batches and view refreshes cannot observe a partial edit.
     *
     * @param description the external protocol description
     * @param action      the mutation, receiving the current machine
     */
    public void mutate(String description, Consumer<Loader> action) {
        if (description == null || action == null) {
            throw new IllegalArgumentException(
                    "description and action must not be null");
        }
        executeLocked(() -> {
            action.accept(loader);
            log.recordExternal(description);
            drainLocked();
        });
    }

    /**
     * Applies an external machine edit synchronously under the write
     * lock and records it in the deterministic run protocol, like
     * {@link #mutate(String, Consumer)} but blocking until the edit is
     * done. Failures propagate to the caller as runtime exceptions so
     * the UI can present them inline; GUI-5 uses this for installing
     * and resetting the scheduler kernel module.
     *
     * @param description the external protocol description
     * @param action      the mutation, receiving the current machine
     */
    public void mutateSync(String description, Consumer<Loader> action) {
        if (description == null || action == null) {
            throw new IllegalArgumentException(
                    "description and action must not be null");
        }
        callLocked(() -> {
            action.accept(loader);
            log.recordExternal(description);
            drainLocked();
        });
    }

    private void executeLocked(Runnable action) {
        checkOpen();
        executor.execute(() -> {
            lock.writeLock().lock();
            try {
                action.run();
            } catch (RuntimeException e) {
                failLocked(e);
            } finally {
                lock.writeLock().unlock();
            }
            // Notify the UI on the EDT after the state change.
            SwingUtilities.invokeLater(stateChangeListener);
        });
    }

    private void callLocked(Runnable action) {
        checkOpen();
        try {
            executor.submit(() -> {
                lock.writeLock().lock();
                try {
                    action.run();
                } finally {
                    lock.writeLock().unlock();
                }
            }).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting "
                    + "for the machine executor", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                // Keep positioned failures such as ProgramBuildException
                // intact so the UI can show line and column (GUI-5).
                throw runtime;
            }
            throw new IllegalStateException("machine action failed",
                    e.getCause());
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("controller is closed");
        }
    }

    /** Stops the executor. The method is idempotent. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        running = false;
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "machine executor did not terminate");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "interrupted while closing the machine executor", e);
        }
    }
}