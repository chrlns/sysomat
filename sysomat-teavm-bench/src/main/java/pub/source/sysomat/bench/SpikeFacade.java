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
package pub.source.sysomat.bench;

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

/**
 * Coarse-grained facade around {@code sysomat-core} and
 * {@code sysomat-lang} for the TeaVM WasmGC spike (issue #115).
 *
 * <p>The facade deliberately exposes only primitives, {@link String}, and
 * {@code byte[]} across the JS/Wasm boundary, because these are the types
 * both TeaVM backends (JAVASCRIPT and WEBASSEMBLY_GC) can convert. All
 * methods are static and exported with {@link JSExport} so the same Java
 * code compiles to both targets without modification. Errors are reported
 * through {@link #getLastError()} instead of thrown exceptions, because
 * exception transport across the interop boundary differs between the
 * backends and is itself part of what this spike evaluates.</p>
 *
 * <p>This class is spike prototype code (issue #115). It is not part of
 * the production reactor and must not be merged into a production UI
 * without a separate implementation decision.</p>
 */
public final class SpikeFacade {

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
    /** Number of valid register indices for {@link #getRegister(int)}. */
    public static final int REG_COUNT = 13;

    private static Loader loader;
    private static String lastError = "";

    private SpikeFacade() {
    }

    /**
     * TeaVM entry point. Initializes the machine so the module is usable
     * immediately after loading; JavaScript code may call {@link #init()}
     * again to reset.
     *
     * @param args ignored
     */
    public static void main(String[] args) {
        init();
    }

    /**
     * Creates a fresh machine (default RAM size) and clears the error state.
     */
    @JSExport
    public static void init() {
        loader = new Loader();
        lastError = "";
    }

    /**
     * Assembles Sys-O-Mat assembler source into a binary program image.
     *
     * @param source the assembler source text
     * @return the binary image, or an empty array on error (see
     *         {@link #getLastError()})
     */
    @JSExport
    public static byte[] assemble(String source) {
        try {
            Assembler assembler = new Assembler();
            Program program = assembler.assemble(source);
            lastError = "";
            return BinaryFormat.write(program);
        } catch (AssemblerException | RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return new byte[0];
        }
    }

    /**
     * Compiles a SysC compilation unit to assembler source text. This
     * exercises the SysC parser, analyzer, and code generator across the
     * JS/Wasm boundary.
     *
     * @param source the SysC source text
     * @return the generated assembler, or an empty string on error (see
     *         {@link #getLastError()})
     */
    @JSExport
    public static String compileSysc(String source) {
        try {
            SyscParser parser = new SyscParser(source);
            SyscUnit unit = parser.parseUnit();
            SyscAnalyzer.analyze(unit);
            lastError = "";
            return SyscCodeGenerator.generate(unit);
        } catch (SyscException | RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return "";
        }
    }

    /**
     * Loads a binary program image into the current machine, replacing any
     * previously loaded program.
     *
     * @param image the binary image produced by {@link #assemble(String)}
     * @return {@code true} on success, {@code false} on error (see
     *         {@link #getLastError()})
     */
    @JSExport
    public static boolean loadProgram(byte[] image) {
        try {
            requireLoader();
            loader.loadBinary(image);
            lastError = "";
            return true;
        } catch (RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return false;
        }
    }

    /**
     * Executes a single machine step (one instruction or interrupt
     * delivery).
     *
     * @return the CPU state ordinal after the step (see
     *         {@link #getCpuState()})
     */
    @JSExport
    public static int step() {
        try {
            requireLoader();
            loader.getCpu().step();
            lastError = "";
        } catch (RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
        }
        return getCpuState();
    }

    /**
     * Executes up to {@code maxInstructions} machine steps.
     *
     * @param maxInstructions the maximum number of steps, not negative
     * @return the number of steps actually executed
     */
    @JSExport
    public static int run(int maxInstructions) {
        try {
            requireLoader();
            int executed = loader.getCpu().run(maxInstructions);
            lastError = "";
            return executed;
        } catch (RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return 0;
        }
    }

    /**
     * Returns the current CPU state as an ordinal: 0 = RUNNING,
     * 1 = WAITING, 2 = STOPPED, 3 = CRASHED.
     *
     * @return the CPU state ordinal, or -1 if no machine exists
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
     * Reads one register by index ({@link #REG_EAX} .. {@link #REG_KSP}).
     * This is the finest-grained call used for the call-latency benchmark.
     *
     * @param index the register index
     * @return the 32-bit register value, or 0 for an invalid index
     */
    @JSExport
    public static int getRegister(int index) {
        if (loader == null) {
            return 0;
        }
        Registers r = loader.getRegisters();
        switch (index) {
            case REG_EAX: return r.getEax();
            case REG_EBX: return r.getEbx();
            case REG_ECX: return r.getEcx();
            case REG_EDX: return r.getEdx();
            case REG_EBP: return r.getEbp();
            case REG_ESP: return r.getEsp();
            case REG_EIP: return r.getEip();
            case REG_EFLAGS: return r.getEflags();
            case REG_CR0: return r.getCr0();
            case REG_CR2: return r.getCr2();
            case REG_CR3: return r.getCr3();
            case REG_IDTR: return r.getIdtr();
            case REG_KSP: return r.getKsp();
            default: return 0;
        }
    }

    /**
     * Returns a snapshot of the machine state as a single
     * comma-separated line of hex values in register-index order
     * (eax, ebx, ecx, edx, ebp, esp, eip, eflags, cr0, cr2, cr3, idtr,
     * ksp), followed by the CPU state ordinal and the logical time.
     * This is the coarse-grained state request used for the UI-latency
     * benchmark.
     *
     * @return the machine view line, or an empty string if no machine exists
     */
    @JSExport
    public static String getMachineView() {
        if (loader == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(160);
        for (int i = 0; i < REG_COUNT; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(Integer.toHexString(getRegister(i)));
        }
        sb.append(',').append(getCpuState());
        sb.append(',').append(loader.getCpu().getLogicalTime());
        return sb.toString();
    }

    /**
     * Returns the text the simulated console has produced so far.
     *
     * @return the console output text, or an empty string if no machine exists
     */
    @JSExport
    public static String getConsoleText() {
        if (loader == null) {
            return "";
        }
        return loader.getConsole().getOutputText();
    }

    /**
     * Saves the complete machine state as a snapshot.
     *
     * @return the snapshot bytes, or an empty array on error (see
     *         {@link #getLastError()})
     */
    @JSExport
    public static byte[] saveSnapshot() {
        try {
            requireLoader();
            lastError = "";
            return MachineSnapshot.save(loader);
        } catch (RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return new byte[0];
        }
    }

    /**
     * Restores a machine state previously written by
     * {@link #saveSnapshot()}, replacing the current machine.
     *
     * @param data the snapshot bytes
     * @return {@code true} on success, {@code false} on error (see
     *         {@link #getLastError()})
     */
    @JSExport
    public static boolean restoreSnapshot(byte[] data) {
        try {
            loader = MachineSnapshot.restore(data);
            lastError = "";
            return true;
        } catch (RuntimeException e) {
            lastError = String.valueOf(e.getMessage());
            return false;
        }
    }

    /**
     * Returns the message of the most recent facade error, or an empty
     * string if the last call succeeded.
     *
     * @return the last error message
     */
    @JSExport
    public static String getLastError() {
        return lastError;
    }

    private static void requireLoader() {
        if (loader == null) {
            throw new IllegalStateException("machine not initialized; call init() first");
        }
    }
}
