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

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
import pub.source.sysomat.machine.mmu.Mmu;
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
    private volatile int lastTlbHitVirtualPage = -1;

    private final Tlb.TlbListener tlbListener =
            new OverviewTlbListener(this);

    /** Weak listener avoiding a loader-to-model strong reference cycle. */
    private static final class OverviewTlbListener implements Tlb.TlbListener {
        private final WeakReference<SystemOverviewModel> model;

        private OverviewTlbListener(SystemOverviewModel model) {
            this.model = new WeakReference<>(model);
        }

        @Override
        public void onTlbHit(int virtualPage) {
            SystemOverviewModel overview = model.get();
            if (overview != null) {
                overview.lastTlbHitVirtualPage = virtualPage;
            }
        }

        @Override
        public void onTlbFlush() {
            SystemOverviewModel overview = model.get();
            if (overview != null) {
                overview.lastTlbHitVirtualPage = -1;
            }
        }

        @Override
        public void onTlbEvict(int virtualPage) {
            SystemOverviewModel overview = model.get();
            if (overview != null
                    && overview.lastTlbHitVirtualPage == virtualPage) {
                overview.lastTlbHitVirtualPage = -1;
            }
        }
    }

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
        if (this.loader != null) {
            this.loader.getMmu().getTlb().removeTlbListener(tlbListener);
        }
        this.loader = loader;
        lastTlbHitVirtualPage = -1;
        loader.getMmu().getTlb().addTlbListener(tlbListener);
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

    private Snapshot capture(Loader loader) {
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
                loader.getConsole().getOutput().size(),
                loader.getSwap().getStatus(),
                processes, registerValues,
                HardwareSnapshot.capture(loader, tlb, lastTlbHitVirtualPage));
    }

    private static String typeName(Object value) {
        String name = value.getClass().getSimpleName();
        return name.isEmpty() ? value.getClass().getName() : name;
    }

    private static final int RAM_MODULE_COUNT = 4;

    /** Additional immutable values needed by the hardware illustrations. */
    private static final class HardwareSnapshot {
        private final List<RamModuleSnapshot> ramModules;
        private final List<TlbEntrySnapshot> tlbEntries;
        private final int tlbNextInsert;
        private final int tlbCr3;
        private final boolean tlbCr3Loaded;
        private final long tlbFlushes;
        private final long tlbEvictions;
        private final int lastTlbHitVirtualPage;
        private final int timerCounter;
        private final int consoleStatus;
        private final int swapSlot;
        private final int swapFrame;

        private HardwareSnapshot(List<RamModuleSnapshot> ramModules,
                List<TlbEntrySnapshot> tlbEntries, int tlbNextInsert,
                int tlbCr3, boolean tlbCr3Loaded, long tlbFlushes,
                long tlbEvictions, int lastTlbHitVirtualPage,
                int timerCounter, int consoleStatus, int swapSlot,
                int swapFrame) {
            this.ramModules = List.copyOf(ramModules);
            this.tlbEntries = List.copyOf(tlbEntries);
            this.tlbNextInsert = tlbNextInsert;
            this.tlbCr3 = tlbCr3;
            this.tlbCr3Loaded = tlbCr3Loaded;
            this.tlbFlushes = tlbFlushes;
            this.tlbEvictions = tlbEvictions;
            this.lastTlbHitVirtualPage = lastTlbHitVirtualPage;
            this.timerCounter = timerCounter;
            this.consoleStatus = consoleStatus;
            this.swapSlot = swapSlot;
            this.swapFrame = swapFrame;
        }

        static HardwareSnapshot capture(Loader loader, Tlb tlb,
                int lastHitVirtualPage) {
            List<TlbEntrySnapshot> entries =
                    new ArrayList<>(tlb.getCapacity());
            for (int slot = 0; slot < tlb.getCapacity(); slot++) {
                Tlb.Entry entry = tlb.getEntry(slot);
                entries.add(new TlbEntrySnapshot(slot, entry.isValid(),
                        entry.getVirtualPage(), entry.getVirtualPage() << 12,
                        entry.getFrame(), entry.getLeafEntry(),
                        entry.getLeafAddress()));
            }
            return new HardwareSnapshot(captureRamModules(loader), entries,
                    tlb.getNextInsert(), tlb.getCurrentCr3(),
                    tlb.isCr3Loaded(), tlb.getFlushCount(),
                    tlb.getEvictionCount(), lastHitVirtualPage,
                    loader.getTimer().getCounter(),
                    loader.getConsole().readRegister(
                            ConsoleDevice.REG_STATUS),
                    loader.getSwap().getSlot(), loader.getSwap().getFrame());
        }

        private static List<RamModuleSnapshot> captureRamModules(
                Loader loader) {
            int ramSize = loader.getRamSize();
            int frameCount = RamFrameAccounting.frameCount(ramSize);
            if (frameCount == 0) {
                return List.of();
            }
            int[] moduleCapacities = new int[RAM_MODULE_COUNT];
            int[] freeFrames = new int[RAM_MODULE_COUNT];
            int[] usedFrames = new int[RAM_MODULE_COUNT];
            int[] poolUsedFrames = new int[RAM_MODULE_COUNT];
            for (int frame = 0; frame < frameCount; frame++) {
                int module = (int) ((long) frame * RAM_MODULE_COUNT
                        / frameCount);
                int frameBytes = Math.min(Mmu.PAGE_SIZE,
                        ramSize - frame * Mmu.PAGE_SIZE);
                moduleCapacities[module] += frameBytes;
            }

            FramePool pool = loader.getFramePool();
            Set<Integer> freePoolFrames = pool == null
                    ? Set.of() : new HashSet<>(pool.getFreeFrames());
            for (int frame = 0; frame < frameCount; frame++) {
                int module = (int) ((long) frame * RAM_MODULE_COUNT
                        / frameCount);
                boolean poolFrame = RamFrameAccounting.isPoolFrame(
                        frame, ramSize, pool);
                // A trailing partial frame is never allocatable, even when
                // the loader's bump allocator would report it as free.
                boolean free = RamFrameAccounting.isFrameFree(loader, pool,
                        freePoolFrames, frame, ramSize);
                if (free) {
                    freeFrames[module]++;
                } else {
                    usedFrames[module]++;
                    if (poolFrame) {
                        poolUsedFrames[module]++;
                    }
                }
            }

            List<RamModuleSnapshot> result =
                    new ArrayList<>(RAM_MODULE_COUNT);
            for (int module = 0; module < RAM_MODULE_COUNT; module++) {
                result.add(new RamModuleSnapshot(module,
                        moduleCapacities[module], freeFrames[module],
                        usedFrames[module], poolUsedFrames[module]));
            }
            return result;
        }
    }

    /** Immutable usage values of one of the four RAM modules. */
    public static final class RamModuleSnapshot {
        private final int index;
        private final int capacity;
        private final int freeFrames;
        private final int usedFrames;
        private final int poolUsedFrames;

        private RamModuleSnapshot(int index, int capacity, int freeFrames,
                int usedFrames, int poolUsedFrames) {
            this.index = index;
            this.capacity = capacity;
            this.freeFrames = freeFrames;
            this.usedFrames = usedFrames;
            this.poolUsedFrames = poolUsedFrames;
        }

        /**
         * Returns the zero-based module index.
         *
         * @return the zero-based module index
         */
        public int getIndex() {
            return index;
        }

        /**
         * Returns the module capacity in bytes.
         *
         * @return the module capacity in bytes
         */
        public int getCapacity() {
            return capacity;
        }

        /**
         * Returns the number of currently free frames.
         *
         * @return the number of currently free frames
         */
        public int getFreeFrames() {
            return freeFrames;
        }

        /**
         * Returns the allocated or reserved frame count.
         *
         * @return allocated or reserved frames; a trailing partial frame is
         *         counted as reserved
         */
        public int getUsedFrames() {
            return usedFrames;
        }

        /**
         * Returns the allocated frames belonging to the frame pool.
         *
         * @return the allocated frames belonging to the frame pool
         */
        public int getPoolUsedFrames() {
            return poolUsedFrames;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof RamModuleSnapshot)) {
                return false;
            }
            RamModuleSnapshot that = (RamModuleSnapshot) other;
            return index == that.index && capacity == that.capacity
                    && freeFrames == that.freeFrames
                    && usedFrames == that.usedFrames
                    && poolUsedFrames == that.poolUsedFrames;
        }

        @Override
        public int hashCode() {
            return Objects.hash(index, capacity, freeFrames, usedFrames,
                    poolUsedFrames);
        }
    }

    /** Immutable state of one physical TLB slot. */
    public static final class TlbEntrySnapshot {
        private final int slot;
        private final boolean valid;
        private final int virtualPage;
        private final int virtualAddress;
        private final int frame;
        private final int leafEntry;
        private final int leafAddress;

        private TlbEntrySnapshot(int slot, boolean valid, int virtualPage,
                int virtualAddress, int frame, int leafEntry,
                int leafAddress) {
            this.slot = slot;
            this.valid = valid;
            this.virtualPage = virtualPage;
            this.virtualAddress = virtualAddress;
            this.frame = frame;
            this.leafEntry = leafEntry;
            this.leafAddress = leafAddress;
        }

        /**
         * Returns the zero-based physical slot.
         *
         * @return the zero-based physical slot
         */
        public int getSlot() {
            return slot;
        }

        /**
         * Returns whether this slot contains a valid translation.
         *
         * @return whether this slot contains a valid translation
         */
        public boolean isValid() {
            return valid;
        }

        /**
         * Returns the cached virtual page number.
         *
         * @return the cached virtual page number
         */
        public int getVirtualPage() {
            return virtualPage;
        }

        /**
         * Returns the cached virtual page base address.
         *
         * @return the cached virtual page base address
         */
        public int getVirtualAddress() {
            return virtualAddress;
        }

        /**
         * Returns the cached physical frame address.
         *
         * @return the cached physical frame address
         */
        public int getFrame() {
            return frame;
        }

        /**
         * Returns the cached leaf page-table entry.
         *
         * @return the cached leaf page-table entry
         */
        public int getLeafEntry() {
            return leafEntry;
        }

        /**
         * Returns the physical address of the leaf entry.
         *
         * @return the physical address of the leaf entry
         */
        public int getLeafAddress() {
            return leafAddress;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof TlbEntrySnapshot)) {
                return false;
            }
            TlbEntrySnapshot that = (TlbEntrySnapshot) other;
            return slot == that.slot && valid == that.valid
                    && virtualPage == that.virtualPage
                    && virtualAddress == that.virtualAddress
                    && frame == that.frame && leafEntry == that.leafEntry
                    && leafAddress == that.leafAddress;
        }

        @Override
        public int hashCode() {
            return Objects.hash(slot, valid, virtualPage, virtualAddress,
                    frame, leafEntry, leafAddress);
        }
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
        private final int consoleOutputCount;
        private final int swapStatus;
        private final List<ProcessSnapshot> processes;
        private final Map<RegisterId, Integer> registers;
        private final HardwareSnapshot hardware;

        private Snapshot(CpuState cpuState, long logicalTime, int cpl,
                int eip, int cr3, boolean pagingEnabled, int runningPid,
                int ramSize, int tlbCapacity, long tlbHits, long tlbMisses,
                int framePoolCapacity, int framePoolFree, int swapSlots,
                int maxProcesses, String schedulerName,
                String pageFaultHandlerName, long pageFaultCount,
                boolean timerEnabled, int timerReload,
                int consoleOutputCount, int swapStatus,
                List<ProcessSnapshot> processes,
                Map<RegisterId, Integer> registers,
                HardwareSnapshot hardware) {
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
            this.consoleOutputCount = consoleOutputCount;
            this.swapStatus = swapStatus;
            this.processes = List.copyOf(processes);
            this.registers = Collections.unmodifiableMap(
                    new EnumMap<>(registers));
            this.hardware = hardware;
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
         * Returns the number of characters in the console backlog
         *
         * @return the number of characters in the console backlog
         */
        public int getConsoleOutputCount() {
            return consoleOutputCount;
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
         * Returns immutable usage values for the four RAM modules.
         *
         * @return RAM module snapshots in module order
         */
        public List<RamModuleSnapshot> getRamModules() {
            return hardware.ramModules;
        }

        /**
         * Returns the number of free physical frames in the configured RAM.
         *
         * @return free frame count
         */
        public int getRamFreeFrames() {
            int result = 0;
            for (RamModuleSnapshot module : hardware.ramModules) {
                result += module.getFreeFrames();
            }
            return result;
        }

        /**
         * Returns the number of allocated or reserved physical frames.
         *
         * @return used frame count
         */
        public int getRamUsedFrames() {
            int result = 0;
            for (RamModuleSnapshot module : hardware.ramModules) {
                result += module.getUsedFrames();
            }
            return result;
        }

        /**
         * Returns the number of bytes in a trailing partial RAM frame.
         *
         * @return zero for page-multiple RAM, otherwise 1 through 4095
         */
        public int getRamPartialBytes() {
            return ramSize % Mmu.PAGE_SIZE;
        }

        /**
         * Returns every physical TLB slot, including invalid slots.
         *
         * @return immutable TLB slot snapshots in slot order
         */
        public List<TlbEntrySnapshot> getTlbEntries() {
            return hardware.tlbEntries;
        }

        /**
         * Returns the FIFO insertion cursor.
         *
         * @return the next slot to be replaced
         */
        public int getTlbNextInsert() {
            return hardware.tlbNextInsert;
        }

        /**
         * Returns the CR3 value associated with the TLB.
         *
         * @return the current TLB CR3 value
         */
        public int getTlbCr3() {
            return hardware.tlbCr3;
        }

        /**
         * Returns whether a CR3 has been loaded into the TLB.
         *
         * @return {@code true} after the first CR3 load
         */
        public boolean isTlbCr3Loaded() {
            return hardware.tlbCr3Loaded;
        }

        /**
         * Returns the number of TLB flushes.
         *
         * @return flush count
         */
        public long getTlbFlushCount() {
            return hardware.tlbFlushes;
        }

        /**
         * Returns the number of TLB evictions.
         *
         * @return eviction count
         */
        public long getTlbEvictionCount() {
            return hardware.tlbEvictions;
        }

        /**
         * Returns the virtual page of the most recent observed TLB hit. If no
         * hit was observed (for example after restoring a snapshot), or the
         * hit entry was invalidated, returns {@code -1}; FIFO insertion order
         * is never used as a substitute for hit metadata.
         *
         * @return the virtual page number, or {@code -1} when no observed hit
         *         is available
         */
        public int getLastTlbHitVirtualPage() {
            return hardware.lastTlbHitVirtualPage;
        }

        /**
         * Returns the timer's raw remaining counter.
         *
         * @return the counter value from this snapshot
         */
        public int getTimerCounter() {
            return hardware.timerCounter;
        }

        /**
         * Returns the console status register.
         *
         * @return the status value from this snapshot
         */
        public int getConsoleStatus() {
            return hardware.consoleStatus;
        }

        /**
         * Returns the swap slot register.
         *
         * @return the selected slot from this snapshot
         */
        public int getSwapSlot() {
            return hardware.swapSlot;
        }

        /**
         * Returns the swap physical-frame register.
         *
         * @return the selected frame address from this snapshot
         */
        public int getSwapFrame() {
            return hardware.swapFrame;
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
