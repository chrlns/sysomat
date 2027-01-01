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
package pub.source.sysomat.web;

import org.teavm.jso.JSExport;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.BinaryFormat;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.MachineSnapshot;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscException;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.T386SxCpu;

/**
 * JavaScript-facing adapter for the staged {@code sysomat-web} slices.
 *
 * <p>The adapter owns the machine lifecycle but contains no DOM or Swing
 * code. It exposes only primitives, strings, and byte arrays so the same
 * class can be translated by TeaVM. Errors are returned through
 * {@link #getLastError()} instead of being thrown across the JavaScript
 * boundary. A program load uses a fresh {@link Loader} and publishes it
 * only after a successful load, matching the Swing editor's atomic
 * build-and-replace behavior.</p>
 */
public final class WebFacade {

    /** Register index for {@link #getRegister(int)}: accumulator. */
    public static final int REG_EAX = 0;
    /** Register index for {@link #getRegister(int)}: base register. */
    public static final int REG_EBX = 1;
    /** Register index for {@link #getRegister(int)}: counter register. */
    public static final int REG_ECX = 2;
    /** Register index for {@link #getRegister(int)}: data register. */
    public static final int REG_EDX = 3;
    /** Register index for {@link #getRegister(int)}: frame pointer. */
    public static final int REG_EBP = 4;
    /** Register index for {@link #getRegister(int)}: stack pointer. */
    public static final int REG_ESP = 5;
    /** Register index for {@link #getRegister(int)}: instruction pointer. */
    public static final int REG_EIP = 6;
    /** Register index for {@link #getRegister(int)}: flags register. */
    public static final int REG_EFLAGS = 7;
    /** Register index for {@link #getRegister(int)}: control register 0. */
    public static final int REG_CR0 = 8;
    /** Register index for {@link #getRegister(int)}: control register 2. */
    public static final int REG_CR2 = 9;
    /** Register index for {@link #getRegister(int)}: control register 3. */
    public static final int REG_CR3 = 10;
    /** Register index for {@link #getRegister(int)}: IDT register. */
    public static final int REG_IDTR = 11;
    /** Register index for {@link #getRegister(int)}: kernel stack pointer. */
    public static final int REG_KSP = 12;
    /** Register index for {@link #getRegister(int)}: current privilege level. */
    public static final int REG_CPL = 13;
    /** Number of registers exposed by {@link #getMachineView()}. */
    public static final int REG_COUNT = 14;
    /** Address-space selector for virtual memory observations. */
    public static final int ADDRESS_SPACE_VIRTUAL = WebMemory.VIRTUAL;
    /** Address-space selector for physical memory observations. */
    public static final int ADDRESS_SPACE_PHYSICAL = WebMemory.PHYSICAL;

    /**
     * Maximum instructions per {@link #run(int)} call. TeaVM JavaScript is
     * single-threaded; an unbounded loop would block the browser main thread.
     * The Swing controller pacing uses bounded batches of similar magnitude.
     */
    private static final int MAX_RUN_INSTRUCTIONS = 100_000;

    private static Loader loader;
    private static String lastError = "";

    private WebFacade() {
    }

    /**
     * TeaVM entry point; initializes an empty machine.
     *
     * @param args ignored command-line arguments
     */
    public static void main(String[] args) {
        init();
    }

    /** Creates a fresh machine and clears the last error. */
    @JSExport
    public static void init() {
        loader = new Loader();
        lastError = "";
    }

    /**
     * Assembles assembler source into a binary program image.
     *
     * @param source assembler source text
     * @return the binary image, or an empty array on error
     */
    @JSExport
    public static byte[] assemble(String source) {
        try {
            Program program = new Assembler().assemble(source);
            lastError = "";
            return BinaryFormat.write(program);
        } catch (AssemblerException | RuntimeException e) {
            return fail(e, new byte[0]);
        }
    }

    /**
     * Compiles a SysC compilation unit to assembler source.
     *
     * @param source SysC source text
     * @return generated assembler source, or an empty string on error
     */
    @JSExport
    public static String compileSysc(String source) {
        try {
            SyscUnit unit = new SyscParser(source).parseUnit();
            SyscAnalyzer.analyze(unit);
            lastError = "";
            return SyscCodeGenerator.generate(unit);
        } catch (SyscException | RuntimeException e) {
            return fail(e, "");
        }
    }

    /**
     * Loads a binary image into a fresh machine and atomically replaces
     * the current machine only after success.
     *
     * @param image binary image produced by {@link #assemble(String)}
     * @return whether loading succeeded
     */
    @JSExport
    public static boolean loadProgram(byte[] image) {
        try {
            Loader candidate = new Loader();
            candidate.loadBinary(image);
            loader = candidate;
            lastError = "";
            return true;
        } catch (RuntimeException e) {
            fail(e, null);
            return false;
        }
    }

    /**
     * Executes one instruction, or one idle cycle while waiting without
     * pending interrupts. Breakpoints do not suppress a manual step.
     *
     * @return the CPU state ordinal after the step
     */
    @JSExport
    public static int step() {
        try {
            T386SxCpu cpu = requireCpu();
            CpuState state = cpu.getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                lastError = "";
                return getCpuState();
            }
            if (state == CpuState.WAITING
                    && cpu.getPendingInterrupts().length == 0) {
                cpu.idle();
            } else {
                cpu.step();
            }
            lastError = "";
        } catch (RuntimeException e) {
            fail(e, null);
        }
        return getCpuState();
    }

    /**
     * Executes up to {@code maxInstructions} instructions or idle cycles.
     * Stopped, crashed, and breakpoint states stop the batch early.
     * The value is clamped to {@link #MAX_RUN_INSTRUCTIONS} to keep the
     * single-threaded TeaVM JavaScript main thread responsive.
     *
     * @param maxInstructions maximum number of machine steps
     * @return the number of steps or idle cycles executed
     */
    @JSExport
    public static int run(int maxInstructions) {
        int executed = 0;
        try {
            if (maxInstructions < 0) {
                throw new IllegalArgumentException(
                        "maxInstructions must not be negative");
            }
            int bounded = Math.min(maxInstructions, MAX_RUN_INSTRUCTIONS);
            T386SxCpu cpu = requireCpu();
            while (executed < bounded) {
                CpuState state = cpu.getState();
                if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                    break;
                }
                if (cpu.getBreakpoints().contains(cpu.getRegisters().getEip())) {
                    break;
                }
                if (state == CpuState.WAITING
                        && cpu.getPendingInterrupts().length == 0) {
                    cpu.idle();
                } else {
                    cpu.step();
                }
                executed++;
            }
            lastError = "";
        } catch (RuntimeException e) {
            fail(e, null);
        }
        return executed;
    }

    /**
     * Returns the current CPU state ordinal: 0 = RUNNING, 1 = WAITING,
     * 2 = STOPPED, 3 = CRASHED, or -1 without a machine.
     *
     * @return the CPU state ordinal
     */
    @JSExport
    public static int getCpuState() {
        if (loader == null) {
            return -1;
        }
        CpuState state = loader.getCpu().getState();
        return state == null ? -1 : state.ordinal();
    }

    /**
     * Reads one register by its exported index.
     *
     * @param index one of {@link #REG_EAX} through {@link #REG_CPL}
     * @return the unsigned 32-bit pattern in a Java int, or 0 for an
     *         invalid index or missing machine
     */
    @JSExport
    public static int getRegister(int index) {
        if (loader == null) {
            return 0;
        }
        Registers registers = loader.getRegisters();
        switch (index) {
            case REG_EAX: return registers.getEax();
            case REG_EBX: return registers.getEbx();
            case REG_ECX: return registers.getEcx();
            case REG_EDX: return registers.getEdx();
            case REG_EBP: return registers.getEbp();
            case REG_ESP: return registers.getEsp();
            case REG_EIP: return registers.getEip();
            case REG_EFLAGS: return registers.getEflags();
            case REG_CR0: return registers.getCr0();
            case REG_CR2: return registers.getCr2();
            case REG_CR3: return registers.getCr3();
            case REG_IDTR: return registers.getIdtr();
            case REG_KSP: return registers.getKsp();
            case REG_CPL: return registers.getCpl();
            default: return 0;
        }
    }

    /**
     * Returns a coarse-grained machine snapshot as a comma-separated
     * string: 14 register values in hexadecimal, the CPU state ordinal,
     * and the logical time. This avoids multiple JS boundary calls while
     * rendering the register view.
     *
     * @return the machine view, or an empty string without a machine
     */
    @JSExport
    public static String getMachineView() {
        if (loader == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(192);
        for (int i = 0; i < REG_COUNT; i++) {
            if (i > 0) {
                result.append(',');
            }
            result.append(Integer.toHexString(getRegister(i)));
        }
        result.append(',').append(getCpuState());
        result.append(',').append(loader.getCpu().getLogicalTime());
        return result.toString();
    }

    /**
     * Returns the simulated console output decoded by the console device.
     *
     * @return console text, or an empty string without a machine
     */
    @JSExport
    public static String getConsoleText() {
        return loader == null ? "" : loader.getConsole().getOutputText();
    }

    /**
     * Returns a read-only hexdump for the selected address space.
     *
     * <p>Each row contains the selected address, translated physical
     * address, sixteen bytes and their ASCII rendering, separated by
     * newlines. Unmapped bytes and invalid MMIO accesses are shown as
     * dashes. Observation does not perform a guest memory access or update
     * paging A/D bits.</p>
     *
     * @param baseAddress first address as a 32-bit pattern
     * @param rowCount number of rows, from zero through 4096
     * @param addressSpace {@link #ADDRESS_SPACE_VIRTUAL} or
     *        {@link #ADDRESS_SPACE_PHYSICAL}
     * @return formatted rows, or an empty string without a machine or on error
     */
    @JSExport
    public static String getMemoryRows(int baseAddress, int rowCount,
            int addressSpace) {
        try {
            if (loader == null) {
                return "";
            }
            lastError = "";
            return WebMemory.rows(loader, baseAddress, rowCount, addressSpace);
        } catch (RuntimeException e) {
            return fail(e, "");
        }
    }

    /**
     * Saves the complete machine state for a later browser session.
     *
     * @return snapshot bytes, or an empty array on error
     */
    @JSExport
    public static byte[] saveSnapshot() {
        try {
            if (loader == null) {
                throw new IllegalStateException("machine not initialized");
            }
            lastError = "";
            return MachineSnapshot.save(loader);
        } catch (RuntimeException e) {
            return fail(e, new byte[0]);
        }
    }

    /**
     * Restores a snapshot and atomically replaces the current machine.
     *
     * @param data snapshot bytes
     * @return whether restoration succeeded
     */
    @JSExport
    public static boolean restoreSnapshot(byte[] data) {
        try {
            loader = MachineSnapshot.restore(data);
            lastError = "";
            return true;
        } catch (RuntimeException e) {
            fail(e, null);
            return false;
        }
    }

    /**
     * Returns the most recent adapter error, or an empty string after a
     * successful operation.
     *
     * @return the last error message
     */
    @JSExport
    public static String getLastError() {
        return lastError;
    }

    private static T386SxCpu requireCpu() {
        if (loader == null) {
            throw new IllegalStateException("machine not initialized; call init() first");
        }
        return loader.getCpu();
    }

    private static <T> T fail(Exception error, T fallback) {
        String message = error.getMessage();
        lastError = message == null ? error.toString() : message;
        return fallback;
    }
}
