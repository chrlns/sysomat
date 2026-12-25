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
package pub.source.sysomat.lang;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessContext;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;
import pub.source.sysomat.scheduler.RoundRobinScheduler;
import pub.source.sysomat.scheduler.Scheduler;
import pub.source.sysomat.stats.ProcessTiming;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The full machine snapshot of task T5.4: everything that decides
 * what the machine does next — CPU registers and state, RAM, the TLB,
 * the devices (timer, console, swap), the kernel (process table,
 * timing records, scheduler rotation) and the loader configuration —
 * in one portable byte sequence.
 *
 * <p>Restoring a snapshot rebuilds an equivalent machine:
 * {@code save(loader)} followed by {@code restore(bytes)} yields a
 * loader whose next step produces the same event as the original
 * (AGENTS.md section 4.7 determinism). The format is versioned; a
 * wrong magic or version is refused with an
 * {@link IllegalArgumentException}.</p>
 *
 * <p>The class is headless and uses no forbidden API (AGENTS.md
 * section 3.2): it serializes to and from a byte array; file access
 * belongs to the UI module.</p>
 */
public final class MachineSnapshot {

    /** Magic of the snapshot form, ASCII "SYSS". */
    public static final int MAGIC = 0x53595353;
    /** Version of the original snapshot form. */
    public static final int VERSION = 1;
    /** Version of the session snapshot with pool and retained programs. */
    public static final int SESSION_VERSION = 2;

    private static final int MAX_PROGRAM_COUNT = 100_000;
    private static final int MAX_COLLECTION_COUNT = 1_000_000;
    private static final int MAX_PROGRAM_BYTES = 256 * 1024 * 1024;
    private static final int MAX_STATE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_STRATEGY_UTF_BYTES = 32;
    private static final int MIN_RAM_SIZE = 1024 * 1024;
    /** Bytes in one serialized process record (15 integers). */
    private static final int PROCESS_RECORD_BYTES = 15 * 4;
    /** Bytes in one serialized timing record. */
    private static final int TIMING_RECORD_BYTES = 3 * 4 + 3 * 8 + 2 * 4;

    private MachineSnapshot() {
    }

    /**
     * Saves the whole machine behind the loader.
     *
     * @param loader the machine to save, not {@code null}
     * @return the portable byte sequence
     */
    public static byte[] save(Loader loader) {
        return write(loader, VERSION);
    }

    /**
     * Saves a machine for a GUI session. Unlike {@link #save(Loader)}, this
     * version also carries the frame-pool configuration, the Java FIFO
     * replacement setting and retained program images needed after a session
     * restore. Legacy LRU/Clock strategy names are migrated to FIFO when read.
     * The original snapshot format remains unchanged for existing callers.
     *
     * @param loader the machine to save, not {@code null}
     * @return the portable session snapshot bytes
     */
    public static byte[] saveForSession(Loader loader) {
        return write(loader, SESSION_VERSION);
    }

    private static byte[] write(Loader loader, int version) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        try {
            // configuration
            out.writeInt(MAGIC);
            out.writeInt(version);
            out.writeInt(loader.getRamSize());
            out.writeInt(loader.getSwap().getSlotCount());
            out.writeInt(loader.getKernel().getTable().getMaxProcesses());
            if (version == SESSION_VERSION) {
                // The session form starts with the hardware configuration
                // needed to reconstruct a pooled loader before raw RAM.
                int framePoolSize = loader.getFramePool() == null ? 0
                        : loader.getFramePool().getCapacity() * Mmu.PAGE_SIZE;
                out.writeInt(framePoolSize);
                // Keep the version-2 field but always persist the only
                // supported Java strategy, including for legacy loaders.
                out.writeUTF(ReplacementStrategy.FIFO.name());
            }
            // RAM
            byte[] ram = loader.getMemory().dump();
            out.writeInt(ram.length);
            out.write(ram);
            // register file
            byte[] registers = loader.getRegisters().toBytes();
            out.writeInt(registers.length);
            out.write(registers);
            // CPU state
            out.writeInt(loader.getCpu().getState().ordinal());
            out.writeLong(loader.getCpu().getLogicalTime());
            int[] pending = loader.getCpu().getPendingInterrupts();
            out.writeInt(pending.length);
            for (int vector : pending) {
                out.writeInt(vector);
            }
            out.writeBoolean(loader.getCpu().isPendingCrashAfterIret());
            List<Integer> breakpoints = loader.getCpu().getBreakpoints();
            out.writeInt(breakpoints.size());
            for (int address : breakpoints) {
                out.writeInt(address);
            }
            // timer
            out.writeInt(loader.getTimer().getReload());
            out.writeBoolean(loader.getTimer().isEnabled());
            out.writeInt(loader.getTimer().getCounter());
            // console
            List<Integer> output = loader.getConsole().getOutput();
            out.writeInt(output.size());
            for (int value : output) {
                out.writeInt(value);
            }
            // swap
            byte[] storage = loader.getSwap().dumpStorage();
            out.writeInt(loader.getSwap().getSlot());
            out.writeInt(loader.getSwap().getFrame());
            out.writeInt(loader.getSwap().getStatus());
            out.writeInt(storage.length);
            out.write(storage);
            // TLB
            Tlb tlb = loader.getMmu().getTlb();
            out.writeInt(tlb.getCapacity());
            out.writeInt(tlb.getNextInsert());
            out.writeInt(tlb.getCurrentCr3());
            out.writeBoolean(tlb.isCr3Loaded());
            out.writeLong(tlb.getHitCount());
            out.writeLong(tlb.getMissCount());
            out.writeLong(tlb.getFlushCount());
            out.writeLong(tlb.getEvictionCount());
            for (int i = 0; i < tlb.getCapacity(); i++) {
                Tlb.Entry entry = tlb.getEntry(i);
                out.writeBoolean(entry.isValid());
                if (entry.isValid()) {
                    out.writeInt(entry.getVirtualPage());
                    out.writeInt(entry.getFrame());
                    out.writeInt(entry.getLeafEntry());
                    out.writeInt(entry.getLeafAddress());
                }
            }
            // kernel: process table
            out.writeInt(loader.getKernel().getRunning() == null
                    ? -1 : loader.getKernel().getRunning().getPid());
            List<Process> processes = loader.getKernel().getTable().getAll();
            out.writeInt(processes.size());
            for (Process process : processes) {
                ProcessContext context = process.getContext();
                out.writeInt(process.getPid());
                out.writeInt(process.getState().ordinal());
                out.writeInt(process.getExitCode());
                out.writeInt(process.getFaultVector());
                out.writeInt(process.getSleepTicks());
                out.writeInt(context.getEax());
                out.writeInt(context.getEbx());
                out.writeInt(context.getEcx());
                out.writeInt(context.getEdx());
                out.writeInt(context.getEbp());
                out.writeInt(context.getEsp());
                out.writeInt(context.getEip());
                out.writeInt(context.getEflags());
                out.writeInt(context.getCr3());
                out.writeInt(context.getKsp());
            }
            // kernel: timing records
            List<ProcessTiming> timings =
                    loader.getKernel().getTimingTracker().getAll();
            out.writeInt(timings.size());
            for (ProcessTiming timing : timings) {
                out.writeInt(timing.getPid());
                out.writeInt(timing.getSubmittedAt());
                out.writeInt(timing.getFirstDispatchAt());
                out.writeInt(timing.getFinishedAt());
                out.writeLong(timing.getRunTicks());
                out.writeLong(timing.getWaitTicks());
                out.writeLong(timing.getBlockedTicks());
                out.writeInt(timing.getDispatchCount());
                out.writeInt(timing.getSinceMark());
            }
            // scheduler rotation (round robin only). For a session with a
            // guest scheduler, retain the fallback's rotation as well.
            Scheduler scheduler = loader.getKernel().getScheduler();
            RoundRobinScheduler roundRobin = scheduler
                    instanceof RoundRobinScheduler rr ? rr : null;
            if (version == SESSION_VERSION && scheduler instanceof GuestScheduler guest
                    && guest.getFallback() instanceof RoundRobinScheduler fallback) {
                roundRobin = fallback;
            }
            out.writeInt(roundRobin == null ? -1 : roundRobin.getLastPicked());
            // loader reconstruction state
            out.writeInt(loader.getIdtFrame());
            out.writeInt(loader.getParkFrame());
            out.writeInt(loader.getAllocatorNext());
            Map<Integer, Integer> shared = loader.getSharedTablesCopy();
            out.writeInt(shared.size());
            for (Map.Entry<Integer, Integer> entry : shared.entrySet()) {
                out.writeInt(entry.getKey());
                out.writeInt(entry.getValue());
            }
            if (version == SESSION_VERSION) {
                // Retain program images for an explicit pool rebuild after a
                // session restore. BinaryFormat carries segments and entry.
                List<Program> programs = loader.getRetainedPrograms();
                out.writeInt(programs.size());
                for (Program program : programs) {
                    byte[] image = BinaryFormat.write(program);
                    out.writeInt(image.length);
                    out.write(image);
                }
                byte[] poolState = loader.getFramePool() == null
                        ? new byte[0] : loader.getFramePool().saveState();
                out.writeInt(poolState.length);
                out.write(poolState);
                byte[] handlerState = loader.getPageFaultHandler() == null
                        ? new byte[0]
                        : loader.getPageFaultHandler().saveState();
                out.writeInt(handlerState.length);
                out.write(handlerState);
                boolean guestScheduler = scheduler instanceof GuestScheduler;
                out.writeBoolean(guestScheduler);
                if (guestScheduler) {
                    out.writeInt(((GuestScheduler) scheduler)
                            .getFunctionAddress());
                }
                boolean guestVictim = loader.getPageFaultHandler() != null
                        && loader.getPageFaultHandler().getVictimSelector()
                                instanceof GuestVictimSelector;
                out.writeBoolean(guestVictim);
                if (guestVictim) {
                    out.writeInt(((GuestVictimSelector) loader
                            .getPageFaultHandler().getVictimSelector())
                            .getFunctionAddress());
                }
                out.writeInt(loader.getUpcallScratchFrame());
                out.writeInt(loader.getSwapSlotCursor());
            }
        } catch (IOException e) {
            // A ByteArrayOutputStream never fails; this cannot happen.
            throw new IllegalStateException("snapshot serialization failed", e);
        }
        return bytes.toByteArray();
    }

    /**
     * Restores a machine from {@link #save(Loader)} data.
     *
     * @param data the byte sequence
     * @return an equivalent loader, ready to run
     * @throws IllegalArgumentException if the data is malformed or of
     *         an unknown version
     */
    public static Loader restore(byte[] data) {
        if (data == null) {
            throw new IllegalArgumentException("snapshot data must not be null");
        }
        DataInputStream in = new DataInputStream(
                new java.io.ByteArrayInputStream(data));
        try {
            int magic = in.readInt();
            int version = in.readInt();
            if (magic != MAGIC
                    || (version != VERSION && version != SESSION_VERSION)) {
                throw new IllegalArgumentException(
                        "unknown snapshot format: magic=0x"
                                + Integer.toHexString(magic)
                                + " version=" + version);
            }
            int ramSize = in.readInt();
            int swapSlots = in.readInt();
            int maxProcesses = in.readInt();
            checkConfiguration(ramSize, swapSlots, maxProcesses, 0,
                    data.length);
            int framePoolSize = 0;
            ReplacementStrategy replacementStrategy = ReplacementStrategy.FIFO;
            if (version == SESSION_VERSION) {
                framePoolSize = in.readInt();
                replacementStrategy = readReplacementStrategy(in);
                checkConfiguration(ramSize, swapSlots, maxProcesses,
                        framePoolSize, data.length);
            }
            // The configuration is checked before constructing the loader:
            // a malformed header must not trigger a large RAM or swap
            // allocation before the input has been validated.
            Loader loader = new Loader(ramSize, swapSlots, maxProcesses,
                    framePoolSize);
            if (loader.getPageFaultHandler() != null) {
                loader.getPageFaultHandler().setReplacementStrategy(
                        replacementStrategy);
            }

            byte[] ram = readExactByteArray(in, ramSize);
            loader.getMemory().load(ram);

            byte[] registers = readExactByteArray(in, Registers.SERIAL_SIZE);
            loader.getRegisters().restoreFrom(registers);

            loader.getCpu().restoreState(readEnum(in, CpuState.values()));
            loader.getCpu().setLogicalTime(in.readLong());
            int pendingCount = readCount(in, 256, 4);
            int[] pending = new int[pendingCount];
            for (int i = 0; i < pendingCount; i++) {
                pending[i] = in.readInt();
            }
            loader.getCpu().restorePendingInterrupts(pending);
            loader.getCpu().setPendingCrashAfterIret(in.readBoolean());
            int breakpointCount = readCount(in, MAX_COLLECTION_COUNT, 4);
            List<Integer> breakpoints = new ArrayList<>();
            for (int i = 0; i < breakpointCount; i++) {
                breakpoints.add(in.readInt());
            }
            loader.getCpu().restoreBreakpoints(breakpoints);

            loader.getTimer().setReload(in.readInt());
            loader.getTimer().setEnabled(in.readBoolean());
            loader.getTimer().setCounter(in.readInt());

            int outputCount = readCount(in, MAX_COLLECTION_COUNT, 4);
            List<Integer> output = new ArrayList<>();
            for (int i = 0; i < outputCount; i++) {
                output.add(in.readInt());
            }
            loader.getConsole().restoreOutput(output);

            int swapSlot = in.readInt();
            int swapFrame = in.readInt();
            int swapStatus = in.readInt();
            int storageSize = swapSlots * SwapDevice.PAGE_SIZE;
            byte[] storage = readExactByteArray(in, storageSize);
            loader.getSwap().restoreRegisters(swapSlot, swapFrame,
                    swapStatus, storage);

            Tlb tlb = loader.getMmu().getTlb();
            int capacity = in.readInt();
            if (capacity != tlb.getCapacity()) {
                throw new IllegalArgumentException(
                        "TLB capacity mismatch: snapshot " + capacity
                                + ", machine " + tlb.getCapacity());
            }
            int nextInsert = in.readInt();
            int currentCr3 = in.readInt();
            boolean cr3Loaded = in.readBoolean();
            long hits = in.readLong();
            long misses = in.readLong();
            long flushes = in.readLong();
            long evictions = in.readLong();
            for (int i = 0; i < capacity; i++) {
                if (in.readBoolean()) {
                    tlb.restoreEntry(i, in.readInt(), in.readInt(),
                            in.readInt(), in.readInt(), true);
                }
            }
            tlb.restoreCounters(nextInsert, currentCr3, cr3Loaded,
                    hits, misses, flushes, evictions);

            // process table: reset, then rebuild in PID order
            loader.getKernel().reset();
            int runningPid = in.readInt();
            int processCount = readCount(in, maxProcesses,
                    PROCESS_RECORD_BYTES);
            Process running = null;
            for (int i = 0; i < processCount; i++) {
                int pid = in.readInt();
                ProcessState state = readEnum(in, ProcessState.values());
                int exitCode = in.readInt();
                int faultVector = in.readInt();
                int sleepTicks = in.readInt();
                ProcessContext context = new ProcessContext();
                context.setEax(in.readInt());
                context.setEbx(in.readInt());
                context.setEcx(in.readInt());
                context.setEdx(in.readInt());
                context.setEbp(in.readInt());
                context.setEsp(in.readInt());
                context.setEip(in.readInt());
                context.setEflags(in.readInt());
                context.setCr3(in.readInt());
                context.setKsp(in.readInt());
                Process process = loader.getKernel().getTable().add(context);
                if (process.getPid() != pid) {
                    throw new IllegalArgumentException(
                            "snapshot process order broken: expected pid "
                                    + pid + ", got " + process.getPid());
                }
                process.setState(state);
                process.setExitCode(exitCode);
                process.setFaultVector(faultVector);
                process.setSleepTicks(sleepTicks);
                loader.getKernel().getBootInfo().setCr3(pid, context.getCr3());
                if (pid == runningPid) {
                    running = process;
                }
            }
            loader.getKernel().getTable().setRunning(running);

            int timingCount = readCount(in, MAX_COLLECTION_COUNT,
                    TIMING_RECORD_BYTES);
            for (int i = 0; i < timingCount; i++) {
                int pid = in.readInt();
                loader.getKernel().getTimingTracker().restoreTiming(pid,
                        in.readInt(), in.readInt(), in.readInt(),
                        in.readLong(), in.readLong(), in.readLong(),
                        in.readInt(), in.readInt());
            }

            int lastPicked = in.readInt();
            if (loader.getKernel().getScheduler()
                    instanceof RoundRobinScheduler && lastPicked != -1) {
                ((RoundRobinScheduler) loader.getKernel().getScheduler())
                        .setLastPicked(lastPicked);
            }

            loader.restoreSharedPages(in.readInt(), in.readInt());
            loader.restoreAllocatorNext(in.readInt());
            int sharedCount = readCount(in, MAX_COLLECTION_COUNT, 8);
            Map<Integer, Integer> shared = new HashMap<>();
            for (int i = 0; i < sharedCount; i++) {
                shared.put(in.readInt(), in.readInt());
            }
            loader.restoreSharedTables(shared);

            boolean restoreGuestScheduler = false;
            int restoredSchedulerAddress = -1;
            boolean restoreGuestVictim = false;
            int restoredVictimAddress = -1;
            int restoredUpcallScratchFrame = -1;
            int restoredSwapSlotCursor = 0;
            if (version == SESSION_VERSION) {
                int programCount = readCount(in, MAX_PROGRAM_COUNT, 16);
                List<Program> retained = new ArrayList<>();
                for (int i = 0; i < programCount; i++) {
                    byte[] image = readByteArray(in, MAX_PROGRAM_BYTES);
                    retained.add(BinaryFormat.read(image));
                }
                loader.restoreRetainedPrograms(retained);
                byte[] poolState = readByteArray(in, MAX_STATE_BYTES);
                if (loader.getFramePool() != null && poolState.length > 0) {
                    loader.getFramePool().restoreState(poolState);
                }
                byte[] handlerState = readByteArray(in, MAX_STATE_BYTES);
                if (loader.getPageFaultHandler() != null
                        && handlerState.length > 0) {
                    loader.getPageFaultHandler().restoreState(handlerState);
                }
                restoreGuestScheduler = in.readBoolean();
                if (restoreGuestScheduler) {
                    restoredSchedulerAddress = in.readInt();
                }
                restoreGuestVictim = in.readBoolean();
                if (restoreGuestVictim) {
                    restoredVictimAddress = in.readInt();
                }
                restoredUpcallScratchFrame = in.readInt();
                restoredSwapSlotCursor = in.readInt();
            }

            loader.restoreUpcallScratchPage(restoredUpcallScratchFrame);
            loader.restoreSwapSlotCursor(restoredSwapSlotCursor);
            // the fresh CPU has no handlers yet
            loader.registerKernelHandlers();
            if (restoreGuestScheduler) {
                loader.getKernel().setScheduler(new GuestScheduler(
                        loader.getKernel(), loader.getKernel().getScheduler(),
                        restoredSchedulerAddress));
            }
            if (restoreGuestVictim && loader.getPageFaultHandler() != null) {
                loader.getPageFaultHandler().setVictimSelector(
                        new GuestVictimSelector(loader.getKernel(),
                                restoredVictimAddress));
            }
            return loader;
        } catch (IOException e) {
            throw new IllegalArgumentException("snapshot truncated", e);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            // Nested formats and machine restore methods use different
            // runtime exception types. At this boundary they all describe
            // malformed input and must have one stable contract.
            throw new IllegalArgumentException("malformed snapshot", e);
        }
    }

    /** Checks header values before any machine-sized allocation is made. */
    private static void checkConfiguration(int ramSize, int swapSlots,
            int maxProcesses, int framePoolSize, int dataLength) {
        if (ramSize < MIN_RAM_SIZE || ramSize > PhysicalMemory.MAX_SIZE
                || ramSize > dataLength) {
            throw new IllegalArgumentException("implausible RAM size: " + ramSize);
        }
        // Every swap slot occupies one page in the snapshot. This also
        // prevents an overflowing slotCount * PAGE_SIZE allocation.
        if (swapSlots < 1
                || swapSlots > dataLength / SwapDevice.PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "implausible swap slot count: " + swapSlots);
        }
        if (maxProcesses < 1 || maxProcesses > BootInfo.MAX_PROCESS_LIMIT) {
            throw new IllegalArgumentException(
                    "implausible process limit: " + maxProcesses);
        }
        if (framePoolSize < 0
                || (framePoolSize & (Mmu.PAGE_SIZE - 1)) != 0
                || (long) framePoolSize + MIN_RAM_SIZE > ramSize) {
            throw new IllegalArgumentException(
                    "implausible frame pool size: " + framePoolSize);
        }
    }

    /** Reads a bounded enum ordinal without exposing values()[ordinal]. */
    private static <E extends Enum<E>> E readEnum(DataInputStream in,
            E[] values) throws IOException {
        int ordinal = in.readInt();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException(
                    "invalid enum ordinal: " + ordinal);
        }
        return values[ordinal];
    }

    /**
     * Reads a current or legacy strategy name. LRU and Clock session
     * snapshots remain readable but migrate to the FIFO-only Java handler.
     */
    private static ReplacementStrategy readReplacementStrategy(
            DataInputStream in) throws IOException {
        String name = readUtf(in, MAX_STRATEGY_UTF_BYTES);
        if (name.equals(ReplacementStrategy.FIFO.name())
                || name.equals("LRU") || name.equals("CLOCK")) {
            return ReplacementStrategy.FIFO;
        }
        throw new IllegalArgumentException(
                "unknown replacement strategy: " + name);
    }

    /**
     * Reads a UTF value only after checking its two-byte length prefix.
     * The mark/reset keeps the actual modified-UTF decoding in readUTF.
     */
    private static String readUtf(DataInputStream in, int maximum)
            throws IOException {
        if (in.available() < 2) {
            throw new EOFException("truncated UTF length");
        }
        in.mark(2);
        int length = in.readUnsignedShort();
        in.reset();
        if (length > maximum || length + 2 > in.available()) {
            throw new IllegalArgumentException("implausible UTF length: " + length);
        }
        return in.readUTF();
    }

    /**
     * Reads a collection count and proves that the remaining input can
     * contain at least {@code minimumEntryBytes} per element. This bounds
     * both loops and any collection allocated from the count.
     */
    private static int readCount(DataInputStream in, int maximum,
            int minimumEntryBytes) throws IOException {
        int count = in.readInt();
        if (minimumEntryBytes < 1 || count < 0 || count > maximum
                || count > in.available() / minimumEntryBytes) {
            throw new IllegalArgumentException(
                    "implausible snapshot count: " + count);
        }
        return count;
    }

    /** Reads a byte array whose exact length is part of the format. */
    private static byte[] readExactByteArray(DataInputStream in, int expected)
            throws IOException {
        int length = in.readInt();
        if (expected < 0 || length != expected || length > in.available()) {
            throw new IllegalArgumentException(
                    "invalid byte array length: " + length
                            + ", expected " + expected);
        }
        return readBytes(in, length);
    }

    /** Reads a bounded nested byte array without trusting its length. */
    private static byte[] readByteArray(DataInputStream in, int maximum)
            throws IOException {
        int length = in.readInt();
        if (length < 0 || length > maximum || length > in.available()) {
            throw new IllegalArgumentException(
                    "implausible byte array length: " + length);
        }
        return readBytes(in, length);
    }

    private static byte[] readBytes(DataInputStream in, int length)
            throws IOException {
        byte[] value = new byte[length];
        in.readFully(value);
        return value;
    }
}
