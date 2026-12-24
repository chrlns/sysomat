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

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessContext;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.RegisterId;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.mmu.Tlb;
import pub.source.sysomat.lang.Loader;

/**
 * Headless view model of the read-only system overview (GUI phase 1).
 * A refresh captures one consistent snapshot while the caller holds the
 * machine controller's read lock. The snapshot contains values only; it
 * does not retain mutable machine objects and does not read memory pages,
 * so observing the overview does not add memory events to the run log.
 */
public final class SystemOverviewModel {

    private Loader loader;
    private Snapshot snapshot;

    /**
     * Creates a model and captures the initial state of the machine.
     *
     * @param loader the machine to observe, not {@code null}
     */
    public SystemOverviewModel(Loader loader) {
        setLoader(loader);
    }

    /**
     * Rebinds the model to another machine and captures its state.
     *
     * @param loader the new machine, not {@code null}
     */
    public void setLoader(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        this.loader = loader;
        this.snapshot = capture(loader);
    }

    /**
     * Returns the machine this model currently observes.
     *
     * @return the observed loader, never {@code null}
     */
    public Loader getLoader() {
        return loader;
    }

    /**
     * Captures a fresh snapshot of the current machine state.
     *
     * @return the new immutable snapshot
     */
    public Snapshot refresh() {
        snapshot = capture(loader);
        return snapshot;
    }

    /**
     * Returns the most recently captured snapshot.
     *
     * @return the immutable snapshot, never {@code null}
     */
    public Snapshot getSnapshot() {
        return snapshot;
    }

    private static Snapshot capture(Loader loader) {
        Registers registers = loader.getRegisters();
        Kernel kernel = loader.getKernel();
        Process running = kernel.getRunning();
        FramePool pool = loader.getFramePool();
        PageFaultHandler handler = loader.getPageFaultHandler();
        Tlb tlb = loader.getMmu().getTlb();
        List<ProcessSnapshot> processes = new ArrayList<>();
        for (Process process : kernel.getTable().getAll()) {
            processes.add(new ProcessSnapshot(process));
        }
        Map<RegisterId, Integer> registerValues =
                new EnumMap<>(RegisterId.class);
        for (RegisterId id : RegisterId.values()) {
            registerValues.put(id, registers.get(id));
        }
        return new Snapshot(
                loader.getCpu().getState(),
                loader.getCpu().getLogicalTime(),
                registers.getCpl(),
                registers.getEip(),
                registers.getCr3(),
                (registers.getCr0() & 0x80000000) != 0,
                running == null ? -1 : running.getPid(),
                loader.getRamSize(),
                tlb.getCapacity(),
                tlb.getHitCount(),
                tlb.getMissCount(),
                pool == null ? 0 : pool.getCapacity(),
                pool == null ? 0 : pool.getFreeCount(),
                loader.getSwap().getSlotCount(),
                kernel.getTable().getMaxProcesses(),
                typeName(kernel.getScheduler()),
                handler == null ? "" : typeName(handler),
                handler == null ? 0 : handler.getPageFaultCount(),
                loader.getTimer().isEnabled(),
                loader.getTimer().getReload(),
                loader.getTimer().getCounter(),
                loader.getConsole().getOutput().size(),
                loader.getConsole().readRegister(ConsoleDevice.REG_STATUS),
                loader.getSwap().getStatus(),
                loader.getSwap().getSlot(),
                loader.getSwap().getFrame(),
                processes, registerValues);
    }

    private static String typeName(Object value) {
        String name = value.getClass().getSimpleName();
        return name.isEmpty() ? value.getClass().getName() : name;
    }

    /** Immutable values of one process in the overview snapshot. */
    public static final class ProcessSnapshot {

        private final int pid;
        private final ProcessState state;
        private final int cr3;
        private final int eip;
        private final int exitCode;
        private final int faultVector;
        private final int sleepTicks;

        private ProcessSnapshot(Process process) {
            ProcessContext context = process.getContext();
            this.pid = process.getPid();
            this.state = process.getState();
            this.cr3 = context.getCr3();
            this.eip = context.getEip();
            this.exitCode = process.getExitCode();
            this.faultVector = process.getFaultVector();
            this.sleepTicks = process.getSleepTicks();
        }

        /**
         * Returns the process identifier
         *
         * @return the process identifier
         */
        public int getPid() {
            return pid;
        }

        /**
         * Returns the lifecycle state
         *
         * @return the lifecycle state
         */
        public ProcessState getState() {
            return state;
        }

        /**
         * Returns the saved page-directory base
         *
         * @return the saved page-directory base
         */
        public int getCr3() {
            return cr3;
        }

        /**
         * Returns the saved instruction pointer
         *
         * @return the saved instruction pointer
         */
        public int getEip() {
            return eip;
        }

        /**
         * Returns the recorded exit code
         *
         * @return the recorded exit code
         */
        public int getExitCode() {
            return exitCode;
        }

        /**
         * Returns the vector of the ending fault, or zero
         *
         * @return the vector of the ending fault, or zero
         */
        public int getFaultVector() {
            return faultVector;
        }

        /**
         * Returns the remaining sleep ticks of a blocked process
         *
         * @return the remaining sleep ticks of a blocked process
         */
        public int getSleepTicks() {
            return sleepTicks;
        }
    }

    /** Immutable, consistent values displayed by the overview panel. */
    public static final class Snapshot {

        private final CpuState cpuState;
        private final long logicalTime;
        private final int cpl;
        private final int eip;
        private final int cr3;
        private final boolean pagingEnabled;
        private final int runningPid;
        private final int ramSize;
        private final int tlbCapacity;
        private final long tlbHits;
        private final long tlbMisses;
        private final int framePoolCapacity;
        private final int framePoolFree;
        private final int swapSlots;
        private final int maxProcesses;
        private final String schedulerName;
        private final String pageFaultHandlerName;
        private final long pageFaultCount;
        private final boolean timerEnabled;
        private final int timerReload;
        private final int timerCounter;
        private final int consoleOutputCount;
        private final int consoleStatus;
        private final int swapStatus;
        private final int swapSlot;
        private final int swapFrame;
        private final List<ProcessSnapshot> processes;
        private final Map<RegisterId, Integer> registers;

        private Snapshot(CpuState cpuState, long logicalTime, int cpl,
                int eip, int cr3, boolean pagingEnabled, int runningPid,
                int ramSize, int tlbCapacity, long tlbHits, long tlbMisses,
                int framePoolCapacity, int framePoolFree, int swapSlots,
                int maxProcesses, String schedulerName,
                String pageFaultHandlerName, long pageFaultCount,
                boolean timerEnabled, int timerReload, int timerCounter,
                int consoleOutputCount, int consoleStatus, int swapStatus,
                int swapSlot, int swapFrame,
                List<ProcessSnapshot> processes,
                Map<RegisterId, Integer> registers) {
            this.cpuState = cpuState;
            this.logicalTime = logicalTime;
            this.cpl = cpl;
            this.eip = eip;
            this.cr3 = cr3;
            this.pagingEnabled = pagingEnabled;
            this.runningPid = runningPid;
            this.ramSize = ramSize;
            this.tlbCapacity = tlbCapacity;
            this.tlbHits = tlbHits;
            this.tlbMisses = tlbMisses;
            this.framePoolCapacity = framePoolCapacity;
            this.framePoolFree = framePoolFree;
            this.swapSlots = swapSlots;
            this.maxProcesses = maxProcesses;
            this.schedulerName = schedulerName;
            this.pageFaultHandlerName = pageFaultHandlerName;
            this.pageFaultCount = pageFaultCount;
            this.timerEnabled = timerEnabled;
            this.timerReload = timerReload;
            this.timerCounter = timerCounter;
            this.consoleOutputCount = consoleOutputCount;
            this.consoleStatus = consoleStatus;
            this.swapStatus = swapStatus;
            this.swapSlot = swapSlot;
            this.swapFrame = swapFrame;
            this.processes = List.copyOf(processes);
            this.registers = Collections.unmodifiableMap(
                    new EnumMap<>(registers));
        }

        /**
         * Returns the CPU execution state
         *
         * @return the CPU execution state
         */
        public CpuState getCpuState() {
            return cpuState;
        }

        /**
         * Returns the logical instruction/idle time
         *
         * @return the logical instruction/idle time
         */
        public long getLogicalTime() {
            return logicalTime;
        }

        /**
         * Returns the current privilege level
         *
         * @return the current privilege level
         */
        public int getCpl() {
            return cpl;
        }

        /**
         * Returns the current instruction pointer
         *
         * @return the current instruction pointer
         */
        public int getEip() {
            return eip;
        }

        /**
         * Returns the current page-directory base
         *
         * @return the current page-directory base
         */
        public int getCr3() {
            return cr3;
        }

        /**
         * Returns whether paging is enabled in CR0.PG
         *
         * @return whether paging is enabled in CR0.PG
         */
        public boolean isPagingEnabled() {
            return pagingEnabled;
        }

        /**
         * Returns the running PID, or -1 when no process runs
         *
         * @return the running PID, or -1 when no process runs
         */
        public int getRunningPid() {
            return runningPid;
        }

        /**
         * Returns the configured physical RAM size in bytes
         *
         * @return the configured physical RAM size in bytes
         */
        public int getRamSize() {
            return ramSize;
        }

        /**
         * Returns the TLB capacity
         *
         * @return the TLB capacity
         */
        public int getTlbCapacity() {
            return tlbCapacity;
        }

        /**
         * Returns the TLB hit count
         *
         * @return the TLB hit count
         */
        public long getTlbHits() {
            return tlbHits;
        }

        /**
         * Returns the TLB miss count
         *
         * @return the TLB miss count
         */
        public long getTlbMisses() {
            return tlbMisses;
        }

        /**
         * Returns the frame-pool capacity, zero without a pool
         *
         * @return the frame-pool capacity, zero without a pool
         */
        public int getFramePoolCapacity() {
            return framePoolCapacity;
        }

        /**
         * Returns the free frame-pool frames, zero without a pool
         *
         * @return the free frame-pool frames, zero without a pool
         */
        public int getFramePoolFree() {
            return framePoolFree;
        }

        /**
         * Returns the configured swap-slot count
         *
         * @return the configured swap-slot count
         */
        public int getSwapSlots() {
            return swapSlots;
        }

        /**
         * Returns the process-table limit
         *
         * @return the process-table limit
         */
        public int getMaxProcesses() {
            return maxProcesses;
        }

        /**
         * Returns the technical name of the installed scheduler
         *
         * @return the technical name of the installed scheduler
         */
        public String getSchedulerName() {
            return schedulerName;
        }

        /**
         * Returns the technical page-fault handler name, or an empty string
         *
         * @return the technical page-fault handler name, or an empty string
         */
        public String getPageFaultHandlerName() {
            return pageFaultHandlerName;
        }

        /**
         * Returns the Java page-fault handler's fault count
         *
         * @return the Java page-fault handler's fault count
         */
        public long getPageFaultCount() {
            return pageFaultCount;
        }

        /**
         * Returns whether the timer is enabled
         *
         * @return whether the timer is enabled
         */
        public boolean isTimerEnabled() {
            return timerEnabled;
        }

        /**
         * Returns the timer reload value
         *
         * @return the timer reload value
         */
        public int getTimerReload() {
            return timerReload;
        }

        /**
         * Returns the timer's raw remaining counter
         *
         * @return the counter value from this snapshot
         */
        public int getTimerCounter() {
            return timerCounter;
        }

        /**
         * Returns the number of characters in the console backlog
         *
         * @return the number of characters in the console backlog
         */
        public int getConsoleOutputCount() {
            return consoleOutputCount;
        }

        /**
         * Returns the console status register
         *
         * @return the status value from this snapshot
         */
        public int getConsoleStatus() {
            return consoleStatus;
        }

        /**
         * Returns the swap device's status register
         *
         * @return the swap device's status register
         */
        public int getSwapStatus() {
            return swapStatus;
        }

        /**
         * Returns the swap slot register
         *
         * @return the selected slot from this snapshot
         */
        public int getSwapSlot() {
            return swapSlot;
        }

        /**
         * Returns the swap physical-frame register
         *
         * @return the selected frame address from this snapshot
         */
        public int getSwapFrame() {
            return swapFrame;
        }

        /**
         * Returns an immutable list of process snapshots
         *
         * @return an immutable list of process snapshots
         */
        public List<ProcessSnapshot> getProcesses() {
            return processes;
        }

        /**
         * Returns the captured value of one Teneon T386-SX register.
         *
         * @param id the register identifier, not {@code null}
         * @return the register value from this snapshot
         * @throws IllegalArgumentException if the identifier is unknown
         */
        public int getRegister(RegisterId id) {
            if (id == null || !registers.containsKey(id)) {
                throw new IllegalArgumentException("unknown register: " + id);
            }
            return registers.get(id);
        }
    }
}
