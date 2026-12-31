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
import pub.source.sysomat.machine.devices.KeyboardDevice;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.devices.TimerDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.MmuBus;
import pub.source.sysomat.scheduler.RoundRobinScheduler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 *   <li>the device MMIO pages are mapped at their fixed addresses; the
 *       console and keyboard are user-accessible;</li>
 *   <li>the IDT ({@link #IDT_VA}) and the syscall park loop
 *       ({@link #PARK_VA}) live at fixed addresses below the
 *       conventional {@code .text} and share one physical frame each
 *       across all processes;</li>
 *   <li>an optional {@code .shared} segment at {@link #SHARED_VA} shares
 *       one user-writable physical frame across all processes;</li>
 *   <li>the boot-info page sits at physical {@link
 *       pub.source.sysomat.kernel.BootInfo#FRAME};</li>
 *   <li>relocation-aware kernel modules receive isolated, dynamically
 *       assigned ranges between {@link #KERNEL_MODULE_VA} and the MMIO base.
 *       Their shared mappings and ownership handles are managed
 *       transactionally.</li>
 * </ul>
 *
 * <p>The kernel direct map, MMIO mappings, and optional user-shared page
 * are machine-wide: one set of shared page tables, linked into every process
 * directory. The initial program defines the shared layout and initial bytes;
 * later declarations must be byte-identical and are never reinitialized. The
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
    /** Fixed virtual address of the optional user-shared page. */
    public static final int SHARED_VA = SharedMemory.VIRTUAL_ADDRESS;
    /** First page of the dynamically managed kernel-module region. */
    public static final int KERNEL_MODULE_VA = 0xE0000000;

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
    private final KeyboardDevice keyboard;
    private final SwapDevice swap;
    private final Registers registers;
    private final MmuBus mmuBus;
    private final T386SxCpu cpu;
    private final Kernel kernel;
    private final RoundRobinScheduler javaScheduler = new RoundRobinScheduler();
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
    /** Machine-wide page tables: direct map, MMIO, and kernel modules. */
    private final Map<Integer, Integer> sharedTables = new HashMap<>();
    /** The directory the tables are being built for right now. */
    private Map<Integer, Integer> buildingTables;
    private int buildingDirectory = -1;
    /** Installed modules in installation order, keyed by loader-local ID. */
    private final Map<Long, LoadedKernelModule> kernelModules =
            new LinkedHashMap<>();
    private long nextKernelModuleId = 1;
    /** Undo state of the current atomic module installation, if any. */
    private ModuleTransaction moduleTransaction;
    /** Undo state of the latest mapped module until its activation commits. */
    private ModuleTransaction pendingModuleTransaction;
    private long pendingModuleId = -1;

    private int idtFrame = -1;
    private int parkFrame = -1;
    private int sharedUserFrame = -1;
    private Segment sharedUserSegment;
    private boolean kernelHandlersRegistered;
    /** Identifies one rebuild of this loader for UI installation bookkeeping. */
    private long machineGeneration;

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
        this.keyboard = new KeyboardDevice();
        this.swap = new SwapDevice(swapSlots, memory);
        this.deviceSpace.addDevice(timer);
        this.deviceSpace.addDevice(console);
        this.deviceSpace.addDevice(keyboard);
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
                cpu, console, javaScheduler, poolStart, poolBytes,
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
        machineGeneration++;
        boolean reloading = idtFrame >= 0;
        allocator.reset();
        sharedTables.clear();
        programs.clear();
        kernelModules.clear();
        nextKernelModuleId = 1;
        moduleTransaction = null;
        pendingModuleTransaction = null;
        pendingModuleId = -1;
        sharedUserFrame = -1;
        sharedUserSegment = null;
        kernel.setScheduler(javaScheduler);
        kernel.reset();
        keyboard.reset();
        swapSlotCursor = 0;
        if (pageFaultHandler != null) {
            pageFaultHandler.reset();
        }

        buildSharedMappings();
        prepareSharedUserSegment(program);
        Process first = createProcess(program);
        // The upcall scratch page (task T6.6) takes the next free frame,
        // after the boot mappings and the first process, so the frames
        // those already own keep their addresses.
        upcallScratchFrame = allocateFrame();
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(upcallScratchFrame + i, 0);
        }
        kernel.setUpcallScratchPage(KERNEL_MAP_VA + upcallScratchFrame,
                upcallScratchFrame);
        establishSystemState();
        if (reloading) {
            mmuBus.getMmu().getTlb().reload(registers.getCr3());
        }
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

    /** Allocates and initializes the optional shared page of the boot image. */
    private void prepareSharedUserSegment(Program program) {
        Segment shared = null;
        for (Segment segment : program.getSegments()) {
            if ((segment.getFlags() & Segment.FLAG_SHARED) == 0) {
                continue;
            }
            if (shared != null) {
                throw new IllegalArgumentException(
                        "a program needs at most one shared segment");
            }
            shared = segment;
        }
        if (shared == null) {
            return;
        }
        validateSharedSegment(shared);
        sharedUserSegment = shared;
        validateProcessLayout(program);
        sharedUserFrame = allocateFrame();
        zeroFrame(sharedUserFrame);
        byte[] data = shared.getData();
        for (int i = 0; i < data.length; i++) {
            memory.writeByte(sharedUserFrame + i, data[i] & 0xFF);
        }
        buildingTables = sharedTables;
        buildingDirectory = -1;
        mapPage(SHARED_VA, sharedUserFrame,
                Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        buildingTables = null;
        buildingDirectory = -1;
    }

    /** Checks the fixed layout and flags of one user-shared segment. */
    private static void validateSharedSegment(Segment segment) {
        int expectedFlags = Segment.FLAG_WRITABLE | Segment.FLAG_SHARED;
        if (segment.getFlags() != expectedFlags) {
            throw new IllegalArgumentException(
                    "a shared segment must be writable and non-executable");
        }
        if (segment.getVirtualAddress() != SHARED_VA
                || segment.getSize() <= 0
                || segment.getSize() > SharedMemory.MAX_BYTES) {
            throw new IllegalArgumentException(String.format(
                    "a shared segment must lie at 0x%08X and contain 1..%d bytes",
                    SHARED_VA, SharedMemory.MAX_BYTES));
        }
    }

    /** Returns whether two declarations describe the same initial shared page. */
    private static boolean sameSharedSegment(Segment first, Segment second) {
        return first.getVirtualAddress() == second.getVirtualAddress()
                && first.getFlags() == second.getFlags()
                && first.getSize() == second.getSize()
                && Arrays.equals(first.getData(), second.getData());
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
     * @throws IllegalStateException when the process table is full or a
     *         kernel-module activation is pending
     */
    public Process createProcess(Program program) {
        if (program == null) {
            throw new IllegalArgumentException("program must not be null");
        }
        if (moduleTransaction != null || pendingModuleTransaction != null) {
            throw new IllegalStateException(
                    "commit or abort the pending module activation first");
        }
        validateProcessLayout(program);
        buildingTables = new HashMap<>();
        buildingDirectory = allocateFrame();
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
     * Installs a kernel module in a fresh, isolated virtual address range.
     * Absolute addresses recorded by the assembler are relocated by one
     * common delta; relative branches and numeric constants stay unchanged.
     * The complete layout, relocation set and physical capacity are checked
     * before the machine is mutated. A transaction undoes page-table and
     * allocator changes if mapping nevertheless fails.
     *
     * <p>The installation is committed before this method returns. Component
     * installers that must activate references atomically use
     * {@link #loadKernelModuleForActivation(Program)} instead. The returned
     * handle is required to resolve entry points and to unload the
     * installation. Callers must remove scheduler, victim and IDT references
     * before calling {@link #unloadKernelModule}.</p>
     *
     * @param module the assembled, relocation-aware kernel module
     * @return the handle of the new isolated installation
     * @throws IllegalArgumentException if the image or its relocations are invalid
     * @throws IllegalStateException if the machine is not loaded or capacity is exhausted
     */
    public LoadedKernelModule loadKernelModule(Program module) {
        LoadedKernelModule loaded = loadKernelModuleForActivation(module);
        commitKernelModuleInstallation(loaded);
        return loaded;
    }

    /**
     * Maps a module and keeps its complete undo state until the caller
     * activates the component references. Further module loads and all module
     * unloads are rejected while this activation is pending; callers must use
     * {@link #commitKernelModuleInstallation} or
     * {@link #abortKernelModuleInstallation} before any other lifetime change.
     *
     * @param module the assembled, relocation-aware kernel module
     * @return the pending installation handle
     */
    public LoadedKernelModule loadKernelModuleForActivation(Program module) {
        if (module == null) {
            throw new IllegalArgumentException("module must not be null");
        }
        if (module.getSegments().isEmpty()) {
            throw new IllegalArgumentException("module has no segments");
        }
        if (idtFrame < 0) {
            throw new IllegalStateException(
                    "the machine is not loaded; call load() first");
        }
        ModulePreparation preparation = prepareKernelModule(module);
        Program relocated = module.relocate(preparation.delta);
        Set<Integer> knownDirectories = new HashSet<>(sharedTables.keySet());
        List<Integer> virtualPages = new ArrayList<>();
        List<Integer> frames = new ArrayList<>();
        beginModuleTransaction();
        ModuleTransaction transaction = moduleTransaction;
        try {
            buildingTables = sharedTables;
            buildingDirectory = -1;
            for (Segment segment : relocated.getSegments()) {
                mapIsolatedKernelSegment(segment, virtualPages, frames);
            }
            // Link newly created machine-wide tables into every existing
            // process directory. Future directories link all shared tables.
            for (Map.Entry<Integer, Integer> entry : sharedTables.entrySet()) {
                if (knownDirectories.contains(entry.getKey())) {
                    continue;
                }
                for (Process process : kernel.getTable().getAll()) {
                    int directory = process.getContext().getCr3();
                    writeWordTransactional(directory + entry.getKey() * 4,
                            entry.getValue() | Mmu.ENTRY_PRESENT);
                }
            }
            mmuBus.getMmu().getTlb().reload(registers.getCr3());
            LoadedKernelModule loaded = new LoadedKernelModule(
                    nextKernelModuleId, module, preparation.delta,
                    preparation.baseAddress, preparation.endAddress,
                    virtualPages, frames);
            kernelModules.put(nextKernelModuleId, loaded);
            nextKernelModuleId++;
            moduleTransaction = null;
            pendingModuleTransaction = transaction;
            pendingModuleId = loaded.getId();
            return loaded;
        } catch (RuntimeException e) {
            rollbackModuleTransaction();
            throw e;
        } finally {
            buildingTables = null;
            buildingDirectory = -1;
        }
    }

    /**
     * Commits the latest module activation and discards its installation undo
     * state. Component installers call this after all scheduler, selector or
     * IDT references have been activated successfully.
     *
     * @param module the latest installation returned by {@link
     *        #loadKernelModuleForActivation(Program)}
     */
    public void commitKernelModuleInstallation(LoadedKernelModule module) {
        if (!isPendingModule(module)) {
            throw new IllegalArgumentException(
                    "kernel module is not awaiting activation commit");
        }
        clearPendingModule();
    }

    /**
     * Rolls back the latest mapped module after component activation fails.
     * The caller must first restore the component references that it changed.
     * The same side-effect-free EIP and mapping checks as for normal unload
     * run first; if they fail, the pending installation remains intact and the
     * caller must restore a safe execution state before retrying. A successful
     * abort returns page-table words, process links, the registry and the
     * complete allocator state to their values from before {@link
     * #loadKernelModuleForActivation(Program)}.
     *
     * @param module the latest installation returned by {@link
     *        #loadKernelModuleForActivation(Program)}
     */
    public void abortKernelModuleInstallation(LoadedKernelModule module) {
        if (!isPendingModule(module)) {
            throw new IllegalArgumentException(
                    "kernel module is not awaiting activation commit");
        }
        prepareKernelModuleUnload(module);
        ModuleTransaction transaction = pendingModuleTransaction;
        restoreModuleTransaction(transaction);
        kernelModules.remove(module.getId());
        nextKernelModuleId = transaction.nextKernelModuleId;
        clearPendingModule();
        mmuBus.getMmu().getTlb().reload(registers.getCr3());
    }

    /** Returns whether the handle is the latest uncommitted installation. */
    private boolean isPendingModule(LoadedKernelModule module) {
        return module != null && moduleTransaction == null
                && pendingModuleTransaction != null
                && pendingModuleId == module.getId()
                && kernelModules.get(module.getId()) == module;
    }

    /** Discards undo state after an activation decision or machine restore. */
    private void clearPendingModule() {
        pendingModuleTransaction = null;
        pendingModuleId = -1;
    }

    /**
     * Validates every precondition for retiring a module without changing the
     * machine. Installers call this before activating a replacement; the
     * unload operation repeats the complete check immediately before mutation.
     *
     * @param module the installation to retire
     * @throws IllegalArgumentException if the handle does not belong to this loader
     * @throws IllegalStateException if execution or mappings would be stranded
     */
    public void validateKernelModuleUnload(LoadedKernelModule module) {
        prepareKernelModuleUnload(module);
    }

    /**
     * Unmaps an installation and returns its data frames and empty page
     * tables to the loader allocator. The caller must already have removed
     * every executable reference to the module, including IDT entries and
     * guest scheduler/victim selectors.
     *
     * @param module a handle returned by {@link #loadKernelModule(Program)}
     * @throws IllegalArgumentException if the handle does not belong to this loader
     * @throws IllegalStateException if its mappings were changed behind the loader
     */
    public void unloadKernelModule(LoadedKernelModule module) {
        if (pendingModuleTransaction != null) {
            throw new IllegalStateException(
                    "commit or abort the pending module activation first");
        }
        UnloadPlan plan = prepareKernelModuleUnload(module);
        for (int leafAddress : plan.clearAddresses) {
            memory.writeWord(leafAddress, 0);
        }
        for (Map.Entry<Integer, Integer> entry : plan.emptyTables.entrySet()) {
            int directoryIndex = entry.getKey();
            int table = entry.getValue();
            sharedTables.remove(directoryIndex);
            for (Process process : kernel.getTable().getAll()) {
                memory.writeWord(process.getContext().getCr3()
                        + directoryIndex * 4, 0);
            }
            releaseFrame(table);
        }
        for (int frame : module.getFrameAddresses()) {
            releaseFrame(frame);
        }
        kernelModules.remove(module.getId());
        mmuBus.getMmu().getTlb().reload(registers.getCr3());
    }

    /** Builds a complete, side-effect-free unload plan. */
    private UnloadPlan prepareKernelModuleUnload(LoadedKernelModule module) {
        if (module == null || kernelModules.get(module.getId()) != module) {
            throw new IllegalArgumentException(
                    "kernel module does not belong to this loader");
        }
        if (module.contains(registers.getEip())) {
            throw new IllegalStateException(
                    "cannot unload the module containing the current EIP");
        }
        for (Process process : kernel.getTable().getAll()) {
            if (module.contains(process.getContext().getEip())) {
                throw new IllegalStateException(
                        "cannot unload the module containing a saved EIP");
            }
        }
        List<Integer> pages = module.getVirtualPages();
        List<Integer> frames = module.getFrameAddresses();
        Set<Integer> clearAddresses = new HashSet<>();
        Set<Integer> affectedTables = new HashSet<>();
        for (int i = 0; i < pages.size(); i++) {
            int virtual = pages.get(i);
            int directoryIndex = (virtual >>> 22) & 0x3FF;
            Integer table = sharedTables.get(directoryIndex);
            if (table == null) {
                throw new IllegalStateException(
                        "kernel module page table is missing");
            }
            int leafAddress = table + ((virtual >>> 12) & 0x3FF) * 4;
            int leaf = memory.readWord(leafAddress);
            int frame = frames.get(i);
            if (!hasExactMappingFlags(leaf,
                        Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW)
                    || (leaf & Mmu.FRAME_MASK) != frame
                    || allocator.isFree(frame)) {
                throw new IllegalStateException(
                        "kernel module mapping changed; unload refused");
            }
            for (Process process : kernel.getTable().getAll()) {
                int linkAddress = process.getContext().getCr3()
                        + directoryIndex * 4;
                int link = memory.readWord(linkAddress);
                if (!hasExactMappingFlags(link, Mmu.ENTRY_PRESENT)
                        || (link & Mmu.FRAME_MASK) != table) {
                    throw new IllegalStateException(
                            "process link changed; module unload refused");
                }
            }
            clearAddresses.add(leafAddress);
            affectedTables.add(directoryIndex);
        }
        Map<Integer, Integer> emptyTables = new HashMap<>();
        for (int directoryIndex : affectedTables) {
            int table = sharedTables.get(directoryIndex);
            boolean empty = true;
            for (int leaf = 0; leaf < Mmu.PAGE_SIZE / 4; leaf++) {
                int address = table + leaf * 4;
                if (!clearAddresses.contains(address)
                        && memory.readWord(address) != 0) {
                    empty = false;
                    break;
                }
            }
            if (!empty) {
                continue;
            }
            if (allocator.isFree(table)) {
                throw new IllegalStateException(
                        "module page table is already free; unload refused");
            }
            emptyTables.put(directoryIndex, table);
        }
        Set<Integer> releasedFrames = new HashSet<>();
        for (int frame : frames) {
            if (!releasedFrames.add(frame)) {
                throw new IllegalStateException(
                        "module frame ownership is aliased; unload refused");
            }
        }
        for (int table : emptyTables.values()) {
            if (!releasedFrames.add(table)) {
                throw new IllegalStateException(
                        "module page-table ownership is aliased; unload refused");
            }
        }
        checkUnloadEip(registers.getEip(), registers.getCr3(), releasedFrames,
                "current");
        for (Process process : kernel.getTable().getAll()) {
            checkUnloadEip(process.getContext().getEip(),
                    process.getContext().getCr3(), releasedFrames, "saved");
        }
        return new UnloadPlan(clearAddresses, emptyTables);
    }

    /** Refuses to release the frame from which an EIP would execute. */
    private void checkUnloadEip(int eip, int cr3, Set<Integer> releasedFrames,
            String description) {
        int frame = physicalFrameForEip(eip, cr3);
        if (frame >= 0 && releasedFrames.contains(frame)) {
            throw new IllegalStateException(
                    "cannot unload a frame containing the " + description + " EIP");
        }
    }

    /**
     * Walks one instruction address without touching the TLB or accessed and
     * dirty bits. A non-present walk has no executable backing frame.
     */
    private int physicalFrameForEip(int eip, int cr3) {
        requirePhysicalPage(cr3);
        int directoryIndex = (eip >>> 22) & 0x3FF;
        int directoryEntry = memory.readWord(cr3 + directoryIndex * 4);
        if ((directoryEntry & Mmu.ENTRY_PRESENT) == 0) {
            return -1;
        }
        int table = directoryEntry & Mmu.FRAME_MASK;
        requirePhysicalPage(table);
        int leafIndex = (eip >>> 12) & 0x3FF;
        int leaf = memory.readWord(table + leafIndex * 4);
        if ((leaf & Mmu.ENTRY_PRESENT) == 0) {
            return -1;
        }
        int frame = leaf & Mmu.FRAME_MASK;
        requirePhysicalPage(frame);
        return frame;
    }

    /** Validates a page-table walk address without accessing the MMU. */
    private void requirePhysicalPage(int frame) {
        if (frame < 0 || (frame & Mmu.OFFSET_MASK) != 0
                || (long) frame + Mmu.PAGE_SIZE > ramSize) {
            throw new IllegalStateException(
                    "cannot validate module unload through an invalid page table");
        }
    }

    /**
     * Returns the installed modules in installation order.
     *
     * @return the installed modules in installation order
     */
    public List<LoadedKernelModule> getKernelModules() {
        return List.copyOf(kernelModules.values());
    }

    /**
     * Returns an installation by its loader-local identifier.
     *
     * @param id the installation identifier
     * @return the matching handle, or {@code null} if it is not installed
     */
    public LoadedKernelModule getKernelModule(long id) {
        return kernelModules.get(id);
    }

    /**
     * Finds the installation whose reserved range contains an address.
     *
     * @param virtualAddress the relocated virtual address
     * @return the matching handle, or {@code null} if there is none
     */
    public LoadedKernelModule findKernelModule(int virtualAddress) {
        for (LoadedKernelModule module : kernelModules.values()) {
            if (module.contains(virtualAddress)) {
                return module;
            }
        }
        return null;
    }

    /** Validates an image and chooses its isolated range without mutation. */
    private ModulePreparation prepareKernelModule(Program module) {
        Program.validateRelocations(module.getSegments(), module.getRelocations());
        long regionBase = KERNEL_MODULE_VA & 0xFFFFFFFFL;
        long regionEnd = MMIO_BASE & 0xFFFFFFFFL;
        long minimum = Long.MAX_VALUE;
        long maximum = -1;
        long previousEnd = -1;
        int segmentPages = 0;
        for (Segment segment : module.getSegments()) {
            if ((segment.getFlags() & Segment.FLAG_SHARED) != 0) {
                throw new IllegalArgumentException(
                        "kernel modules cannot contain user-shared segments");
            }
            long start = segment.getVirtualAddress() & 0xFFFFFFFFL;
            long end = start + Math.max(segment.getSize(), 1);
            long pageStart = start & ~Mmu.OFFSET_MASK;
            long pageEnd = (end + Mmu.OFFSET_MASK) & ~Mmu.OFFSET_MASK;
            if (start < regionBase || end > regionEnd) {
                throw new IllegalArgumentException(String.format(
                        "kernel module segment 0x%08X..0x%08X leaves"
                                + " the module region",
                        segment.getVirtualAddress(),
                        segment.getVirtualAddress() + segment.getSize()));
            }
            if (pageStart < previousEnd) {
                throw new IllegalArgumentException(
                        "kernel module segments overlap or are out of order");
            }
            previousEnd = pageEnd;
            minimum = Math.min(minimum, pageStart);
            maximum = Math.max(maximum, pageEnd);
            segmentPages += segmentPages(segment);
        }
        long span = maximum - minimum;
        long candidate = regionBase;
        while (candidate + span <= regionEnd
                && !isModuleRangeFree(candidate, span)) {
            candidate += Mmu.PAGE_SIZE;
        }
        if (candidate + span > regionEnd) {
            throw new IllegalStateException(
                    "no contiguous virtual range for kernel module");
        }
        int delta = (int) (candidate - minimum);
        Set<Integer> newTables = new HashSet<>();
        for (Segment segment : module.getSegments()) {
            long pageStart = (segment.getVirtualAddress() & 0xFFFFFFFFL)
                    & ~Mmu.OFFSET_MASK;
            int pages = segmentPages(segment);
            for (int page = 0; page < pages; page++) {
                long virtual = pageStart + delta + (long) page * Mmu.PAGE_SIZE;
                int directoryIndex = (int) ((virtual >>> 22) & 0x3FF);
                if (!sharedTables.containsKey(directoryIndex)) {
                    newTables.add(directoryIndex);
                }
            }
        }
        int requiredFrames = segmentPages + newTables.size();
        if (allocator.availablePages() < requiredFrames) {
            throw new IllegalStateException(
                    "out of physical memory while installing kernel module");
        }
        return new ModulePreparation((int) candidate,
                (int) (candidate + span), delta);
    }

    /** Checks registry reservations and real leaves, including legacy images. */
    private boolean isModuleRangeFree(long base, long span) {
        long end = base + span;
        if (containsSavedEip(base, end)
                || !areModuleDirectoryLinksCompatible(base, end)) {
            return false;
        }
        for (LoadedKernelModule module : kernelModules.values()) {
            long otherBase = module.getBaseAddress() & 0xFFFFFFFFL;
            long otherEnd = module.getEndAddress() & 0xFFFFFFFFL;
            if (base < otherEnd && otherBase < end) {
                return false;
            }
        }
        for (long virtual = base; virtual < end; virtual += Mmu.PAGE_SIZE) {
            if (isVirtualPageMapped(virtual)) {
                return false;
            }
        }
        return true;
    }

    /** Prevents a new mapping from appearing below a live or saved EIP. */
    private boolean containsSavedEip(long base, long end) {
        long current = registers.getEip() & 0xFFFFFFFFL;
        if (current >= base && current < end) {
            return true;
        }
        for (Process process : kernel.getTable().getAll()) {
            long saved = process.getContext().getEip() & 0xFFFFFFFFL;
            if (saved >= base && saved < end) {
                return true;
            }
        }
        return false;
    }

    /**
     * Compares mapping flags while ignoring the frame and hardware-managed
     * accessed/dirty bits. All other changes make ownership validation fail.
     */
    private static boolean hasExactMappingFlags(int entry, int expected) {
        int ignored = Mmu.FRAME_MASK | Mmu.ENTRY_ACCESSED | Mmu.ENTRY_DIRTY;
        return (entry & ~ignored) == expected;
    }

    /**
     * Proves that publishing a shared table cannot replace a private or
     * divergent process directory entry. Existing shared tables must be
     * linked identically in every process before another module uses them.
     */
    private boolean areModuleDirectoryLinksCompatible(long base, long end) {
        long directoryBase = base & ~0x3FFFFFL;
        while (directoryBase < end) {
            int directoryIndex = (int) ((directoryBase >>> 22) & 0x3FF);
            Integer shared = sharedTables.get(directoryIndex);
            for (Process process : kernel.getTable().getAll()) {
                int directory = process.getContext().getCr3();
                int link = memory.readWord(directory + directoryIndex * 4);
                if (shared == null) {
                    if (link != 0) {
                        return false;
                    }
                } else if (!hasExactMappingFlags(link, Mmu.ENTRY_PRESENT)
                        || (link & Mmu.FRAME_MASK) != shared) {
                    return false;
                }
            }
            directoryBase += 0x400000L;
        }
        return true;
    }

    /** Checks shared and process-private leaves before reusing a VA page. */
    private boolean isVirtualPageMapped(long virtual) {
        int directoryIndex = (int) ((virtual >>> 22) & 0x3FF);
        int leafIndex = (int) ((virtual >>> 12) & 0x3FF);
        Integer shared = sharedTables.get(directoryIndex);
        if (shared != null && memory.readWord(shared + leafIndex * 4) != 0) {
            return true;
        }
        for (Process process : kernel.getTable().getAll()) {
            int directory = process.getContext().getCr3();
            int link = memory.readWord(directory + directoryIndex * 4);
            if ((link & Mmu.ENTRY_PRESENT) == 0) {
                continue;
            }
            int table = link & Mmu.FRAME_MASK;
            if (shared != null && table == shared) {
                continue;
            }
            if (memory.readWord(table + leafIndex * 4) != 0) {
                return true;
            }
        }
        return false;
    }

    /** Maps one relocated segment page by page so freed frames are reusable. */
    private void mapIsolatedKernelSegment(Segment segment,
            List<Integer> virtualPages, List<Integer> frames) {
        int virtual = segment.getVirtualAddress();
        int size = segment.getSize();
        byte[] data = segment.getData();
        int pageStart = virtual & ~Mmu.OFFSET_MASK;
        int offsetInPage = virtual & Mmu.OFFSET_MASK;
        int pages = segmentPages(segment);
        for (int page = 0; page < pages; page++) {
            int frame = allocateFrame();
            zeroFrame(frame);
            int from = (int) Math.max(0,
                    (long) page * Mmu.PAGE_SIZE - offsetInPage);
            int to = (int) Math.min(size,
                    (long) (page + 1) * Mmu.PAGE_SIZE - offsetInPage);
            for (int i = from; i < to; i++) {
                memory.writeByte(frame + ((offsetInPage + i) & Mmu.OFFSET_MASK),
                        data[i] & 0xFF);
            }
            int pageAddress = pageStart + page * Mmu.PAGE_SIZE;
            mapPage(pageAddress, frame, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
            virtualPages.add(pageAddress);
            frames.add(frame);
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

    /**
     * Returns the programs in process order, including their symbols and
     * segment metadata for read-only views and explicit pool rebuilds.
     *
     * @return an immutable copy of the programs retained for rebuilding
     */
    public List<Program> getRetainedPrograms() {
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
     * Returns the deterministic keyboard device of the machine.
     *
     * @return the keyboard device
     */
    public KeyboardDevice getKeyboard() {
        return keyboard;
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
     * Returns the physical frame backing the optional user-shared page.
     *
     * @return the shared physical frame, or {@code -1} when the boot image
     *         has no shared segment
     */
    public int getSharedUserFrame() {
        return sharedUserFrame;
    }

    /** @return the initial shared declaration, or {@code null} when absent */
    Segment getSharedUserSegment() {
        return sharedUserSegment;
    }

    /**
     * Returns the rebuild generation of this loader. The value changes on
     * every {@link #load(Program)} call, allowing UI installers to discard
     * bookkeeping for modules that belonged to an earlier machine image.
     *
     * @return the current loader-local machine generation
     */
    public long getMachineGeneration() {
        return machineGeneration;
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

    /** Restores and validates the optional user-shared page after a snapshot. */
    void restoreSharedUserState(int frame, Segment segment) {
        int directoryIndex = (SHARED_VA >>> 22) & 0x3FF;
        if (frame == -1 && segment == null) {
            if (sharedTables.containsKey(directoryIndex)) {
                throw new IllegalArgumentException(
                        "unexpected shared user page table");
            }
            sharedUserFrame = -1;
            sharedUserSegment = null;
            return;
        }
        if (frame < 0 || segment == null) {
            throw new IllegalArgumentException("invalid shared user state");
        }
        validateSharedSegment(segment);
        validateRestoredFrame(frame, "shared user page");
        Integer table = sharedTables.get(directoryIndex);
        if (table == null) {
            throw new IllegalArgumentException("shared user page table is missing");
        }
        int leaf = memory.readWord(table + ((SHARED_VA >>> 12) & 0x3FF) * 4);
        if (!hasExactMappingFlags(leaf,
                    Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US)
                || (leaf & Mmu.FRAME_MASK) != frame) {
            throw new IllegalArgumentException("shared user PTE mismatch");
        }
        int sharedLeafIndex = (SHARED_VA >>> 12) & 0x3FF;
        for (int index = 0; index < Mmu.PAGE_SIZE / 4; index++) {
            if (index != sharedLeafIndex && memory.readWord(table + index * 4) != 0) {
                throw new IllegalArgumentException(
                        "unexpected additional shared user mapping");
            }
        }
        sharedUserFrame = frame;
        sharedUserSegment = segment;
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
     * Checks the loader allocator's real free list rather than inferring
     * availability from the bump cursor.
     *
     * @param frame the physical frame byte address
     * @return whether the frame is currently available for allocation
     */
    public boolean isFrameFree(int frame) {
        return allocator.isFree(frame);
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
        Map<Integer, Integer> validated = new HashMap<>();
        Set<Integer> frames = new HashSet<>();
        if (tables != null) {
            for (Map.Entry<Integer, Integer> entry : tables.entrySet()) {
                Integer index = entry.getKey();
                Integer table = entry.getValue();
                if (index == null || table == null || index < 0 || index >= 1024) {
                    throw new IllegalArgumentException("invalid shared table index");
                }
                validateRestoredFrame(table, "shared page table");
                if (!frames.add(table)) {
                    throw new IllegalArgumentException(
                            "shared page-table frames must be unique");
                }
                validated.put(index, table);
            }
        }
        sharedTables.clear();
        sharedTables.putAll(validated);
    }

    /** Validates one loader-owned physical frame in a current snapshot. */
    private void validateRestoredFrame(int frame, String description) {
        if (frame < FIRST_FRAME || frame >= allocator.limit
                || (frame & Mmu.OFFSET_MASK) != 0 || allocator.isFree(frame)) {
            throw new IllegalArgumentException(
                    "invalid restored " + description + ": " + frame);
        }
    }

    /** @return a deep copy of the physical free ranges for snapshots */
    List<int[]> getAllocatorFreeRanges() {
        return allocator.getFreeRanges();
    }

    /** Restores the bump cursor and physical free list after a snapshot. */
    void restoreAllocatorState(int next, List<int[]> freeRanges) {
        allocator.restoreState(next, freeRanges);
    }

    /** @return the next loader-local module identifier for snapshots */
    long getNextKernelModuleId() {
        return nextKernelModuleId;
    }

    /** Restores module handles after their images and mappings were read. */
    void restoreKernelModules(List<LoadedKernelModule> modules, long nextId) {
        if (modules == null || nextId <= 0) {
            throw new IllegalArgumentException("invalid module registry");
        }
        Map<Long, LoadedKernelModule> restored = new LinkedHashMap<>();
        Set<Integer> usedFrames = collectRestoredOwnedFrames();
        for (LoadedKernelModule module : modules) {
            if (module == null || module.getId() <= 0
                    || module.getId() >= nextId
                    || restored.containsKey(module.getId())) {
                throw new IllegalArgumentException("invalid module identifier");
            }
            long base = module.getBaseAddress() & 0xFFFFFFFFL;
            long end = module.getEndAddress() & 0xFFFFFFFFL;
            if (base < (KERNEL_MODULE_VA & 0xFFFFFFFFL)
                    || end > (MMIO_BASE & 0xFFFFFFFFL) || base >= end) {
                throw new IllegalArgumentException("invalid module range");
            }
            for (LoadedKernelModule other : restored.values()) {
                long otherBase = other.getBaseAddress() & 0xFFFFFFFFL;
                long otherEnd = other.getEndAddress() & 0xFFFFFFFFL;
                if (base < otherEnd && otherBase < end) {
                    throw new IllegalArgumentException("overlapping module range");
                }
            }
            validateRestoredModule(module, usedFrames);
            restored.put(module.getId(), module);
        }
        kernelModules.clear();
        kernelModules.putAll(restored);
        nextKernelModuleId = nextId;
        clearPendingModule();
    }

    /**
     * Collects frames whose ownership is already known before module handles
     * are validated. Shared tables may occur once per process link, but every
     * other page table and all process directories must have unique ownership.
     */
    private Set<Integer> collectRestoredOwnedFrames() {
        Set<Integer> usedFrames = new HashSet<>();
        Set<Integer> sharedFrames = new HashSet<>();
        for (int table : sharedTables.values()) {
            validateRestoredFrame(table, "shared page table");
            if (!sharedFrames.add(table) || !usedFrames.add(table)) {
                throw new IllegalArgumentException(
                        "shared page-table frames must be unique");
            }
        }
        for (Process process : kernel.getTable().getAll()) {
            int directory = process.getContext().getCr3();
            validateRestoredFrame(directory, "process directory");
            if (!usedFrames.add(directory)) {
                throw new IllegalArgumentException(
                        "process directory ownership is aliased");
            }
            for (int index = 0; index < 1024; index++) {
                int link = memory.readWord(directory + index * 4);
                Integer expectedShared = sharedTables.get(index);
                if (expectedShared != null) {
                    if (!hasExactMappingFlags(link, Mmu.ENTRY_PRESENT)
                            || (link & Mmu.FRAME_MASK) != expectedShared) {
                        throw new IllegalArgumentException(
                                "shared process link mismatch");
                    }
                    continue;
                }
                if ((link & Mmu.ENTRY_PRESENT) == 0) {
                    continue;
                }
                int table = link & Mmu.FRAME_MASK;
                validateRestoredFrame(table, "process page table");
                if (sharedFrames.contains(table) || !usedFrames.add(table)) {
                    throw new IllegalArgumentException(
                            "process page-table ownership is aliased");
                }
            }
        }
        for (int frame : new int[] {idtFrame, parkFrame, upcallScratchFrame,
                sharedUserFrame}) {
            if (frame >= 0) {
                validateRestoredFrame(frame, "shared loader page");
                if (!usedFrames.add(frame)) {
                    throw new IllegalArgumentException(
                            "shared loader page ownership is aliased");
                }
            }
        }
        return usedFrames;
    }

    /** Proves that a restored handle agrees with its image and real PTEs. */
    private void validateRestoredModule(LoadedKernelModule module,
            Set<Integer> usedFrames) {
        if ((module.getBaseAddress() & Mmu.OFFSET_MASK) != 0
                || (module.getEndAddress() & Mmu.OFFSET_MASK) != 0) {
            throw new IllegalArgumentException("unaligned module range");
        }
        Program relocated = module.getImage().relocate(module.getLoadDelta());
        List<Integer> expectedPages = new ArrayList<>();
        long minimum = Long.MAX_VALUE;
        long maximum = -1;
        for (Segment segment : relocated.getSegments()) {
            if ((segment.getFlags() & Segment.FLAG_SHARED) != 0) {
                throw new IllegalArgumentException(
                        "kernel modules cannot contain user-shared segments");
            }
            long start = segment.getVirtualAddress() & 0xFFFFFFFFL;
            long end = start + Math.max(segment.getSize(), 1);
            long pageStart = start & ~Mmu.OFFSET_MASK;
            long pageEnd = (end + Mmu.OFFSET_MASK) & ~Mmu.OFFSET_MASK;
            minimum = Math.min(minimum, pageStart);
            maximum = Math.max(maximum, pageEnd);
            int pages = segmentPages(segment);
            for (int page = 0; page < pages; page++) {
                expectedPages.add((int) (pageStart + page * Mmu.PAGE_SIZE));
            }
        }
        if (minimum != (module.getBaseAddress() & 0xFFFFFFFFL)
                || maximum != (module.getEndAddress() & 0xFFFFFFFFL)
                || !expectedPages.equals(module.getVirtualPages())) {
            throw new IllegalArgumentException("module image/range mismatch");
        }
        for (int i = 0; i < expectedPages.size(); i++) {
            int virtual = expectedPages.get(i);
            int frame = module.getFrameAddresses().get(i);
            validateRestoredFrame(frame, "module frame");
            if (!usedFrames.add(frame)) {
                throw new IllegalArgumentException(
                        "module frame ownership is aliased");
            }
            int directoryIndex = (virtual >>> 22) & 0x3FF;
            Integer table = sharedTables.get(directoryIndex);
            if (table == null) {
                throw new IllegalArgumentException("module page table is missing");
            }
            int leaf = memory.readWord(
                    table + ((virtual >>> 12) & 0x3FF) * 4);
            if (!hasExactMappingFlags(leaf,
                        Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW)
                    || (leaf & Mmu.FRAME_MASK) != frame) {
                throw new IllegalArgumentException("module PTE mismatch");
            }
            for (Process process : kernel.getTable().getAll()) {
                int link = memory.readWord(process.getContext().getCr3()
                        + directoryIndex * 4);
                if (!hasExactMappingFlags(link, Mmu.ENTRY_PRESENT)
                        || (link & Mmu.FRAME_MASK) != table) {
                    throw new IllegalArgumentException("module process link mismatch");
                }
            }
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
        idtFrame = allocateFrame();
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(idtFrame + i, 0);
        }
        parkFrame = allocateFrame();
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
     * and keyboard are user-accessible; timer and swap are kernel-only.
     */
    private void mapDevicePages() {
        mapMmioPage(timer, Mmu.ENTRY_PRESENT);
        mapMmioPage(console, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapMmioPage(keyboard, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mapMmioPage(swap, Mmu.ENTRY_PRESENT);
    }

    private void mapMmioPage(Device device, int permissions) {
        int base = device.getMmioBase() & ~Mmu.OFFSET_MASK;
        mapPage(base, device.getMmioBase(), permissions);
    }

    // --- per-process address space ------------------------------------

    /**
     * Rejects private process layouts that could write through a shared
     * table and proves that repeated shared declarations match the boot image.
     * The complete module region is reserved for ring-0 installations, even
     * while it is empty, and every check runs before frame allocation.
     */
    private void validateProcessLayout(Program program) {
        if (program.getSegments().isEmpty()) {
            throw new IllegalArgumentException("program has no segments");
        }
        long regionBase = KERNEL_MODULE_VA & 0xFFFFFFFFL;
        long regionEnd = MMIO_BASE & 0xFFFFFFFFL;
        int sharedDirectoryIndex = (SHARED_VA >>> 22) & 0x3FF;
        // Collect all pages claimed by private segments to detect
        // segment-vs-segment and segment-vs-stack overlap (issue #153).
        java.util.Set<Long> claimedPages = new java.util.HashSet<>();
        long stackBottom = (STACK_TOP_VA - (long) stackPages * Mmu.PAGE_SIZE)
                & 0xFFFFFFFFL;
        long stackTop = STACK_TOP_VA & 0xFFFFFFFFL;
        Segment sharedDeclaration = null;
        for (Segment segment : program.getSegments()) {
            if ((segment.getFlags() & Segment.FLAG_SHARED) != 0) {
                if (sharedDeclaration != null) {
                    throw new IllegalArgumentException(
                            "a program needs at most one shared segment");
                }
                sharedDeclaration = segment;
                validateSharedSegment(segment);
                if (sharedUserSegment == null) {
                    throw new IllegalArgumentException(
                            "the initial program must define the shared segment");
                }
                if (!sameSharedSegment(sharedUserSegment, segment)) {
                    throw new IllegalArgumentException(
                            "shared segment differs from the initial program");
                }
                continue;
            }
            long start = segment.getVirtualAddress() & 0xFFFFFFFFL;
            long end = start + Math.max(segment.getSize(), 1);
            if (end > 0x1_0000_0000L) {
                throw new IllegalArgumentException(
                        "process segment wraps the 32-bit address space");
            }
            if (start < regionEnd && regionBase < end) {
                throw new IllegalArgumentException(
                        "process segment overlaps the reserved kernel module region");
            }
            // Segment-vs-stack overlap: the stack is mapped after the
            // segments and would silently overwrite segment PTEs.
            if (start < stackTop && stackBottom < end) {
                throw new IllegalArgumentException(
                        "process segment overlaps the user stack range");
            }
            long pageStart = start & ~Mmu.OFFSET_MASK;
            long pageEnd = (end + Mmu.OFFSET_MASK) & ~Mmu.OFFSET_MASK;
            for (long page = pageStart; page < pageEnd; page += Mmu.PAGE_SIZE) {
                int directoryIndex = (int) ((page >>> 22) & 0x3FF);
                if (sharedTables.containsKey(directoryIndex)
                        || (sharedUserSegment != null
                                && directoryIndex == sharedDirectoryIndex)) {
                    throw new IllegalArgumentException(
                            "process segment overlaps a shared page table");
                }
                // Segment-vs-segment overlap: a later mapSegment would
                // silently overwrite an earlier PTE, leaking frames.
                if (!claimedPages.add(page)) {
                    throw new IllegalArgumentException(
                            "process segments overlap at page 0x"
                                    + Long.toHexString(page));
                }
            }
        }
    }

    /**
     * Maps every private segment of the program at its own virtual address
     * and copies its data into fresh physical frames. A shared segment is
     * already mapped machine-wide and is skipped. With a frame pool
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
            if ((segment.getFlags() & Segment.FLAG_SHARED) == 0) {
                mapSegment(segment);
            }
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
        int frameBase = allocateFrames(pages);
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
        int frameBase = allocateFrames(stackPages);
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
        int frameBase = allocateFrames(kernelStackPages);
        return KERNEL_MAP_VA + frameBase + kernelStackPages * Mmu.PAGE_SIZE;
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
     * {@code virtualBase}, allocating and linking it on first use. Process
     * construction never falls back to a shared table for a private segment:
     * shared mappings are built only while {@code buildingTables == sharedTables}.
     */
    private int tableFor(int virtualBase) {
        long address = virtualBase & 0xFFFFFFFFL;
        int directoryIndex = (virtualBase >>> 22) & 0x3FF;
        if (buildingTables != sharedTables
                && ((address >= (KERNEL_MODULE_VA & 0xFFFFFFFFL)
                        && address < (MMIO_BASE & 0xFFFFFFFFL))
                        || sharedTables.containsKey(directoryIndex))) {
            throw new IllegalStateException(
                    "a private process mapping cannot use a shared page table");
        }
        Integer table = buildingTables.get(directoryIndex);
        if (table == null) {
            table = allocateFrame();
            for (int i = 0; i < Mmu.PAGE_SIZE / 4; i++) {
                memory.writeWord(table + i * 4, 0);
            }
            buildingTables.put(directoryIndex, table);
            if (buildingDirectory >= 0) {
                writeWordTransactional(buildingDirectory + directoryIndex * 4,
                        table | Mmu.ENTRY_PRESENT);
            }
        }
        return table;
    }

    private void mapPage(int virtualBase, int physicalBase, int permissions) {
        int table = tableFor(virtualBase);
        int leafIndex = (virtualBase >>> 12) & 0x3FF;
        writeWordTransactional(table + leafIndex * 4,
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

    /** Allocates one frame and records it in an active module transaction. */
    private int allocateFrame() {
        int frame = allocator.allocate();
        if (moduleTransaction != null) {
            moduleTransaction.frames.add(frame);
        }
        return frame;
    }

    /** Allocates a contiguous range and records it in a module transaction. */
    private int allocateFrames(int count) {
        int base = allocator.allocatePages(count);
        if (moduleTransaction != null) {
            for (int page = 0; page < count; page++) {
                moduleTransaction.frames.add(base + page * Mmu.PAGE_SIZE);
            }
        }
        return base;
    }

    private void zeroFrame(int frame) {
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(frame + i, 0);
        }
    }

    /** Returns one frame to the free list and clears it before reuse. */
    private void releaseFrame(int frame) {
        allocator.free(frame);
        zeroFrame(frame);
    }

    private void beginModuleTransaction() {
        if (moduleTransaction != null || pendingModuleTransaction != null) {
            throw new IllegalStateException(
                    "the previous kernel module activation is still pending");
        }
        moduleTransaction = new ModuleTransaction(sharedTables,
                allocator.getNext(), allocator.getFreeRanges(), nextKernelModuleId);
    }

    /** Saves the old value of every existing word changed by a transaction. */
    private void writeWordTransactional(int address, int value) {
        if (moduleTransaction == null) {
            memory.writeWord(address, value);
            return;
        }
        moduleTransaction.wordBackups.putIfAbsent(address,
                memory.readWord(address));
        memory.writeWord(address, value);
    }

    /** Restores all visible and allocator state after a failed installation. */
    private void rollbackModuleTransaction() {
        ModuleTransaction transaction = moduleTransaction;
        if (transaction == null) {
            return;
        }
        restoreModuleTransaction(transaction);
        moduleTransaction = null;
    }

    /** Restores the word, table and allocator state captured by a transaction. */
    private void restoreModuleTransaction(ModuleTransaction transaction) {
        for (Map.Entry<Integer, Integer> entry
                : transaction.wordBackups.entrySet()) {
            memory.writeWord(entry.getKey(), entry.getValue());
        }
        sharedTables.clear();
        sharedTables.putAll(transaction.sharedTables);
        allocator.restoreState(transaction.allocatorNext,
                transaction.freeRanges);
        for (int frame : transaction.frames) {
            zeroFrame(frame);
        }
    }

    /** The chosen virtual range and relocation delta of one installation. */
    private static final class ModulePreparation {
        final int baseAddress;
        final int endAddress;
        final int delta;

        ModulePreparation(int baseAddress, int endAddress, int delta) {
            this.baseAddress = baseAddress;
            this.endAddress = endAddress;
            this.delta = delta;
        }
    }

    /** Validated leaf and table changes needed to retire one module. */
    private static final class UnloadPlan {
        final Set<Integer> clearAddresses;
        final Map<Integer, Integer> emptyTables;

        UnloadPlan(Set<Integer> clearAddresses, Map<Integer, Integer> emptyTables) {
            this.clearAddresses = clearAddresses;
            this.emptyTables = emptyTables;
        }
    }

    /** Undo state captured before an atomic module installation. */
    private static final class ModuleTransaction {
        final Map<Integer, Integer> wordBackups = new HashMap<>();
        final Map<Integer, Integer> sharedTables;
        final int allocatorNext;
        final List<int[]> freeRanges;
        final long nextKernelModuleId;
        final List<Integer> frames = new ArrayList<>();

        ModuleTransaction(Map<Integer, Integer> sharedTables, int allocatorNext,
                List<int[]> freeRanges, long nextKernelModuleId) {
            this.sharedTables = new HashMap<>(sharedTables);
            this.allocatorNext = allocatorNext;
            this.freeRanges = freeRanges;
            this.nextKernelModuleId = nextKernelModuleId;
        }
    }

    /**
     * A bump allocator with a coalescing free list. Ordinary allocations stay
     * contiguous; released module pages are reused before the bump cursor
     * advances. All addresses are physical byte addresses.
     */
    private static final class FrameAllocator {
        private int limit;
        private int next;
        /** Sorted ranges, each containing {first byte address, page count}. */
        private final List<int[]> freeRanges = new ArrayList<>();

        FrameAllocator(int start, int limit) {
            this.next = start;
            this.limit = limit;
        }

        void setLimit(int limit) {
            this.limit = limit;
        }

        void reset() {
            next = FIRST_FRAME;
            freeRanges.clear();
        }

        int getNext() {
            return next;
        }

        void setNext(int value) {
            if (value < FIRST_FRAME || value > limit
                    || (value & Mmu.OFFSET_MASK) != 0) {
                throw new IllegalArgumentException("invalid allocator cursor");
            }
            next = value;
        }

        int allocate() {
            for (int index = 0; index < freeRanges.size(); index++) {
                int[] range = freeRanges.get(index);
                if (range[1] == 0) {
                    continue;
                }
                int frame = range[0];
                range[0] += Mmu.PAGE_SIZE;
                range[1]--;
                if (range[1] == 0) {
                    freeRanges.remove(index);
                }
                return frame;
            }
            if (next + Mmu.PAGE_SIZE > limit) {
                throw new IllegalStateException("out of physical memory");
            }
            int frame = next;
            next += Mmu.PAGE_SIZE;
            return frame;
        }

        int allocatePages(int count) {
            if (count <= 0) {
                throw new IllegalArgumentException("page count must be positive");
            }
            for (int index = 0; index < freeRanges.size(); index++) {
                int[] range = freeRanges.get(index);
                if (range[1] < count) {
                    continue;
                }
                int base = range[0];
                range[0] += count * Mmu.PAGE_SIZE;
                range[1] -= count;
                if (range[1] == 0) {
                    freeRanges.remove(index);
                }
                return base;
            }
            long bytes = (long) count * Mmu.PAGE_SIZE;
            if ((long) next + bytes > limit) {
                throw new IllegalStateException("out of physical memory");
            }
            int base = next;
            next += (int) bytes;
            return base;
        }

        /** Returns one frame, rejecting duplicate or overlapping frees. */
        void free(int frame) {
            if (frame < FIRST_FRAME || frame >= next || frame >= limit
                    || (frame & Mmu.OFFSET_MASK) != 0) {
                throw new IllegalArgumentException("invalid frame free: " + frame);
            }
            List<int[]> sorted = new ArrayList<>();
            for (int[] range : freeRanges) {
                sorted.add(range.clone());
            }
            sorted.add(new int[] {frame, 1});
            sorted.sort((a, b) -> Integer.compare(a[0], b[0]));
            List<int[]> merged = new ArrayList<>();
            for (int[] range : sorted) {
                if (!merged.isEmpty()) {
                    int[] previous = merged.get(merged.size() - 1);
                    long previousEnd = (long) previous[0]
                            + (long) previous[1] * Mmu.PAGE_SIZE;
                    if (previousEnd == range[0]) {
                        previous[1] += range[1];
                        continue;
                    }
                    if (previousEnd > range[0]) {
                        throw new IllegalArgumentException(
                                "duplicate or overlapping frame free");
                    }
                }
                merged.add(range);
            }
            freeRanges.clear();
            freeRanges.addAll(merged);
        }

        boolean isFree(int frame) {
            if ((frame & Mmu.OFFSET_MASK) != 0) {
                return false;
            }
            if (frame >= next && frame < limit) {
                return true;
            }
            for (int[] range : freeRanges) {
                long end = (long) range[0]
                        + (long) range[1] * Mmu.PAGE_SIZE;
                if (frame >= range[0] && frame < end) {
                    return true;
                }
            }
            return false;
        }

        int availablePages() {
            long available = (limit - next) / Mmu.PAGE_SIZE;
            for (int[] range : freeRanges) {
                available += range[1];
            }
            return (int) Math.min(Integer.MAX_VALUE, available);
        }

        List<int[]> getFreeRanges() {
            List<int[]> copy = new ArrayList<>();
            for (int[] range : freeRanges) {
                copy.add(range.clone());
            }
            return copy;
        }

        void restoreState(int restoredNext, List<int[]> ranges) {
            setNext(restoredNext);
            if (ranges == null) {
                throw new IllegalArgumentException("free ranges must not be null");
            }
            long previousEnd = FIRST_FRAME;
            List<int[]> copy = new ArrayList<>();
            for (int[] range : ranges) {
                if (range == null || range.length != 2 || range[1] <= 0
                        || range[0] < FIRST_FRAME
                        || (range[0] & Mmu.OFFSET_MASK) != 0
                        || range[0] < previousEnd) {
                    throw new IllegalArgumentException("invalid free range");
                }
                long end = (long) range[0]
                        + (long) range[1] * Mmu.PAGE_SIZE;
                if (end > restoredNext || end > limit) {
                    throw new IllegalArgumentException("invalid free range end");
                }
                copy.add(range.clone());
                previousEnd = end;
            }
            freeRanges.clear();
            freeRanges.addAll(copy);
        }
    }
}
