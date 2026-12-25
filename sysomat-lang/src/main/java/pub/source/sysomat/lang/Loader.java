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

import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessContext;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.T386SxCpu;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.Device;
import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.devices.TimerDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.MmuBus;
import pub.source.sysomat.scheduler.RoundRobinScheduler;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The loader of task T4.2 (AGENTS.md section 4.4): it takes loaded
 * {@link Program}s — directly or from {@link BinaryFormat} images —
 * and builds the machine around them. {@link #load(Program)} boots the
 * machine with the first program; {@link #createProcess(Program)} adds
 * further processes (task T5.1), each with its own page directory and
 * kernel stack, registered in the {@link Kernel} process table.
 *
 * <p>The virtual layout follows AGENTS.md section 4.4:</p>
 * <ul>
 *   <li>the program's segments are mapped at their own virtual
 *       addresses, user-accessible; {@code .text} is read-only, a
 *       writable segment gets the R/W bit;</li>
 *   <li>a user stack grows down from {@link #STACK_TOP_VA};</li>
 *   <li>the physical RAM is direct-mapped at {@link #KERNEL_MAP_VA} for
 *       the kernel (code, stacks, page tables);</li>
 *   <li>the device MMIO pages are mapped at their fixed addresses; only
 *       the console is user-accessible;</li>
 *   <li>the IDT ({@link #IDT_VA}) and the syscall park loop
 *       ({@link #PARK_VA}) live at fixed addresses below the
 *       conventional {@code .text} and share one physical frame each
 *       across all processes;</li>
 *   <li>the boot-info page sits at physical {@link
 *       pub.source.sysomat.kernel.BootInfo#FRAME}.</li>
 * </ul>
 *
 * <p>The kernel direct map and the MMIO mappings are machine-wide: one
 * set of shared page tables, linked into every process directory. The
 * initial state sets {@code cr0.PG}, the {@code idtr} and CPL 3; the
 * per-process {@code cr3}, {@code eip}, {@code esp}, {@code ksp} and
 * {@code eflags} come from the process context via the kernel's first
 * dispatch. The kernel's Java handlers are registered on the CPU: the
 * syscall vector {@code 0x80} (DPL 3) with the syscalls of AGENTS.md
 * section 4.6, the timer vector 32 and the fault vectors {0, 6, 13, 14}
 * (DPL 0).</p>
 *
 * <p>With a frame pool (task T6.6, constructor with
 * {@code framePoolSize}) the loader also builds the memory-management
 * side of AGENTS.md section 3.3: the pool sits at the end of the RAM,
 * writable segments start in the swap and are served by the {@link
 * PageFaultHandler} through the pool, every other page is pinned, and
 * the boot-info page reports the pool's geometry to the guest.</p>
 *
 * <p>This class is headless and uses no forbidden API (AGENTS.md
 * section 3.2); it is part of {@code sysomat-lang} and may be compiled
 * with TeaVM later.</p>
 */
public class Loader {

    /** Conventional virtual address of {@code .text} (AGENTS.md 4.4). */
    public static final int TEXT_VA = 0x00400000;
    /** The user stack grows down from this address (AGENTS.md 4.4). */
    public static final int STACK_TOP_VA = 0xBFFFF000;
    /** Base of the kernel direct map of physical RAM (AGENTS.md 4.4). */
    public static final int KERNEL_MAP_VA = 0xC0000000;
    /** The boot-info page lives here (AGENTS.md 4.4). */
    public static final int BOOT_INFO_VA = 0xC0001000;
    /** The software-interrupt vector a user program uses for syscalls. */
    public static final int SYSCALL_VECTOR = 0x80;
    /** Fixed virtual address of the shared IDT page. */
    public static final int IDT_VA = 0x003FE000;
    /** Fixed virtual address of the shared syscall park loop. */
    public static final int PARK_VA = 0x003FF000;

    private static final int DEFAULT_SWAP_SLOTS = 1024;
    private static final int DEFAULT_STACK_PAGES = 4;
    private static final int DEFAULT_KERNEL_STACK_PAGES = 2;
    /**
     * Physical page zero stays free and page one is the boot-info page;
     * loading starts at the next one.
     */
    private static final int FIRST_FRAME = 0x2000;
    /** The loader needs room for page tables, stacks and the direct map. */
    private static final int MIN_RAM_SIZE = 1024 * 1024;
    /** The first MMIO page: nothing of a kernel module may reach it. */
    private static final int MMIO_BASE = 0xF0000000;

    private final PhysicalMemory memory;
    private final DeviceSpace deviceSpace;
    private final TimerDevice timer;
    private final ConsoleDevice console;
    private final SwapDevice swap;
    private final Registers registers;
    private final MmuBus mmuBus;
    private final T386SxCpu cpu;
    private final Kernel kernel;
    private final int ramSize;
    private final int stackPages;
    private final int kernelStackPages;
    /**
     * The size of the managed frame pool in bytes, 0 without a pool
     * (task T6.6): the pool region sits at the end of the RAM.
     */
    private final int framePoolSize;
    /** The managed frame pool, {@code null} without a pool. */
    private final FramePool framePool;
    /**
     * The Java page-fault strategy of task T6.6, {@code null} without a
     * pool: it serves the faults on the swapped data pages and evicts
     * through the pool.
     */
    private final PageFaultHandler pageFaultHandler;
    /** The physical frame of the upcall scratch page, -1 before load. */
    private int upcallScratchFrame = -1;
    /** The next free swap slot for the pre-swapped data pages. */
    private int swapSlotCursor;

    private final FrameAllocator allocator =
            new FrameAllocator(FIRST_FRAME, PhysicalMemory.MAX_SIZE);
    /** Programs in process order, retained for an explicit pool rebuild. */
    private final List<Program> programs = new ArrayList<>();
    /** Machine-wide page tables: kernel direct map and MMIO pages. */
    private final Map<Integer, Integer> sharedTables = new HashMap<>();
    /** The directory the tables are being built for right now. */
    private Map<Integer, Integer> buildingTables;
    private int buildingDirectory = -1;

    private int idtFrame = -1;
    private int parkFrame = -1;
    private boolean kernelHandlersRegistered;

    /**
     * Builds a loader with the default RAM size, swap slot count and
     * process limit.
     */
    public Loader() {
        this(PhysicalMemory.DEFAULT_SIZE, DEFAULT_SWAP_SLOTS,
                pub.source.sysomat.kernel.BootInfo.DEFAULT_MAX_PROCESSES);
    }

    /**
     * Builds a loader with the default swap slot count and process
     * limit.
     *
     * @param ramSize the physical RAM size in bytes, at least 1 MiB and
     *            at most {@link PhysicalMemory#MAX_SIZE}
     */
    public Loader(int ramSize) {
        this(ramSize, DEFAULT_SWAP_SLOTS,
                pub.source.sysomat.kernel.BootInfo.DEFAULT_MAX_PROCESSES);
    }

    /**
     * Builds a loader with the default process limit.
     *
     * @param ramSize   the physical RAM size in bytes
     * @param swapSlots the number of swap slots of the swap device
     */
    public Loader(int ramSize, int swapSlots) {
        this(ramSize, swapSlots,
                pub.source.sysomat.kernel.BootInfo.DEFAULT_MAX_PROCESSES);
    }

    /**
     * Builds a loader without a managed frame pool.
     *
     * @param ramSize      the physical RAM size in bytes
     * @param swapSlots    the number of swap slots of the swap device
     * @param maxProcesses the maximum number of processes, within
     *                   {@link pub.source.sysomat.kernel.BootInfo#MAX_PROCESS_LIMIT}
     */
    public Loader(int ramSize, int swapSlots, int maxProcesses) {
        this(ramSize, swapSlots, maxProcesses, 0);
    }

    /**
     * Builds a loader with a managed frame pool (task T6.6): the top
     * {@code framePoolSize} bytes of the RAM form the pool the page
     * fault handler loads and evicts pages from, and the handler serves
     * the faults on the pre-swapped writable segments. Without a pool
     * ({@code framePoolSize == 0}) every segment stays mapped and the
     * machine behaves like before the pool existed.
     *
     * <p>The guest page-fault handler of AGENTS.md section 3.3 can
     * replace the Java strategy once a kernel module provides it; the
     * boot-info page reports the pool's geometry
     * ({@link pub.source.sysomat.kernel.BootInfo}).</p>
     *
     * @param ramSize       the physical RAM size in bytes
     * @param swapSlots     the number of swap slots of the swap device
     * @param maxProcesses  the maximum number of processes
     * @param framePoolSize the pool size in bytes, a non-negative page
     *                      multiple; the loader keeps at least
     *                      {@link #MIN_RAM_SIZE} bytes outside the pool
     * @throws IllegalArgumentException if the RAM size or the pool size
     *         is unsupported
     */
    public Loader(int ramSize, int swapSlots, int maxProcesses,
            int framePoolSize) {
        if (ramSize < MIN_RAM_SIZE || ramSize > PhysicalMemory.MAX_SIZE) {
            throw new IllegalArgumentException("unsupported RAM size: " + ramSize);
        }
        if (framePoolSize < 0 || (framePoolSize & Mmu.OFFSET_MASK) != 0) {
            throw new IllegalArgumentException(
                    "frame pool size must be a page multiple: " + framePoolSize);
        }
        if (framePoolSize > 0 && ramSize - framePoolSize < MIN_RAM_SIZE) {
            throw new IllegalArgumentException(
                    "frame pool leaves too little RAM outside: " + framePoolSize);
        }
        this.framePoolSize = framePoolSize;
        this.ramSize = ramSize;
        this.stackPages = DEFAULT_STACK_PAGES;
        this.kernelStackPages = DEFAULT_KERNEL_STACK_PAGES;
        this.memory = new PhysicalMemory(ramSize);
        int poolStart;
        int poolBytes;
        if (framePoolSize > 0) {
            poolStart = ramSize - framePoolSize;
            poolBytes = framePoolSize;
            this.allocator.setLimit(poolStart);
        } else {
            poolStart = FIRST_FRAME;
            poolBytes = ramSize - FIRST_FRAME;
            this.allocator.setLimit(ramSize);
        }
        this.deviceSpace = new DeviceSpace();
        this.timer = new TimerDevice();
        this.console = new ConsoleDevice();
        this.swap = new SwapDevice(swapSlots, memory);
        this.deviceSpace.addDevice(timer);
        this.deviceSpace.addDevice(console);
        this.deviceSpace.addDevice(swap);
        this.registers = new Registers();
        DeviceBus deviceBus = new DeviceBus(memory, deviceSpace);
        this.mmuBus = new MmuBus(deviceBus, registers);
        this.cpu = new T386SxCpu(mmuBus, deviceSpace, registers);
        // An 80386 flushes the TLB on any write of cr3 (AGENTS.md 4.4);
        // guest code has no other invalidation path, so the CPU needs
        // the TLB (task T6.6).
        this.cpu.setTlb(mmuBus.getMmu().getTlb());
        this.kernel = new Kernel(registers, memory, mmuBus.getMmu(),
                cpu, console, new RoundRobinScheduler(),
                poolStart, poolBytes,
                swapSlots, maxProcesses);
        if (framePoolSize > 0) {
            this.framePool = new FramePool(poolStart,
                    framePoolSize / Mmu.PAGE_SIZE);
            this.pageFaultHandler = new PageFaultHandler(deviceBus,
                    mmuBus.getMmu().getTlb(), swap, framePool);
            // The handler times the candidates with the machine's
            // logical time (AGENTS.md section 4.7).
            this.pageFaultHandler.setClock(cpu::getLogicalTime);
            mmuBus.getMmu().getTlb().addTlbListener(pageFaultHandler);
            kernel.setPageFaultHandler(pageFaultHandler);
        } else {
            this.framePool = null;
            this.pageFaultHandler = null;
        }
    }

    /**
     * Boots the machine with the program: builds the shared machine
     * mappings, creates the process and dispatches it, so the CPU
     * starts executing the program in ring 3. Loading again rebuilds
     * the whole machine; process identifiers start over at 1.
     *
     * @param program the program to load, not {@code null}
     * @return the first process, in state {@link
     *         pub.source.sysomat.kernel.ProcessState#RUNNING}
     * @throws IllegalArgumentException if the program has no segments or
     *             its entry address is not mapped-able
     */
    public Process load(Program program) {
        if (program == null) {
            throw new IllegalArgumentException("program must not be null");
        }
        allocator.reset();
        sharedTables.clear();
        programs.clear();
        kernel.reset();
        swapSlotCursor = 0;
        if (pageFaultHandler != null) {
            pageFaultHandler.reset();
        }

        buildSharedMappings();
        Process first = createProcess(program);
        // The upcall scratch page (task T6.6) takes the next free frame,
        // after the boot mappings and the first process, so the frames
        // those already own keep their addresses.
        upcallScratchFrame = allocator.allocate();
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(upcallScratchFrame + i, 0);
        }
        kernel.setUpcallScratchPage(KERNEL_MAP_VA + upcallScratchFrame,
                upcallScratchFrame);
        establishSystemState();
        kernel.switchTo(first);
        registerKernelHandlers();
        return first;
    }

    /**
     * Loads a {@link BinaryFormat} image and boots the machine with the
     * program it carries.
     *
     * @param image the bytes produced by {@link BinaryFormat#write}
     * @return the first process
     * @throws BinaryFormatException if the image is malformed
     */
    public Process loadBinary(byte[] image) {
        return load(BinaryFormat.read(image));
    }

    /**
     * Adds a process for the program (task T5.1): a fresh page
     * directory with the segments, the stack, the shared IDT and park
     * pages mapped, plus a private kernel stack. The process starts in
     * state {@link pub.source.sysomat.kernel.ProcessState#READY};
     * the kernel dispatches it like any other process.
     *
     * @param program the program to load, not {@code null}
     * @return the new process
     * @throws IllegalStateException when the process table is full
     */
    public Process createProcess(Program program) {
        if (program == null) {
            throw new IllegalArgumentException("program must not be null");
        }
        buildingTables = new HashMap<>();
        buildingDirectory = allocator.allocate();
        for (int i = 0; i < Mmu.PAGE_SIZE / 4; i++) {
            memory.writeWord(buildingDirectory + i * 4, 0);
        }
        // Link the machine-wide tables: kernel direct map and MMIO.
        for (Map.Entry<Integer, Integer> entry : sharedTables.entrySet()) {
            memory.writeWord(buildingDirectory + entry.getKey() * 4,
                    entry.getValue() | Mmu.ENTRY_PRESENT);
        }
        mapSegments(program);
        mapStack();
        mapIdt();
        mapPark();

        ProcessContext context = new ProcessContext();
        context.setEip(program.getEntryAddress());
        context.setEsp(STACK_TOP_VA);
        context.setCr3(buildingDirectory);
        context.setKsp(mapKernelStack());

        Process process = kernel.addProcess(context);
        programs.add(program);
        buildingTables = null;
        buildingDirectory = -1;
        return process;
    }

    /**
     * Maps a kernel module (task T6.5): every segment is copied into
     * fresh physical frames and mapped at its own virtual address with
     * kernel permissions (present, writable, never user). The module
     * must live in kernel space and may not overlap the kernel direct
     * map or the MMIO pages; the SysC generator places modules at
     * {@code SyscCodeGenerator.KERNEL_MODULE_VA}. The mappings land in
     * the shared tables, so every process directory sees them and
     * ring-0 code reaches the module from any process context.
     *
     * <p>Call after {@link #load(Program)}: loading rebuilds the
     * machine and drops the mappings. The module's interrupt handlers
     * take effect once {@link #setIdtHandler(int, int, int)} marks
     * their vectors.</p>
     *
     * @param module the assembled kernel module, not {@code null}
     * @throws IllegalArgumentException if the module has no segments or
     *         a segment leaves kernel space or overlaps the direct map
     *         or MMIO
     */
    public void loadKernelModule(Program module) {
        if (module == null) {
            throw new IllegalArgumentException("module must not be null");
        }
        if (module.getSegments().isEmpty()) {
            throw new IllegalArgumentException("module has no segments");
        }
        Set<Integer> knownDirectories = new HashSet<>(sharedTables.keySet());
        buildingTables = sharedTables;
        buildingDirectory = -1;
        for (Segment segment : module.getSegments()) {
            mapKernelSegment(segment);
        }
        buildingTables = null;
        // Mapping may have created page tables; the directories of the
        // processes that already exist must link them, or they would
        // never see the module.
        for (Map.Entry<Integer, Integer> entry : sharedTables.entrySet()) {
            if (knownDirectories.contains(entry.getKey())) {
                continue;
            }
            for (Process process : kernel.getTable().getAll()) {
                int directory = process.getContext().getCr3();
                memory.writeWord(directory + entry.getKey() * 4,
                        entry.getValue() | Mmu.ENTRY_PRESENT);
            }
        }
    }

    /**
     * Marks an IDT entry present (task T6.5): the vector now delivers
     * to {@code handlerAddress} as a guest handler, ahead of any Java
     * handler registered on the CPU (AGENTS.md section 3.3). The entry
     * is 8 bytes: the handler address and the flags (bit 0 present,
     * bits 1 to 2 DPL). Device interrupts and exceptions ignore the
     * DPL; only {@code int} from ring 3 checks it.
     *
     * <p>Call after {@link #load(Program)}: loading rebuilds the
     * machine and clears the IDT frame.</p>
     *
     * @param vector         the interrupt vector, 0 to 255
     * @param handlerAddress the guest handler's virtual address
     * @param dpl            the entry's DPL, 0 to 3
     * @throws IllegalArgumentException if the vector or the DPL is out
     *         of range, or the machine is not loaded
     */
    public void setIdtHandler(int vector, int handlerAddress, int dpl) {
        if (vector < 0 || vector > 255) {
            throw new IllegalArgumentException(
                    "interrupt vector out of range: " + vector);
        }
        if (dpl < 0 || dpl > 3) {
            throw new IllegalArgumentException("dpl out of range: " + dpl);
        }
        if (idtFrame < 0) {
            throw new IllegalStateException(
                    "the machine is not loaded; call load() first");
        }
        int entry = idtFrame + vector * 8;
        memory.writeWord(entry, handlerAddress);
        // Bit 0 present, bits 1 to 2 the DPL (AGENTS.md section 4.3).
        memory.writeWord(entry + 4, 1 | (dpl << 1));
    }

    /**
     * Clears an IDT entry installed through {@link #setIdtHandler}. The
     * handler address and the present bit are reset to zero, so subsequent
     * delivery falls back to a Java handler registered for the vector (or
     * follows the normal no-handler fault path).
     *
     * @param vector the interrupt vector, 0 to 255
     * @throws IllegalArgumentException if the vector is out of range
     * @throws IllegalStateException if the machine is not loaded
     */
    public void clearIdtHandler(int vector) {
        if (vector < 0 || vector > 255) {
            throw new IllegalArgumentException(
                    "interrupt vector out of range: " + vector);
        }
        if (idtFrame < 0) {
            throw new IllegalStateException(
                    "the machine is not loaded; call load() first");
        }
        int entry = idtFrame + vector * 8;
        memory.writeWord(entry, 0);
        memory.writeWord(entry + 4, 0);
    }

    /**
     * Checks whether loaded programs are retained for a pool rebuild.
     *
     * @return whether retained programs are available for a pool rebuild
     */
    public boolean hasRetainedPrograms() {
        return !programs.isEmpty();
    }

    /**
     * Restores the program objects needed for a later explicit pool rebuild.
     * The programs are not loaded again: the caller has already restored the
     * complete machine image, including its mappings and process table.
     *
     * @param retained programs in process order, not {@code null}
     */
    void restoreRetainedPrograms(List<Program> retained) {
        if (retained == null) {
            throw new IllegalArgumentException("retained must not be null");
        }
        programs.clear();
        programs.addAll(retained);
    }

    /** @return an immutable copy of the programs retained for rebuilding */
    List<Program> getRetainedPrograms() {
        return List.copyOf(programs);
    }

    /**
     * Rebuilds the loaded programs with a different physical frame-pool
     * size (task T8.2). This is an explicit fresh start, not an in-place
     * resize: page contents, process state and logical time start over.
     * The caller preserves control settings such as breakpoints.
     *
     * @param frameCount the number of pool frames, at least 1
     * @param strategy   {@link ReplacementStrategy#FIFO}, the only Java
     *                   strategy
     * @return a newly loaded machine with the same programs in process order
     * @throws IllegalStateException if this loader was restored from a
     *         snapshot and therefore has no retained programs
     */
    public Loader rebuildWithFramePool(int frameCount,
            ReplacementStrategy strategy) {
        if (frameCount < 1) {
            throw new IllegalArgumentException(
                    "frame count must be positive: " + frameCount);
        }
        if (strategy == null) {
            throw new IllegalArgumentException("strategy must not be null");
        }
        if (programs.isEmpty()) {
            throw new IllegalStateException(
                    "no retained programs; load a program before rebuilding");
        }
        if (frameCount > Integer.MAX_VALUE / Mmu.PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "frame count too large: " + frameCount);
        }
        int poolBytes = frameCount * Mmu.PAGE_SIZE;
        Loader rebuilt = new Loader(ramSize, swap.getSlotCount(),
                kernel.getTable().getMaxProcesses(), poolBytes);
        rebuilt.load(programs.get(0));
        for (int i = 1; i < programs.size(); i++) {
            rebuilt.createProcess(programs.get(i));
        }
        rebuilt.pageFaultHandler.setReplacementStrategy(strategy);
        return rebuilt;
    }

    // --- accessors ---------------------------------------------------

    /**
     * Returns the simulated CPU of the machine.
     *
     * @return the simulated CPU
     */
    public T386SxCpu getCpu() {
        return cpu;
    }

    /**
     * Returns the physical memory of the machine.
     *
     * @return the physical memory behind the machine
     */
    public PhysicalMemory getMemory() {
        return memory;
    }

    /**
     * Returns the register file of the CPU.
     *
     * @return the live register file
     */
    public Registers getRegisters() {
        return registers;
    }

    /**
     * Returns the kernel of the machine.
     *
     * @return the kernel: process table, context switch, boot info
     */
    public Kernel getKernel() {
        return kernel;
    }

    /**
     * Returns the registry of the simulated devices.
     *
     * @return the device registry
     */
    public DeviceSpace getDeviceSpace() {
        return deviceSpace;
    }

    /**
     * Returns the memory management unit of the machine.
     *
     * @return the MMU, for reverse lookups and permission checks
     */
    public Mmu getMmu() {
        return mmuBus.getMmu();
    }

    /**
     * Returns the console device of the machine.
     *
     * @return the console device
     */
    public ConsoleDevice getConsole() {
        return console;
    }

    /**
     * Returns the timer device of the machine.
     *
     * @return the timer device
     */
    public TimerDevice getTimer() {
        return timer;
    }

    /**
     * Returns the swap device of the machine.
     *
     * @return the swap device
     */
    public SwapDevice getSwap() {
        return swap;
    }

    /**
     * Returns the Java page-fault strategy of the machine.
     *
     * @return the Java page-fault strategy (task T6.6), or {@code null}
     *         when the loader was built without a frame pool
     */
    public PageFaultHandler getPageFaultHandler() {
        return pageFaultHandler;
    }

    /**
     * Returns the managed frame pool of the machine.
     *
     * @return the managed frame pool (task T6.6), or {@code null} when
     *         the loader was built without a pool
     */
    public FramePool getFramePool() {
        return framePool;
    }

    /**
     * Returns the physical frame reserved for upcall scratch work.
     *
     * @return the physical frame of the upcall scratch page, -1 before the first load
     */
    public int getUpcallScratchFrame() {
        return upcallScratchFrame;
    }

    /**
     * Returns the fixed virtual address of the shared IDT page.
     *
     * @return the virtual address of the IDT
     */
    public int getIdtVirtual() {
        return IDT_VA;
    }

    /**
     * Returns the fixed virtual address of the shared syscall park loop.
     *
     * @return the virtual address of the syscall park loop
     */
    public int getParkVirtual() {
        return PARK_VA;
    }

    /**
     * Returns the virtual address the user stack pointer starts at.
     *
     * @return the virtual address the user stack top ({@code esp}) starts at
     */
    public int getStackTopVirtual() {
        return STACK_TOP_VA;
    }

    // --- snapshot support (task T5.4) ----------------------------------

    /**
     * Returns the physical frame backing the shared IDT page.
     *
     * @return the physical frame of the shared IDT page
     */
    public int getIdtFrame() {
        return idtFrame;
    }

    /**
     * Returns the physical frame backing the shared park page.
     *
     * @return the physical frame of the shared park page
     */
    public int getParkFrame() {
        return parkFrame;
    }

    /**
     * Returns the configured physical RAM size.
     *
     * @return the physical RAM size in bytes
     */
    public int getRamSize() {
        return ramSize;
    }

    /**
     * Restores the shared IDT and park page frames (snapshot restore).
     *
     * @param restoredIdtFrame  the IDT page frame
     * @param restoredParkFrame the park page frame
     */
    public void restoreSharedPages(int restoredIdtFrame, int restoredParkFrame) {
        idtFrame = restoredIdtFrame;
        parkFrame = restoredParkFrame;
    }

    /**
     * Restores the upcall scratch page and the kernel's matching direct-map
     * addresses after a session snapshot restore.
     *
     * @param frame physical scratch frame, or -1 when none was allocated
     */
    void restoreUpcallScratchPage(int frame) {
        if (frame < -1 || frame >= ramSize
                || (frame >= 0 && (frame & 0xFFF) != 0)) {
            throw new IllegalArgumentException("invalid upcall scratch frame");
        }
        upcallScratchFrame = frame;
        if (frame >= 0) {
            kernel.setUpcallScratchPage(KERNEL_MAP_VA + frame, frame);
        }
    }

    /** @return the next swap slot used for pre-swapped program data */
    int getSwapSlotCursor() {
        return swapSlotCursor;
    }

    /** Restores the next swap-slot cursor after a session snapshot restore. */
    void restoreSwapSlotCursor(int cursor) {
        if (cursor < 0 || cursor > swap.getSlotCount()) {
            throw new IllegalArgumentException("invalid swap slot cursor");
        }
        swapSlotCursor = cursor;
    }

    /**
     * Returns the current cursor of the frame allocator.
     *
     * @return the frame pool cursor of the loader
     */
    public int getAllocatorNext() {
        return allocator.getNext();
    }

    /**
     * Restores the frame pool cursor (snapshot restore).
     *
     * @param next the physical address the pool continues at
     */
    public void restoreAllocatorNext(int next) {
        allocator.setNext(next);
    }

    /**
     * Returns the machine-wide page table links.
     *
     * @return a copy of the machine-wide table links (directory index to table)
     */
    public Map<Integer, Integer> getSharedTablesCopy() {
        return new HashMap<>(sharedTables);
    }

    /**
     * Replaces the machine-wide table links (snapshot restore).
     *
     * @param tables the directory index to physical table map
     */
    public void restoreSharedTables(Map<Integer, Integer> tables) {
        sharedTables.clear();
        if (tables != null) {
            sharedTables.putAll(tables);
        }
    }

    // --- shared machine mappings --------------------------------------

    /**
     * Builds the machine-wide mappings once: the kernel direct map of
     * the whole RAM, the MMIO pages and the shared IDT and park frames.
     * The tables land in {@link #sharedTables} and are linked into
     * every process directory.
     */
    private void buildSharedMappings() {
        buildingTables = sharedTables;
        buildingDirectory = -1;
        mapKernelDirectMap();
        mapDevicePages();
        idtFrame = allocator.allocate();
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(idtFrame + i, 0);
        }
        parkFrame = allocator.allocate();
        writeSelfJump(parkFrame);
        buildingTables = null;
        buildingDirectory = -1;
    }

    /**
     * Direct-maps the whole physical RAM at {@link #KERNEL_MAP_VA}
     * (AGENTS.md 4.4): kernel pages, no user access.
     */
    private void mapKernelDirectMap() {
        int permissions = Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW;
        for (int physical = 0; physical < ramSize; physical += Mmu.PAGE_SIZE) {
            mapPage(KERNEL_MAP_VA + physical, physical, permissions);
        }
    }

    /**
     * Maps the device MMIO pages at their fixed addresses. The console
     * is user-accessible; timer and swap are kernel-only (AGENTS.md
     * 4.5: ring-3 code reaches only the console, by MMIO).
     */
    private void mapDevicePages() {
        mapMmioPage(timer, Mmu.ENTRY_PRESENT);
        mapMmioPage(console, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapMmioPage(swap, Mmu.ENTRY_PRESENT);
    }

    private void mapMmioPage(Device device, int permissions) {
        int base = device.getMmioBase() & ~Mmu.OFFSET_MASK;
        mapPage(base, device.getMmioBase(), permissions);
    }

    // --- per-process address space ------------------------------------

    /**
     * Maps every segment of the program at its own virtual address and
     * copies its data into fresh physical frames. With a frame pool
     * (task T6.6) the writable segments instead start in the swap —
     * their content is staged into swap slots and their leaves carry
     * the swapped bit — and every other page is registered as pinned,
     * so the page fault handler never evicts it.
     */
    private void mapSegments(Program program) {
        if (program.getSegments().isEmpty()) {
            throw new IllegalArgumentException("program has no segments");
        }
        for (Segment segment : program.getSegments()) {
            mapSegment(segment);
        }
    }

    private void mapSegment(Segment segment) {
        int permissions = Mmu.ENTRY_PRESENT | Mmu.ENTRY_US;
        boolean writable = (segment.getFlags() & Segment.FLAG_WRITABLE) != 0;
        if (writable) {
            permissions |= Mmu.ENTRY_RW;
        }
        if (pageFaultHandler != null && writable) {
            mapSwappedSegment(segment, permissions);
            return;
        }
        int frameBase = mapSegmentAt(segment, permissions);
        if (pageFaultHandler != null) {
            pinSegmentPages(segment, frameBase, permissions);
        }
    }

    /** Copies a segment into fresh frames and maps it at its virtual address. */
    private int mapSegmentAt(Segment segment, int permissions) {
        int virtual = segment.getVirtualAddress();
        int size = segment.getSize();
        byte[] data = segment.getData();
        int pageStart = virtual & ~Mmu.OFFSET_MASK;
        int offsetInPage = virtual & Mmu.OFFSET_MASK;
        int pages = segmentPages(segment);
        int frameBase = allocator.allocatePages(pages);
        for (int i = 0; i < size; i++) {
            memory.writeByte(frameBase + offsetInPage + i, data[i] & 0xFF);
        }
        for (int page = 0; page < pages; page++) {
            mapPage(pageStart + page * Mmu.PAGE_SIZE,
                    frameBase + page * Mmu.PAGE_SIZE, permissions);
        }
        return frameBase;
    }

    /**
     * Maps a segment as pre-swapped (task T6.6): every page's content
     * is staged into a fresh swap slot and its leaf entry carries the
     * swapped bit and the slot (AGENTS.md section 4.4), so the first
     * access faults and the page fault handler loads the page through
     * the frame pool. The staging frames come from the pool and go
     * back to it right away.
     */
    private void mapSwappedSegment(Segment segment, int permissions) {
        int virtual = segment.getVirtualAddress();
        int size = segment.getSize();
        byte[] data = segment.getData();
        int pageStart = virtual & ~Mmu.OFFSET_MASK;
        int offsetInPage = virtual & Mmu.OFFSET_MASK;
        int pages = segmentPages(segment);
        for (int page = 0; page < pages; page++) {
            int frame = framePool.acquire();
            if (frame < 0) {
                throw new IllegalStateException(
                        "frame pool exhausted while staging segment data");
            }
            for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
                memory.writeByte(frame + i, 0);
            }
            for (int i = 0; i < size; i++) {
                if (((offsetInPage + i) >>> 12) == page) {
                    memory.writeByte(
                            frame + ((offsetInPage + i) & Mmu.OFFSET_MASK),
                            data[i] & 0xFF);
                }
            }
            int slot = nextSwapSlot();
            int status = swap.pageOut(slot, frame);
            if (status != SwapDevice.STATUS_OK) {
                throw new IllegalStateException(
                        "page out failed with swap status " + status);
            }
            framePool.release(frame);
            int virtualPage = (pageStart >>> 12) + page;
            // The swapped leaf: P=0, bit 9 swapped, bits 31-12 the slot.
            mapSwappedPage(pageStart + page * Mmu.PAGE_SIZE, slot,
                    permissions);
            pageFaultHandler.defineSwappedPage(buildingDirectory, virtualPage,
                    slot, permissions);
        }
    }

    /** Registers a segment's frames as pinned pages of the handler. */
    private void pinSegmentPages(Segment segment, int frameBase,
            int permissions) {
        int pageStart = segment.getVirtualAddress() & ~Mmu.OFFSET_MASK;
        int pages = segmentPages(segment);
        for (int page = 0; page < pages; page++) {
            pageFaultHandler.pinPage(buildingDirectory,
                    (pageStart >>> 12) + page,
                    frameBase + page * Mmu.PAGE_SIZE, permissions);
        }
    }

    /** The number of pages a segment's data spans. */
    private static int segmentPages(Segment segment) {
        int offsetInPage = segment.getVirtualAddress() & Mmu.OFFSET_MASK;
        int pages = (offsetInPage + segment.getSize() + Mmu.PAGE_SIZE - 1)
                / Mmu.PAGE_SIZE;
        return pages == 0 ? 1 : pages;
    }

    /** Maps a leaf entry of a page that starts in the swap. */
    private void mapSwappedPage(int virtualBase, int swapSlot,
            int permissions) {
        int table = tableFor(virtualBase);
        int leafIndex = (virtualBase >>> 12) & 0x3FF;
        memory.writeWord(table + leafIndex * 4,
                (swapSlot << 12) | Mmu.ENTRY_SWAPPED
                        | (permissions & ~Mmu.ENTRY_PRESENT));
    }

    private int nextSwapSlot() {
        if (swapSlotCursor >= swap.getSlotCount()) {
            throw new IllegalStateException("swap slots exhausted");
        }
        return swapSlotCursor++;
    }

    private void mapStack() {
        int frameBase = allocator.allocatePages(stackPages);
        int permissions = Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US;
        for (int page = 0; page < stackPages; page++) {
            int virtual = STACK_TOP_VA - (page + 1) * Mmu.PAGE_SIZE;
            mapPage(virtual, frameBase + page * Mmu.PAGE_SIZE, permissions);
            if (pageFaultHandler != null) {
                pageFaultHandler.pinPage(buildingDirectory, virtual >>> 12,
                        frameBase + page * Mmu.PAGE_SIZE, permissions);
            }
        }
    }

    /** Maps the shared IDT frame into the directory at {@link #IDT_VA}. */
    private void mapIdt() {
        // User-readable so ring 3 can read gate entries; ring 0 ignores
        // the R/W bit and may still write the table.
        mapPage(IDT_VA, idtFrame, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US);
    }

    /** Maps the shared park frame into the directory at {@link #PARK_VA}. */
    private void mapPark() {
        mapPage(PARK_VA, parkFrame, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US);
    }

    /**
     * Allocates the process's private kernel stack in the direct map.
     *
     * @return the virtual address of the stack top, the initial
     *         {@code ksp} value
     */
    private int mapKernelStack() {
        int frameBase = allocator.allocatePages(kernelStackPages);
        return KERNEL_MAP_VA + frameBase + kernelStackPages * Mmu.PAGE_SIZE;
    }

    /**
     * Maps one segment of a kernel module with kernel permissions; the
     * segment must stay in kernel space and clear the direct map and
     * the MMIO pages, so it cannot alias machine infrastructure.
     */
    private void mapKernelSegment(Segment segment) {
        int virtual = segment.getVirtualAddress();
        int size = Math.max(segment.getSize(), 1);
        // Addresses are 32-bit patterns: kernel addresses such as
        // 0xE0000000 are negative ints, so the ranges compare as longs.
        long v = virtual & 0xFFFFFFFFL;
        long end = v + size;
        long kernelMap = KERNEL_MAP_VA & 0xFFFFFFFFL;
        if (v < kernelMap || end > (MMIO_BASE & 0xFFFFFFFFL)
                || (v < kernelMap + ramSize && end > kernelMap)) {
            throw new IllegalArgumentException(String.format(
                    "kernel module segment 0x%08X..0x%08X leaves kernel"
                            + " space or overlaps the direct map or MMIO",
                    virtual, virtual + size));
        }
        mapSegmentAt(segment, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
    }

    private void establishSystemState() {
        registers.setCr0(Registers.CR0_PG);
        registers.setIdtr(IDT_VA);
        registers.setEflags(0);
        registers.setCpl(3);
    }

    /**
     * Registers the Java kernel handlers on the CPU: the syscall vector
     * {@code 0x80} (DPL 3, reachable from user code), the timer vector
     * 32 and the fault vectors {0, 6, 13, 14} (DPL 0 — only the machine
     * delivers them). A faulty ring-3 process ends with a visible cause;
     * the machine keeps running (AGENTS.md sections 4.3 and 4.6).
     * Package-private: the snapshot restore of task T5.4 re-attaches
     * the handlers to a fresh CPU.
     */
    void registerKernelHandlers() {
        if (kernelHandlersRegistered) {
            return;
        }
        kernelHandlersRegistered = true;
        cpu.registerInterruptHandler(SYSCALL_VECTOR, 3, kernel.createSyscallHandler());
        cpu.registerInterruptHandler(TimerDevice.INTERRUPT_VECTOR, 0,
                kernel.createTimerHandler());
        for (int vector : Kernel.FAULT_VECTORS) {
            cpu.registerInterruptHandler(vector, 0, kernel.createFaultHandler());
        }
    }

    // --- page table helpers ------------------------------------------

    /**
     * Returns the physical page table for the directory entry of
     * {@code virtualBase}, allocating and linking it on first use.
     * Machine-wide indices (kernel direct map, MMIO) resolve to the
     * shared tables and are not relinked.
     */
    private int tableFor(int virtualBase) {
        int directoryIndex = (virtualBase >>> 22) & 0x3FF;
        Integer table = buildingTables.get(directoryIndex);
        if (table == null && buildingTables != sharedTables) {
            table = sharedTables.get(directoryIndex);
        }
        if (table == null) {
            table = allocator.allocate();
            for (int i = 0; i < Mmu.PAGE_SIZE / 4; i++) {
                memory.writeWord(table + i * 4, 0);
            }
            buildingTables.put(directoryIndex, table);
            if (buildingDirectory >= 0) {
                memory.writeWord(buildingDirectory + directoryIndex * 4,
                        table | Mmu.ENTRY_PRESENT);
            }
        }
        return table;
    }

    private void mapPage(int virtualBase, int physicalBase, int permissions) {
        int table = tableFor(virtualBase);
        int leafIndex = (virtualBase >>> 12) & 0x3FF;
        memory.writeWord(table + leafIndex * 4,
                (physicalBase & Mmu.FRAME_MASK) | permissions);
    }

    /**
     * Writes a 16-byte {@code jmp self} instruction: the syscall handler
     * parks the machine here after the trap.
     */
    private void writeSelfJump(int physicalAddress) {
        memory.writeByte(physicalAddress, 0x30);       // opcode JMP
        memory.writeByte(physicalAddress + 1, 0x00);   // reg 0, mode REG
        memory.writeByte(physicalAddress + 2, 0x00);   // base 0, index 0
        memory.writeByte(physicalAddress + 3, 0x10);   // IMM flag
        memory.writeWord(physicalAddress + 4, 0);      // disp 0
        memory.writeWord(physicalAddress + 8, -16);    // imm: back to self
        memory.writeWord(physicalAddress + 12, 0);
    }

    /** A simple bump allocator over physical frames. */
    private static final class FrameAllocator {
        private int limit;
        private int next;

        FrameAllocator(int start, int limit) {
            this.next = start;
            this.limit = limit;
        }

        void setLimit(int limit) {
            this.limit = limit;
        }

        void reset() {
            next = FIRST_FRAME;
        }

        int getNext() {
            return next;
        }

        void setNext(int value) {
            next = value;
        }

        int allocate() {
            if (next + Mmu.PAGE_SIZE > limit) {
                throw new IllegalStateException("out of physical memory");
            }
            int frame = next;
            next += Mmu.PAGE_SIZE;
            return frame;
        }

        int allocatePages(int count) {
            int base = next;
            for (int i = 0; i < count; i++) {
                allocate();
            }
            return base;
        }
    }
}
