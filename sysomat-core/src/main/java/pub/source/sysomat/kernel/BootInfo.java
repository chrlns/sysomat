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

import pub.source.sysomat.machine.PhysicalMemory;

/**
 * The boot-info page of task T5.1 (AGENTS.md section 4.4): one physical
 * page at {@link #FRAME} that tells the kernel side — and later a guest
 * page-fault handler (AGENTS.md section 3.3) — the machine's shape: the
 * frame pool, the swap capacity, the process limit and the page
 * directory of every process. All values are 32-bit little-endian
 * words.
 *
 * <pre>
 * offset 0x00  pool start (physical address of the first free frame)
 * offset 0x04  pool size in bytes
 * offset 0x08  number of swap slots
 * offset 0x0C  maximum number of processes
 * offset 0x10  first process identifier (1)
 * offset 0x14  page directory per process: cr3[pid] at 0x14 + pid * 4,
 *              0 when the process does not exist
 * </pre>
 *
 * <p>The page holds process entries for pid {@code 0..maxProcesses},
 * which bounds the maximum process count to
 * {@code (4096 - 0x14) / 4 - 1 = 1018}. The swap and process limits are
 * additionally retained in Java fields: ring-0 code can corrupt the page,
 * but cannot change the simulator's authoritative configuration.</p>
 */
public class BootInfo {

    /** The physical frame of the boot-info page. */
    public static final int FRAME = 0x1000;
    /** Offset of the pool start. */
    public static final int POOL_START = 0x00;
    /** Offset of the pool size. */
    public static final int POOL_SIZE = 0x04;
    /** Offset of the swap slot count. */
    public static final int SWAP_SLOTS = 0x08;
    /** Offset of the maximum process count. */
    public static final int MAX_PROCESSES = 0x0C;
    /** Offset of the first process identifier. */
    public static final int FIRST_PID = 0x10;
    /** Offset of the per-process page-directory table. */
    public static final int CR3_TABLE = 0x14;
    /** The largest process count that fits the page. */
    public static final int MAX_PROCESS_LIMIT = 1018;
    /** The default maximum process count. */
    public static final int DEFAULT_MAX_PROCESSES = 64;

    private final PhysicalMemory memory;
    /** Java-owned swap configuration; the page itself is guest-writable. */
    private int swapSlots;
    /** Java-owned process limit; the page itself is guest-writable. */
    private int maxProcesses;

    /**
     * Creates the view on the boot-info page in the given physical
     * memory.
     *
     * @param memory the physical memory, not {@code null}
     * @throws IllegalArgumentException if {@code memory} is {@code null}
     */
    public BootInfo(PhysicalMemory memory) {
        if (memory == null) {
            throw new IllegalArgumentException("memory must not be null");
        }
        this.memory = memory;
    }

    /**
     * Writes the fixed header of the page and clears the process table.
     *
     * @param poolStart    the physical address of the first free frame
     * @param poolSize     the pool size in bytes
     * @param swapSlots    the number of swap slots
     * @param maxProcesses the maximum process count
     */
    public void writeHeader(int poolStart, int poolSize, int swapSlots,
            int maxProcesses) {
        if (swapSlots < 1) {
            throw new IllegalArgumentException(
                    "swapSlots out of range: " + swapSlots);
        }
        if (maxProcesses < 1 || maxProcesses > MAX_PROCESS_LIMIT) {
            throw new IllegalArgumentException(
                    "maxProcesses out of range: " + maxProcesses);
        }
        this.swapSlots = swapSlots;
        this.maxProcesses = maxProcesses;
        memory.writeWord(FRAME + POOL_START, poolStart);
        memory.writeWord(FRAME + POOL_SIZE, poolSize);
        memory.writeWord(FRAME + SWAP_SLOTS, swapSlots);
        memory.writeWord(FRAME + MAX_PROCESSES, maxProcesses);
        memory.writeWord(FRAME + FIRST_PID, 1);
        for (int pid = 0; pid <= maxProcesses; pid++) {
            memory.writeWord(FRAME + CR3_TABLE + pid * 4, 0);
        }
    }

    /**
     * Reads the pool start from the page.
     *
     * @return the physical address of the first free frame
     */
    public int getPoolStart() {
        return memory.readWord(FRAME + POOL_START);
    }

    /**
     * Reads the pool size from the page.
     *
     * @return the pool size in bytes
     */
    public int getPoolSize() {
        return memory.readWord(FRAME + POOL_SIZE);
    }

    /**
     * Returns the Java-owned swap slot count. Guest code can corrupt the
     * corresponding page word, but cannot change this configuration.
     *
     * @return the configured number of swap slots
     */
    public int getSwapSlots() {
        return swapSlots;
    }

    /**
     * Returns the Java-owned maximum process count. Guest code can corrupt
     * the corresponding page word, but cannot change this configuration.
     *
     * @return the configured maximum process count
     */
    public int getMaxProcesses() {
        return maxProcesses;
    }

    /**
     * Reads the first process identifier from the page.
     *
     * @return the first process identifier (1)
     */
    public int getFirstPid() {
        return memory.readWord(FRAME + FIRST_PID);
    }

    /**
     * Records the page directory of a process.
     *
     * @param pid the process identifier, at most {@link #getMaxProcesses()}
     * @param cr3 the physical page-directory base
     */
    public void setCr3(int pid, int cr3) {
        if (pid < 1 || pid > getMaxProcesses()) {
            throw new IllegalArgumentException("pid out of range: " + pid);
        }
        memory.writeWord(FRAME + CR3_TABLE + pid * 4, cr3);
    }

    /**
     * Reads the page directory of a process from the page.
     *
     * @param pid the process identifier
     * @return the page-directory base, 0 when the process does not exist
     */
    public int getCr3(int pid) {
        if (pid < 1 || pid > getMaxProcesses()) {
            throw new IllegalArgumentException("pid out of range: " + pid);
        }
        return memory.readWord(FRAME + CR3_TABLE + pid * 4);
    }
}