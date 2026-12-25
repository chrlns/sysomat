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

import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.scheduler.Scheduler;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscException;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;

/**
 * Headless installer of a SysC scheduler kernel module into a running
 * machine (GUI-5). Building never touches the machine; only
 * {@link #install(Loader, Program)} and {@link #reset(Loader)} mutate
 * it, and callers run those under the machine write lock.
 *
 * <p>The module must define the upcall function {@code sched_pick}
 * (AGENTS.md section 3.3). Installing maps the module into the running
 * machine and lets a {@link GuestScheduler} consult it; every invalid
 * guest decision falls back to the Java scheduler and joins the run
 * protocol through the kernel's event log. Reset restores the plain
 * Java strategy.</p>
 */
final class SchedulerModuleInstaller {

    /** The upcall function every scheduler module must provide. */
    static final String PICK_FUNCTION = "sched_pick";

    private SchedulerModuleInstaller() {
    }

    /**
     * Compiles and assembles a SysC scheduler kernel module without
     * touching any machine. The module is generated with
     * {@code emitStart = false} so it maps as kernel code above
     * {@code 0x80000000}.
     *
     * @param source the SysC source text, not {@code null}
     * @param messages the active interface texts, not {@code null}
     * @return the assembled module program
     * @throws IllegalArgumentException if the source language is not
     *         SysC (GUI-5 installs SysC modules only)
     * @throws ProgramBuildException if compilation, assembly fails or
     *         the module defines no {@code sched_pick} function
     */
    static Program buildModule(ProgramEditorModel.Language language,
            String source, Messages messages) throws ProgramBuildException {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        if (language != ProgramEditorModel.Language.SYSC) {
            throw new IllegalArgumentException(
                    "GUI-5 installs SysC scheduler modules only");
        }
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        Program program;
        try {
            SyscUnit unit = new SyscParser(source).parseUnit();
            SyscAnalyzer.analyze(unit);
            String assembly = SyscCodeGenerator.generate(unit, false);
            try {
                program = new Assembler().assemble(assembly);
            } catch (AssemblerException e) {
                throw new ProgramBuildException(ProgramBuilder
                        .sourceLine(assembly, e.getLine()), 1,
                        e.getMessage(), e);
            }
        } catch (SyscException e) {
            throw new ProgramBuildException(e.getLine(), e.getColumn(),
                    e.getMessage(), e);
        }
        if (!program.getSymbols().containsKey(PICK_FUNCTION)) {
            throw new ProgramBuildException(1, 1,
                    messages.get("editor.module.validation.missingFunction",
                            PICK_FUNCTION),
                    null);
        }
        return program;
    }

    /**
     * Maps the module into the running machine and lets a
     * {@link GuestScheduler} consult its {@code sched_pick}. The call
     * must run under the machine write lock. A failure before the
     * scheduler swap (for example a segment colliding with the direct
     * map) leaves the current scheduling policy untouched.
     *
     * @param loader the running machine, not {@code null}
     * @param module the assembled module from {@link #buildModule},
     *        not {@code null}
     * @throws IllegalArgumentException if an argument is {@code null}
     */
    static void install(Loader loader, Program module) {
        if (loader == null || module == null) {
            throw new IllegalArgumentException("loader and module must not be null");
        }
        int address = module.getSymbols().get(PICK_FUNCTION);
        loader.loadKernelModule(module);
        Kernel kernel = loader.getKernel();
        Scheduler current = kernel.getScheduler();
        GuestScheduler guest;
        if (current instanceof GuestScheduler existing) {
            guest = existing;
        } else {
            guest = new GuestScheduler(kernel, current, -1);
            kernel.setScheduler(guest);
        }
        guest.setFunctionAddress(address);
    }

    /**
     * Reattaches an already mapped guest scheduler after a snapshot restore.
     * The module code and its mappings are already present in RAM; only the
     * Java-side guest object has to be reconstructed.
     *
     * @param loader the restored machine, not {@code null}
     * @param functionAddress the saved {@code sched_pick} address
     */
    static void restore(Loader loader, int functionAddress) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        Kernel kernel = loader.getKernel();
        Scheduler current = kernel.getScheduler();
        if (current instanceof GuestScheduler guest) {
            guest.setFunctionAddress(functionAddress);
            return;
        }
        kernel.setScheduler(new GuestScheduler(kernel, current,
                functionAddress));
    }

    /**
     * Removes the installed guest scheduler: the kernel returns to the
     * Java strategy that wrapped the guest scheduler (usually the
     * round-robin default). The mapped module pages stay in memory but
     * nothing references them any more. The call must run under the
     * machine write lock.
     *
     * @param loader the running machine, not {@code null}
     * @throws IllegalArgumentException if the loader is {@code null}
     */
    static void reset(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        Kernel kernel = loader.getKernel();
        if (kernel.getScheduler() instanceof GuestScheduler guest) {
            kernel.setScheduler(guest.getFallback());
        }
    }
}