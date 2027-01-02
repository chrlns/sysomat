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

import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.MemoryRangeException;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.DoubleFaultException;
import pub.source.sysomat.machine.cpu.T386SxCpu;
import pub.source.sysomat.machine.cpu.InterruptHandler;
import pub.source.sysomat.machine.cpu.PageFaultException;
import pub.source.sysomat.machine.cpu.SyntheticPageFaultException;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.TrapFrame;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;
import pub.source.sysomat.scheduler.Scheduler;
import pub.source.sysomat.stats.ProcessTiming;
import pub.source.sysomat.stats.ProcessTimingTracker;
import java.util.ArrayList;
import java.util.List;

/**
 * The default operating system of tasks T5.1 and T5.2 (AGENTS.md
 * sections 3.3, 4.3 and 4.6): the Java kernel side that manages the
 * {@link ProcessTable}, performs context switches, dispatches the
 * syscalls, serves the timer and ends faulting processes. It runs
 * outside the simulated CPU and changes the machine only through the
 * same structures guest code uses: the register file ({@code cr3},
 * {@code ksp}), the page directories, the trap frame and the device
 * registers.
 *
 * <p>A context switch ({@link #switchTo(Process, TrapFrame)}) saves the running process's
 * {@link ProcessContext} from the live register file and loads the
 * target's. When the switch happens inside trap delivery — the normal
 * case for syscalls, the timer and exceptions — the caller passes the
 * {@link TrapFrame}: the live {@code eip}, {@code esp} and
 * {@code eflags} are then the trapping or kernel-side values, so the
 * kernel takes the interrupted user state from the frame, and it
 * redirects the frame so the machine resumes the target process after
 * the implicit {@code iret}. Changing {@code cr3} flushes the TLB,
 * like the reload of the control register on real hardware (AGENTS.md
 * section 4.4). User processes are dispatched with interrupts enabled:
 * the kernel does the {@code sti} that ring-3 code cannot execute
 * (section 4.2), so the timer can wake sleeping processes.</p>
 *
 * <p>The syscalls of AGENTS.md section 4.6 arrive through the handler
 * from {@link #createSyscallHandler()} (vector {@code 0x80}, DPL 3):
 * {@code exit}, {@code write}, {@code yield} and {@code sleep}. The
 * handler from {@link #createTimerHandler()} (vector 32) wakes
 * processes whose sleep count reached zero; the handler from
 * {@link #createFaultHandler()} (vectors 0, 6, 13, 14) ends the
 * current process when it faults from ring 3 — a faulty process
 * terminates itself, the machine keeps running. When no process is
 * ready the CPU waits for an interrupt; when all processes are
 * terminated the machine stops.</p>
 *
 * <p>The kernel also owns the {@link BootInfo} page: it writes the
 * machine shape at construction and records every process's page
 * directory as processes are added. Scheduling decisions come from the
 * injected {@link Scheduler} (task T5.3: the timer period is the
 * round-robin quantum), and the {@link ProcessTimingTracker} records
 * waiting, running and sojourn times in logical time.</p>
 *
 * <p>Parts of the operating system can be replaced by guest code
 * (AGENTS.md section 3.3, task T6.6): the kernel implements the
 * {@link UpcallGateway} and runs a SysC {@code sched_pick} or
 * {@code page_victim} function in ring 0 with interrupts disabled and a
 * bounded instruction budget; an invalid result, an exception or a
 * budget overrun falls back to the Java strategy and is reported to the
 * {@link EventLog} set through {@link #setEventLog(EventLog)}. A guest
 * page-fault handler replaces the Java one through its IDT entry; the Java
 * {@link PageFaultHandler} set through {@link #setPageFaultHandler(PageFaultHandler)}
 * serves vector 14 while no guest handler is present.</p>
 */
public class Kernel implements UpcallGateway {

    /** The software-interrupt vector a user program uses for syscalls. */
    public static final int SYSCALL_VECTOR = 0x80;
    /** Syscall number: {@code exit(code)}. */
    public static final int SYS_EXIT = 1;
    /** Syscall number: {@code write(addr, len)}. */
    public static final int SYS_WRITE = 2;
    /** Syscall number: {@code yield()}. */
    public static final int SYS_YIELD = 3;
    /** Syscall number: {@code sleep(ticks)}. */
    public static final int SYS_SLEEP = 4;
    /**
     * The exception vectors that end a ring-3 process with a visible
     * cause (AGENTS.md section 4.6): #DE, #UD, #GP and #PF.
     */
    public static final int[] FAULT_VECTORS = {0, 6, 13, 14};

    private final Registers registers;
    private final PhysicalMemory memory;
    private final Mmu mmu;
    private final T386SxCpu cpu;
    private final ConsoleDevice console;
    private final Tlb tlb;
    private final BootInfo bootInfo;
    private final ProcessTable table;
    private Scheduler scheduler;
    private final ProcessTimingTracker timing = new ProcessTimingTracker();

    /**
     * The instruction budget of one guest upcall (AGENTS.md section
     * 3.3, task T6.6): the guest function must return within it, or the
     * upcall fails with {@link UpcallFailedException.Reason#BUDGET_EXCEEDED}
     * and the Java strategy decides.
     */
    public static final int UPCALL_BUDGET = 100_000;

    /**
     * Maximum number of page-fault retries while translating one upcall
     * stack range. A handler that continually evicts a page needed by the
     * same range must not keep the Java kernel in an endless loop.
     */
    private static final int MAX_STACK_FAULT_RETRIES = 64;

    /**
     * The sentinel return address of an upcall: the runner pushes it as
     * the return address and stops when the guest function rets to it.
     * Address 0 is never mapped, so a guest that transfers control
     * there by accident stops the upcall instead of executing garbage.
     */
    private static final int UPCALL_SENTINEL = 0;

    /**
     * The present bit of an IDT entry's flags word (AGENTS.md section
     * 4.3: handler address at entry+0, flags at entry+4 with bit 0
     * present and bits 1-2 DPL).
     */
    private static final int IDT_PRESENT = 1;

    /** The optional Java page-fault strategy for vector 14 (T6.6). */
    private PageFaultHandler pageFaultHandler;
    /** The optional run-protocol sink for kernel events (T6.6). */
    private EventLog eventLog;
    /** The single Java fault-handler instance (vectors 0, 6, 13, 14). */
    private final InterruptHandler faultHandler;
    /** The vector a masked exception vector delivered during an upcall. */
    private int upcallFaultVector = -1;
    /** Records an exception delivered during an upcall (T6.6). */
    private final InterruptHandler upcallFaultRecorder =
            (vector, frame, regs) -> upcallFaultVector = vector;
    /** The scratch page the upcall arrays live on; {@code -1} when unset. */
    private int upcallScratchVa = -1;
    private int upcallScratchPhys = -1;
    /** Re-entrancy guard: true while a guest upcall is running (issue #162). */
    private boolean upcallActive = false;

    /**
     * Creates the kernel, writes the boot-info header and clears the
     * process table.
     *
     * @param registers    the live register file, not {@code null}
     * @param memory       the physical memory, not {@code null}
     * @param mmu          the MMU (address translation for
     *                     {@code write}, TLB for context switches),
     *                     not {@code null}
     * @param cpu          the CPU the kernel stops or lets wait when
     *                     no process is ready, not {@code null}
     * @param console      the console device the {@code write} syscall
     *                     outputs to, not {@code null}
     * @param scheduler    the scheduling policy, not {@code null}
     * @param poolStart    the physical address of the first free frame
     * @param poolSize     the frame pool size in bytes
     * @param swapSlots    the number of swap slots
     * @param maxProcesses the maximum process count, within
     *                   {@link BootInfo#MAX_PROCESS_LIMIT}
     */
    public Kernel(Registers registers, PhysicalMemory memory, Mmu mmu,
            T386SxCpu cpu, ConsoleDevice console, Scheduler scheduler,
            int poolStart, int poolSize, int swapSlots, int maxProcesses) {
        if (registers == null || memory == null || mmu == null || cpu == null
                || console == null || scheduler == null) {
            throw new IllegalArgumentException(
                    "registers, memory, mmu, cpu, console and scheduler"
                            + " must not be null");
        }
        this.registers = registers;
        this.memory = memory;
        this.mmu = mmu;
        this.cpu = cpu;
        this.console = console;
        this.scheduler = scheduler;
        this.tlb = mmu.getTlb();
        this.bootInfo = new BootInfo(memory);
        this.bootInfo.writeHeader(poolStart, poolSize, swapSlots, maxProcesses);
        this.table = new ProcessTable(maxProcesses);
        this.faultHandler = this::onFaultDispatch;
    }

    /**
     * Adds a process to the table and records its page directory in the
     * boot-info page.
     *
     * @param context the initial context, not {@code null}
     * @return the new process in state {@link ProcessState#READY}
     * @throws IllegalStateException when the table is full
     */
    public Process addProcess(ProcessContext context) {
        Process process = table.add(context);
        bootInfo.setCr3(process.getPid(), context.getCr3());
        timing.submitted(process.getPid(), cpu.getLogicalTime());
        return process;
    }

    /**
     * Switches to the target process without a trap in flight: the live
     * register file is captured as-is. Used for the first dispatch and
     * for scheduler-driven switches between steps.
     *
     * @param target the process to run next, not {@code null}
     */
    public void switchTo(Process target) {
        switchTo(target, null);
    }

    /**
     * Switches to the target process. With a {@code frame}, the switch
     * happens inside trap delivery: the outgoing process's interrupted
     * user state is taken from the frame (the live {@code eip},
     * {@code esp} and {@code eflags} are the trapping or kernel-side
     * values), and the frame is redirected so the machine resumes the
     * target after the implicit {@code iret}.
     *
     * @param target the process to run next, not {@code null} and not
     *               terminated
     * @param frame  the trap frame of the delivery, or {@code null}
     *               when no trap is in flight
     * @throws IllegalStateException when the target is terminated
     */
    public void switchTo(Process target, TrapFrame frame) {
        if (target == null) {
            throw new IllegalArgumentException("target must not be null");
        }
        if (target.getState() == ProcessState.TERMINATED) {
            throw new IllegalStateException(
                    "cannot switch to terminated process " + target.getPid());
        }
        Process current = table.getRunning();
        if (current != null && current != target
                && current.getState() != ProcessState.TERMINATED) {
            captureInto(current, frame);
            current.setState(ProcessState.READY);
            timing.leftRunning(current.getPid(), cpu.getLogicalTime());
        }
        int oldCr3 = registers.getCr3();
        target.getContext().applyTo(registers);
        if (registers.getCr3() != oldCr3) {
            // Like a cr3 reload on real hardware: stale translations
            // of the previous address space must not serve (AGENTS.md
            // section 4.4). reload() also adopts the new cr3, so the
            // next lookup does not count a second, lazy flush.
            tlb.reload(registers.getCr3());
        }
        // User processes run with interrupts enabled; the kernel does
        // the sti that ring-3 code cannot execute (section 4.2), so the
        // timer can wake sleeping processes (section 4.6).
        int resumedEflags = target.getContext().getEflags() | Registers.FLAG_IF;
        registers.setEflags(resumedEflags);
        timing.dispatched(target.getPid(), cpu.getLogicalTime(),
                target.getState() == ProcessState.READY);
        target.setState(ProcessState.RUNNING);
        table.setRunning(target);
        if (frame != null) {
            // Redirect the delivery so the implicit iret resumes the
            // target process with its own stack and flags. All
            // processes are ring-3 (ProcessContext has no CPL field),
            // so the frame must always be normalized to USER_CS and
            // carry the target's user esp — even for a same-ring
            // delivery where the frame has no savedEsp field (issue
            // #197). TrapFrame.setTargetEsp/getTargetEsp handle both
            // frame layouts.
            frame.setEip(target.getContext().getEip());
            frame.setEflags(resumedEflags);
            frame.setCs(Registers.USER_CS);
            if (frame.isRingSwitch()) {
                frame.setSavedEsp(target.getContext().getEsp());
                frame.setSavedSs(Registers.USER_SS);
            } else {
                frame.setTargetEsp(target.getContext().getEsp());
            }
        }
    }

    /**
     * Ends a process with a clean exit code of 0.
     *
     * @param process the process to terminate, not {@code null}
     */
    public void terminate(Process process) {
        terminate(process, 0, 0);
    }

    /**
     * Ends a process and records the visible cause: the exit code of an
     * {@code exit} syscall, or the fault vector and error code of an
     * exception that ended it.
     *
     * @param process     the process to terminate, not {@code null}
     * @param exitCode    the exit code
     * @param faultVector the ending vector, 0 for a clean exit
     */
    public void terminate(Process process, int exitCode, int faultVector) {
        if (process == null) {
            throw new IllegalArgumentException("process must not be null");
        }
        if (process.getState() == ProcessState.RUNNING) {
            timing.leftRunning(process.getPid(), cpu.getLogicalTime());
        }
        process.setState(ProcessState.TERMINATED);
        process.setExitCode(exitCode);
        process.setFaultVector(faultVector);
        timing.finished(process.getPid(), cpu.getLogicalTime());
        bootInfo.setCr3(process.getPid(), 0);
        if (table.getRunning() == process) {
            table.setRunning(null);
        }
    }

    // --- handler factories (registered on the CPU, AGENTS.md 3.3) -----

    /**
     * Creates the Java handler for the syscall vector {@code 0x80}
     * (DPL 3). The handler dispatches {@code exit}, {@code write},
     * {@code yield} and {@code sleep}.
     *
     * @return the Java handler for the syscall vector {@code 0x80}
     *         (DPL 3), dispatching {@code exit}, {@code write},
     *         {@code yield} and {@code sleep}
     */
    public InterruptHandler createSyscallHandler() {
        return (vector, frame, regs) -> dispatchSyscall(frame, regs);
    }

    /**
     * Creates the Java handler for timer vector 32. The handler wakes
     * processes whose sleep count reached zero.
     *
     * @return the Java handler for the timer vector 32: it wakes
     *         processes whose sleep count reached zero
     */
    public InterruptHandler createTimerHandler() {
        return (vector, frame, regs) -> onTimerInterrupt(frame);
    }

    /**
     * Creates the Java handler for the fault vectors 0, 6, 13 and 14.
     * A fault from ring 3 ends the current process with a visible cause;
     * a fault from ring 0 is a kernel bug. When a
     * {@link PageFaultHandler} is set
     * ({@link #setPageFaultHandler(PageFaultHandler)}), a page fault from
     * ring 3 goes to it first and only an unserved fault ends the process
     * (AGENTS.md section 3.3, task T6.6).
     *
     * @return the Java handler for the fault vectors 0, 6, 13 and 14: a
     *         fault from ring 3 ends the current process with a visible
     *         cause; a fault from ring 0 is a kernel bug. When a
     *         {@link PageFaultHandler} is set, a page fault from ring 3
     *         goes to it first and only an unserved fault ends the process
     */
    public InterruptHandler createFaultHandler() {
        return faultHandler;
    }

    // --- syscall dispatch (AGENTS.md 4.6) ------------------------------

    private void dispatchSyscall(TrapFrame frame, Registers regs) {
        Process current = table.getRunning();
        if (current == null) {
            // A syscall without a running process is a kernel logic
            // error. Signal it as a double fault so the CPU delivery
            // cascade handles it (issue #157).
            throw new DoubleFaultException(
                    "syscall without a running process");
        }
        switch (regs.getEax()) {
            case SYS_EXIT:
                terminate(current, regs.getEbx(), 0);
                dispatchNext(frame);
                break;
            case SYS_WRITE:
                sysWrite(current, regs.getEbx(), regs.getEcx(), frame);
                break;
            case SYS_YIELD:
                sysYield(current, frame);
                break;
            case SYS_SLEEP:
                sysSleep(current, regs.getEbx(), frame);
                break;
            default:
                // An unknown syscall number ends the process with a
                // visible cause, like any other invalid operation.
                terminate(current, 0xFF, SYSCALL_VECTOR);
                dispatchNext(frame);
                break;
        }
    }

    private void sysWrite(Process current, int addr, int len, TrapFrame frame) {
        if (len <= 0) {
            return;
        }
        try {
            // Translate and check the complete buffer before producing
            // output. The second pass uses the saved physical frames, so
            // a later page cannot make the first bytes appear from an
            // unrelated physical frame.
            TranslatedRange range = translateRange(addr, len, 3, false);
            int currentAddress = addr;
            int remaining = len;
            while (remaining > 0) {
                int offset = currentAddress & Mmu.OFFSET_MASK;
                int chunk = Math.min(remaining, Mmu.PAGE_SIZE - offset);
                int physical = range.physicalAddress(currentAddress);
                for (int i = 0; i < chunk; i++) {
                    console.writeRegister(ConsoleDevice.REG_DATA,
                            memory.readByte(physical + i));
                }
                currentAddress += chunk;
                remaining -= chunk;
            }
        } catch (PageFaultException fault) {
            // A Java syscall handler runs outside the interpreter. Ask
            // the CPU to deliver an ordinary #PF and retry the int after
            // the handler has served the page.
            throw new SyntheticPageFaultException(fault,
                    (vector, faultFrame, regs) ->
                            onSyntheticWriteFault(current, faultFrame, regs));
        } catch (MemoryRangeException e) {
            throw physicalFailure("write()", e);
        }
    }

    /**
     * Java fallback for a synthetic #PF raised by {@code write()}. A
     * configured Java page-fault strategy gets the same opportunity as
     * for a hardware fault. If it cannot serve the access, the syscall
     * retains its historical visible failure: exit code {@code 0xFF}
     * with vector 14.
     */
    private void onSyntheticWriteFault(Process current, TrapFrame frame,
            Registers regs) {
        if (pageFaultHandler != null) {
            try {
                pageFaultHandler.handle(PageFaultHandler.PAGE_FAULT_VECTOR,
                        frame, regs);
                reportVictimFallback();
                return;
            } catch (UnservedPageFaultException e) {
                reportVictimFallback();
            }
        }
        terminate(current, 0xFF, 14);
        dispatchNext(frame);
    }

    private static DoubleFaultException physicalFailure(String operation,
            MemoryRangeException cause) {
        return new DoubleFaultException(operation
                + " physical memory access failed: " + cause.getMessage(),
                cause);
    }

    /**
     * Translates every virtual page of a range and checks its complete
     * physical chunk before returning. The returned object retains the
     * frame numbers for the second, non-translating access pass.
     */
    private TranslatedRange translateRange(int virtualAddress, int length,
            int cpl, boolean write) {
        if (length <= 0) {
            throw new IllegalArgumentException("length must be positive");
        }
        long pageCount = ((long) (virtualAddress & Mmu.OFFSET_MASK) + length
                + Mmu.PAGE_SIZE - 1) / Mmu.PAGE_SIZE;
        int[] frames = new int[(int) pageCount];
        int current = virtualAddress;
        int remaining = length;
        int page = 0;
        while (remaining > 0) {
            int offset = current & Mmu.OFFSET_MASK;
            int chunk = Math.min(remaining, Mmu.PAGE_SIZE - offset);
            int physical = mmu.translateAddress(current, cpl,
                    registers.getCr3(), write);
            memory.checkAccess(physical, chunk, write);
            frames[page++] = physical & Mmu.FRAME_MASK;
            current += chunk;
            remaining -= chunk;
        }
        return new TranslatedRange(virtualAddress, length, frames);
    }

    /**
     * Translates an upcall stack range, serving missing pages directly
     * through the Java page-fault strategy. Unlike a CPU-delivered #PF,
     * this setup path deliberately has no guest IDT dispatch: the guest
     * function has not been entered yet. Retries are bounded because a
     * pathological eviction policy could otherwise keep invalidating the
     * range forever.
     */
    private TranslatedRange translateKernelStack(int virtualAddress,
            int length) {
        int retries = 0;
        while (true) {
            try {
                return translateRange(virtualAddress, length, 0, true);
            } catch (PageFaultException fault) {
                if (pageFaultHandler == null
                        || retries >= MAX_STACK_FAULT_RETRIES) {
                    throw new UpcallFailedException(
                            UpcallFailedException.Reason.KERNEL_STACK);
                }
                retries++;
                registers.setCr2(fault.getFaultAddress());
                try {
                    pageFaultHandler.handleKernelFault(fault.getErrorCode(),
                            registers);
                } catch (UnservedPageFaultException e) {
                    reportVictimFallback();
                    throw new UpcallFailedException(
                            UpcallFailedException.Reason.KERNEL_STACK);
                }
                reportVictimFallback();
            } catch (MemoryRangeException e) {
                throw physicalFailure("upcall kernel stack", e);
            }
        }
    }

    /** Writes one word through an already translated range. */
    private void writeTranslatedWord(TranslatedRange range, int virtualAddress,
            int value) {
        try {
            if ((virtualAddress & Mmu.OFFSET_MASK) <= Mmu.PAGE_SIZE - 4) {
                memory.writeWord(range.physicalAddress(virtualAddress), value);
                return;
            }
            // A word may straddle two virtual pages. All bytes were
            // preflighted, but their physical frames can differ.
            for (int i = 0; i < 4; i++) {
                memory.writeByte(range.physicalAddress(virtualAddress + i),
                        value >>> (i * 8));
            }
        } catch (MemoryRangeException e) {
            throw physicalFailure("upcall kernel stack write", e);
        }
    }

    /** The saved physical frame of each page in a translated range. */
    private static final class TranslatedRange {
        private final int virtualStart;
        private final int length;
        private final int[] frames;

        private TranslatedRange(int virtualStart, int length, int[] frames) {
            this.virtualStart = virtualStart;
            this.length = length;
            this.frames = frames;
        }

        private int physicalAddress(int virtualAddress) {
            // Unsigned subtraction also gives the right relative offset
            // if a 32-bit virtual range wraps at 0xFFFFFFFF.
            long delta = Integer.toUnsignedLong(virtualAddress - virtualStart);
            if (delta >= Integer.toUnsignedLong(length)) {
                throw new IllegalArgumentException(
                        "address outside translated range");
            }
            long page = (delta + (virtualStart & Mmu.OFFSET_MASK))
                    / Mmu.PAGE_SIZE;
            return frames[(int) page] + (virtualAddress & Mmu.OFFSET_MASK);
        }
    }

    private void sysYield(Process current, TrapFrame frame) {
        Process next = pickNext(current);
        if (next != null && next != current) {
            switchTo(next, frame);
        }
        // Nobody else is ready: the process keeps the CPU.
    }

    private void sysSleep(Process current, int ticks, TrapFrame frame) {
        if (ticks <= 0) {
            return;
        }
        captureInto(current, frame);
        current.setState(ProcessState.BLOCKED);
        current.setSleepTicks(ticks);
        timing.leftRunning(current.getPid(), cpu.getLogicalTime());
        table.setRunning(null);
        dispatchNext(frame);
    }

    // --- timer and faults ----------------------------------------------

    private void onTimerInterrupt(TrapFrame frame) {
        for (Process process : table.getAll()) {
            if (process.getState() == ProcessState.BLOCKED
                    && process.getSleepTicks() > 0) {
                process.setSleepTicks(process.getSleepTicks() - 1);
                if (process.getSleepTicks() == 0) {
                    process.setState(ProcessState.READY);
                    timing.becameReady(process.getPid(), cpu.getLogicalTime());
                }
            }
        }
        Process running = table.getRunning();
        if (running == null) {
            dispatchNext(frame);
            return;
        }
        // Round robin (task T5.3): the timer period is the quantum —
        // every timer interrupt hands the CPU to the next ready
        // process, if there is one. Other policies decide here too;
        // a policy that never preempts simply always returns the
        // running process.
        Process next = pickNext(running);
        if (next != null && next != running) {
            switchTo(next, frame);
        }
    }

    /**
     * The fault dispatch of {@link #createFaultHandler()}: a page fault
     * from ring 3 goes to the Java {@link PageFaultHandler} first when
     * one is set (AGENTS.md section 3.3, task T6.6); the machine retries
     * the faulting instruction once the handler served the fault. An
     * unserved fault ends the process with the typed cause as its exit
     * code ({@link java.lang.Enum#ordinal()}) and
     * vector 14. Every other fault keeps the old behaviour.
     */
    private void onFaultDispatch(int vector, TrapFrame frame,
            Registers regs) {
        if (vector == PageFaultHandler.PAGE_FAULT_VECTOR
                && pageFaultHandler != null && frame.isRingSwitch()) {
            try {
                pageFaultHandler.handle(vector, frame, regs);
                reportVictimFallback();
                return;
            } catch (UnservedPageFaultException e) {
                Process current = table.getRunning();
                if (current != null) {
                    terminate(current, e.getReason().ordinal(), vector);
                }
                reportVictimFallback();
                dispatchNext(frame);
                return;
            }
        }
        onFault(vector, frame);
    }

    /**
     * Reports the victim-selection fallback of the page-fault handler,
     * when its guest selector failed during the last fault (task T6.6).
     */
    private void reportVictimFallback() {
        if (pageFaultHandler == null) {
            return;
        }
        String reason = pageFaultHandler.takeLastVictimFallback();
        if (reason != null) {
            reportUpcallFallback(reason);
        }
    }

    private void onFault(int vector, TrapFrame frame) {
        if (!frame.isRingSwitch()) {
            // A fault in ring 0 is a kernel bug, not a process fault.
            // Signal it as a double fault so the CPU delivery cascade
            // handles it (issue #157: no RuntimeException may escape
            // cpu.step(); AGENTS.md section 3.3).
            throw new DoubleFaultException(
                    "exception " + vector + " in kernel mode");
        }
        Process current = table.getRunning();
        if (current != null) {
            int cause;
            if (frame.hasErrorCode()) {
                cause = frame.getErrorCode();
            } else if (vector == 0) {
                // #DE has vector 0 and no error code; without a sentinel
                // the termination is indistinguishable from exit(0)
                // (AGENTS.md section 4.6 requires a visible cause).
                cause = -1;
            } else {
                cause = vector;
            }
            terminate(current, cause, vector);
        }
        dispatchNext(frame);
    }

    // --- dispatch and helpers -------------------------------------------

    /**
     * Picks the next process to run after the current one left the CPU
     * (exit, sleep, fault, unknown syscall): the first ready process,
     * or — when there is none — the machine waits for an interrupt, or
     * stops when every process is terminated (AGENTS.md section 4.6).
     */
    private void dispatchNext(TrapFrame frame) {
        Process next = pickNext(null);
        if (next != null) {
            switchTo(next, frame);
        } else if (allTerminated()) {
            cpu.stop();
        } else {
            cpu.waitForInterrupt();
        }
    }

    /**
     * Asks the scheduler for the next process to run.
     *
     * @param current the process that holds the CPU, or {@code null}
     *            when none runs
     * @return the process to run next, or {@code null} when no process
     *         is ready
     */
    private Process pickNext(Process current) {
        List<Process> ready = new ArrayList<>();
        for (Process process : table.getAll()) {
            if (process.getState() == ProcessState.READY) {
                ready.add(process);
            }
        }
        int[] readyPids = new int[ready.size()];
        for (int i = 0; i < ready.size(); i++) {
            readyPids[i] = ready.get(i).getPid();
        }
        int pid = scheduler.pick(current == null ? -1 : current.getPid(),
                readyPids);
        return pid == -1 ? null : table.getByPid(pid);
    }

    private boolean allTerminated() {
        for (Process process : table.getAll()) {
            if (process.getState() != ProcessState.TERMINATED) {
                return false;
            }
        }
        return true;
    }

    /**
     * Saves a process's interrupted user state from the live register
     * file; during trap delivery the live {@code eip}, {@code esp} and
     * {@code eflags} are the trapping or kernel-side values, so they
     * come from the frame.
     */
    private void captureInto(Process process, TrapFrame frame) {
        process.getContext().captureFrom(registers);
        if (frame != null) {
            process.getContext().setEip(frame.getEip());
            process.getContext().setEflags(frame.getEflags());
            if (frame.isRingSwitch()) {
                process.getContext().setEsp(frame.getSavedEsp());
            }
        }
    }

    /**
     * Returns the process currently on the CPU.
     *
     * @return the process currently on the CPU, or {@code null}
     */
    public Process getRunning() {
        return table.getRunning();
    }

    /**
     * Returns the kernel's process registry.
     *
     * @return the process table
     */
    public ProcessTable getTable() {
        return table;
    }

    /**
     * Returns the view on the boot-info page.
     *
     * @return the boot-info page
     */
    public BootInfo getBootInfo() {
        return bootInfo;
    }

    /**
     * Returns the currently installed scheduling policy.
     *
     * @return the scheduling policy
     */
    public Scheduler getScheduler() {
        return scheduler;
    }

    /**
     * Returns the tracker of waiting, running and sojourn times.
     *
     * @return the per-process timing records in logical time
     */
    public ProcessTimingTracker getTimingTracker() {
        return timing;
    }

    // --- guest upcalls (AGENTS.md 3.3, task T6.6) -----------------------

    /**
     * Sets the Java page-fault strategy for vector 14: a page fault
     * from ring 3 goes to it before the kernel ends the process (see
     * {@link #createFaultHandler()}). {@code null} keeps the old behaviour,
     * where every ring-3 fault ends the process.
     *
     * @param pageFaultHandler the strategy, or {@code null}
     */
    public void setPageFaultHandler(PageFaultHandler pageFaultHandler) {
        this.pageFaultHandler = pageFaultHandler;
    }

    /**
     * Sets the run-protocol log the kernel reports its upcall fallbacks
     * to (AGENTS.md sections 3.3 and 6): every fallback to the Java
     * strategy joins the event record with the current logical time.
     * {@code null} keeps the decisions unreported.
     *
     * @param eventLog the log, or {@code null}
     */
    public void setEventLog(EventLog eventLog) {
        this.eventLog = eventLog;
    }

    /**
     * Replaces the scheduling policy (task T6.6: a {@link GuestScheduler}
     * takes over once the guest module is loaded). The loader calls
     * this before the first dispatch; a later switch takes effect with
     * the next decision.
     *
     * @param scheduler the new policy, not {@code null}
     * @throws IllegalArgumentException if the policy is {@code null}
     */
    public void setScheduler(Scheduler scheduler) {
        if (scheduler == null) {
            throw new IllegalArgumentException(
                    "scheduler must not be null");
        }
        this.scheduler = scheduler;
    }

    /**
     * Sets the scratch page the upcall runner lays the argument arrays
     * on (task T6.6). The arrays must not live on the kernel stack:
     * the guest function's own frame grows towards them. The page is
     * kernel-only (the direct map); the guest reads the arrays through
     * the pointers the runner passes as arguments. The loader allocates
     * the page when it builds the machine and calls this once per load.
     *
     * @param virtualAddress  the page's virtual address (direct map)
     * @param physicalAddress the page's physical address
     * @throws IllegalArgumentException if the addresses are not page
     *         aligned
     */
    public void setUpcallScratchPage(int virtualAddress,
            int physicalAddress) {
        if ((virtualAddress & 0xFFF) != 0 || (physicalAddress & 0xFFF) != 0) {
            throw new IllegalArgumentException(
                    "scratch page addresses must be page aligned");
        }
        this.upcallScratchVa = virtualAddress;
        this.upcallScratchPhys = physicalAddress;
    }

    /**
     * Runs the guest {@code sched_pick} function through the upcall
     * runner. The ready-PID array is copied to the scratch page and
     * passed by pointer.
     *
     * @param functionAddress the guest function's virtual address
     * @param currentPid      the PID holding the CPU, or {@code -1}
     * @param readyPids       the ready PIDs, ascending
     * @return the guest's {@code eax}
     * @throws UpcallFailedException when the upcall produced no result
     */
    @Override
    public int schedPick(int functionAddress, int currentPid,
            int[] readyPids) throws UpcallFailedException {
        int[] argValues = {currentPid, 0, readyPids.length};
        int[] argArrayRefs = {-1, 0, -1};
        int[][] arrays = {readyPids};
        return runUpcall(functionAddress, argValues, argArrayRefs, arrays,
                UPCALL_BUDGET);
    }

    /**
     * Runs the guest {@code page_victim} function through the upcall
     * runner. The four candidate arrays are copied to the scratch page
     * and passed by pointer.
     *
     * @param functionAddress the guest function's virtual address
     * @param page            the candidate virtual page numbers
     * @param loadedAt        when each candidate was loaded (logical time)
     * @param lastAccess      when each candidate was last observed accessed
     *                        (logical time)
     * @param accessed        the A bit of each candidate's leaf entry, 0 or 1
     * @return the guest's {@code eax}, a candidate index
     * @throws UpcallFailedException when the upcall produced no result
     */
    @Override
    public int pageVictim(int functionAddress, int[] page, int[] loadedAt,
            int[] lastAccess, int[] accessed) throws UpcallFailedException {
        int[] argValues = {page.length, 0, 0, 0, 0};
        int[] argArrayRefs = {-1, 0, 1, 2, 3};
        int[][] arrays = {page, loadedAt, lastAccess, accessed};
        return runUpcall(functionAddress, argValues, argArrayRefs, arrays,
                UPCALL_BUDGET);
    }

    /**
     * Reports a fallback to the Java strategy as a kernel event. The
     * kernel records the reason in the {@link EventLog} set through
     * {@link #setEventLog(EventLog)}; without a log the report is dropped.
     *
     * @param reason what happened, one line
     */
    @Override
    public void reportUpcallFallback(String reason) {
        if (eventLog != null) {
            eventLog.recordExternal("upcall fallback: " + reason);
        }
    }

    /**
     * Runs one guest kernel function (AGENTS.md section 3.3): in ring 0
     * with interrupts disabled, on the interrupted kernel stack — the
     * arguments and the sentinel return address are pushed below the
     * live {@code esp}, so the trap frame of the delivery stays intact
     * above it — with the exception vectors {0, 6, 13, 14} masked, so a
     * fault inside the guest can never reach a guest handler (that
     * would recurse) and always becomes a {@link UpcallFailedException}
     * instead. The interrupted register file is saved and restored on
     * every path; the function's result is its {@code eax} when it rets
     * to the sentinel within the budget.
     *
     * <p>The machine state stays consistent for the Java fallback: a
     * failed upcall leaves the register file, the stack and the IDT
     * exactly as the runner found them. Guest code that corrupts memory
     * beyond its frame is the documented protection scope of section
     * 3.3: the machine then behaves visibly wrong, the Java application
     * never crashes.</p>
     */
    private int runUpcall(int functionAddress, int[] argValues,
            int[] argArrayRefs, int[][] arrays, int budget)
            throws UpcallFailedException {
        // Re-entrancy guard (issue #162): a setup page fault during an
        // active upcall can trigger another upcall through the eviction
        // path (page_victim guest module). Fail cleanly instead of
        // recursing and corrupting the scratch page.
        if (upcallActive) {
            throw new UpcallFailedException(
                    UpcallFailedException.Reason.RE_ENTRANT);
        }
        upcallActive = true;
        if (upcallScratchPhys < 0) {
            upcallActive = false;
            throw new UpcallFailedException(
                    UpcallFailedException.Reason.NO_SCRATCH);
        }
        int arrayInts = 0;
        for (int[] array : arrays) {
            arrayInts += array.length;
        }
        if (4 * arrayInts > Mmu.PAGE_SIZE) {
            upcallActive = false;
            throw new UpcallFailedException(
                    UpcallFailedException.Reason.STACK_SPACE);
        }
        UpcallMask mask;
        try {
            mask = maskFaultVectors();
        } catch (UpcallFailedException e) {
            upcallActive = false;
            throw e;
        }
        int savedEax = registers.getEax();
        int savedEbx = registers.getEbx();
        int savedEcx = registers.getEcx();
        int savedEdx = registers.getEdx();
        int savedEbp = registers.getEbp();
        int savedEsp = registers.getEsp();
        int savedEip = registers.getEip();
        int savedEflags = registers.getEflags();
        int savedCr0 = registers.getCr0();
        int savedCr2 = registers.getCr2();
        int savedCr3 = registers.getCr3();
        int savedKsp = registers.getKsp();
        int savedIdtr = registers.getIdtr();
        int savedCpl = registers.getCpl();
        try {
            // The arrays live on the scratch page, one after another.
            int[] arrayOffsets = new int[arrays.length];
            int offset = 0;
            for (int k = 0; k < arrays.length; k++) {
                arrayOffsets[k] = offset;
                for (int i = 0; i < arrays[k].length; i++) {
                    memory.writeWord(
                            upcallScratchPhys + 4 * (offset + i),
                            arrays[k][i]);
                }
                offset += arrays[k].length;
            }
            // The arguments and the sentinel go on the kernel stack,
            // below the trap frame of the interrupted delivery. Preflight
            // the complete range before the first write: a stack may cross
            // a page boundary and its pages need not be physically
            // contiguous.
            int esp0 = registers.getEsp();
            int stackBytes = 4 * (argValues.length + 1);
            int sp = esp0 - stackBytes;
            TranslatedRange stack = translateKernelStack(sp, stackBytes);
            int writeAddress = esp0;
            for (int i = argValues.length - 1; i >= 0; i--) {
                int value = argValues[i];
                if (argArrayRefs[i] >= 0) {
                    // arrayOffsets counts array elements, not bytes;
                    // the pointer must land on the array's first word.
                    value = upcallScratchVa
                            + 4 * arrayOffsets[argArrayRefs[i]];
                }
                writeAddress -= 4;
                writeTranslatedWord(stack, writeAddress, value);
            }
            writeAddress -= 4;
            writeTranslatedWord(stack, writeAddress, UPCALL_SENTINEL);
            registers.setEsp(sp);
            registers.setEip(functionAddress);
            registers.setFlag(Registers.FLAG_IF, false);
            upcallFaultVector = -1;
            for (int steps = 0; steps < budget; steps++) {
                cpu.step();
                if (upcallFaultVector >= 0) {
                    throw new UpcallFailedException(
                            UpcallFailedException.Reason.GUEST_EXCEPTION,
                            upcallFaultVector);
                }
                if (registers.getEip() == UPCALL_SENTINEL) {
                    return registers.getEax();
                }
                CpuState state = cpu.getState();
                if (state == CpuState.CRASHED || state == CpuState.STOPPED) {
                    throw new UpcallFailedException(
                            UpcallFailedException.Reason.MACHINE_STOPPED);
                }
            }
            throw new UpcallFailedException(
                    UpcallFailedException.Reason.BUDGET_EXCEEDED);
        } finally {
            registers.setEax(savedEax);
            registers.setEbx(savedEbx);
            registers.setEcx(savedEcx);
            registers.setEdx(savedEdx);
            registers.setEbp(savedEbp);
            registers.setEsp(savedEsp);
            registers.setEip(savedEip);
            registers.setEflags(savedEflags);
            registers.setCr0(savedCr0);
            registers.setCr2(savedCr2);
            registers.setCr3(savedCr3);
            registers.setKsp(savedKsp);
            registers.setIdtr(savedIdtr);
            registers.setCpl(savedCpl);
            unmaskFaultVectors(mask);
            upcallActive = false;
        }
    }

    /**
     * Masks the exception vectors {0, 6, 13, 14} for the duration of an
     * upcall: the present bit of each IDT entry's flags word (the word
     * at entry+4, AGENTS.md section 4.3) is cleared and the Java
     * handlers become recorders, so an exception inside the guest is
     * observed by the runner instead of being delivered somewhere. Only
     * bit 0 of the flags word is cleared; the handler address at
     * entry+0 and the remaining flag bits (the DPL) stay untouched.
     *
     * @return what was masked, for {@link #unmaskFaultVectors(UpcallMask)}
     * @throws UpcallFailedException with {@code MASKING_FAILED} when an
     *         IDT entry cannot be read; the partial masking is undone
     */
    private UpcallMask maskFaultVectors() throws UpcallFailedException {
        UpcallMask mask = new UpcallMask();
        try {
            for (int i = 0; i < FAULT_VECTORS.length; i++) {
                int vector = FAULT_VECTORS[i];
                int flagsPhys = mmu.translateAddress(
                        registers.getIdtr() + vector * 8 + 4, 0,
                        registers.getCr3(), true);
                mask.savedFlagsWords[i] = memory.readWord(flagsPhys);
                if ((mask.savedFlagsWords[i] & IDT_PRESENT) != 0) {
                    mask.idtMasked[i] = true;
                    memory.writeWord(flagsPhys,
                            mask.savedFlagsWords[i] & ~IDT_PRESENT);
                }
                try {
                    cpu.unregisterInterruptHandler(vector);
                    mask.hadJavaHandler[i] = true;
                } catch (IllegalArgumentException notRegistered) {
                    mask.hadJavaHandler[i] = false;
                }
                cpu.registerInterruptHandler(vector, 0, upcallFaultRecorder);
            }
            return mask;
        } catch (PageFaultException | MemoryRangeException e) {
            unmaskFaultVectors(mask);
            throw new UpcallFailedException(
                    UpcallFailedException.Reason.MASKING_FAILED);
        }
    }

    /** Restores what {@link #maskFaultVectors()} masked, vector by vector. */
    private void unmaskFaultVectors(UpcallMask mask) {
        for (int i = 0; i < FAULT_VECTORS.length; i++) {
            int vector = FAULT_VECTORS[i];
            try {
                cpu.unregisterInterruptHandler(vector);
            } catch (IllegalArgumentException notRegistered) {
                // Expected: the upcall fault recorder was never registered
                // for this vector (masking stopped early). Nothing to undo.
            }
            if (mask.hadJavaHandler[i]) {
                cpu.registerInterruptHandler(vector, 0, faultHandler);
            }
            if (mask.idtMasked[i]) {
                try {
                    int flagsPhys = mmu.translateAddress(
                            registers.getIdtr() + vector * 8 + 4, 0,
                            registers.getCr3(), true);
                    // Write back the saved flags word: the present bit
                    // returns and the other flag bits keep the values
                    // they had when the vector was masked.
                    memory.writeWord(flagsPhys, mask.savedFlagsWords[i]);
                } catch (PageFaultException | MemoryRangeException e) {
                    // Expected during teardown: the IDT or its pages have
                    // become inaccessible (guest corruption or #DF cascade).
                    // The machine is already in a degraded state; there is
                    // no safe recovery, so we leave the vector masked.
                }
            }
        }
    }

    /** What an upcall masked, per exception vector. */
    private static final class UpcallMask {
        private final int[] savedFlagsWords = new int[FAULT_VECTORS.length];
        private final boolean[] idtMasked = new boolean[FAULT_VECTORS.length];
        private final boolean[] hadJavaHandler =
                new boolean[FAULT_VECTORS.length];
    }

    /**
     * Drops all processes and clears the per-process entries of the
     * boot-info page; the header stays. The loader calls this when the
     * machine is rebuilt.
     */
    public void reset() {
        table.reset();
        scheduler.reset();
        timing.reset();
        int max = bootInfo.getMaxProcesses();
        for (int pid = 1; pid <= max; pid++) {
            bootInfo.setCr3(pid, 0);
        }
    }
}