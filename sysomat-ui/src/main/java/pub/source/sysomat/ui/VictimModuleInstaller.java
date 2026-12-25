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

import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscException;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;

/**
 * Headless installer of a SysC page-replacement kernel module into a
 * running machine (GUI-6a). Building never touches the machine; only
 * {@link #install(Loader, Program)} and {@link #reset(Loader)} mutate
 * it, and callers run those under the machine write lock.
 *
 * <p>The module must define the upcall function {@code page_victim}
 * (AGENTS.md section 3.3). Installing maps the module into the running
 * machine and lets a {@link GuestVictimSelector} consult it for the
 * eviction victim; every invalid guest decision falls back to Java FIFO
 * and joins the run protocol through the kernel's event log. Reset
 * restores the plain Java FIFO handler.</p>
 */
final class VictimModuleInstaller {

    /** The upcall function every page-replacement module must provide. */
    static final String VICTIM_FUNCTION = "page_victim";

    private VictimModuleInstaller() {
    }

    /**
     * Compiles and assembles a SysC page-replacement kernel module
     * without touching any machine. The module is generated with
     * {@code emitStart = false} so it maps as kernel code above
     * {@code 0x80000000}.
     *
     * @param source the SysC source text, not {@code null}
     * @param messages the active interface texts, not {@code null}
     * @return the assembled module program
     * @throws IllegalArgumentException if the source language is not
     *         SysC (GUI-6a installs SysC modules only)
     * @throws ProgramBuildException if compilation, assembly fails or
     *         the module defines no {@code page_victim} function
     */
    static Program buildModule(ProgramEditorModel.Language language,
            String source, Messages messages) throws ProgramBuildException {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        if (language != ProgramEditorModel.Language.SYSC) {
            throw new IllegalArgumentException(
                    "GUI-6a installs SysC page-replacement modules only");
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
        if (!program.getSymbols().containsKey(VICTIM_FUNCTION)) {
            throw new ProgramBuildException(1, 1,
                    messages.get("editor.module.validation.missingFunction",
                            VICTIM_FUNCTION),
                    null);
        }
        return program;
    }

    /**
     * Maps the module into the running machine and lets a
     * {@link GuestVictimSelector} consult its {@code page_victim}. The
     * call must run under the machine write lock. A failure before the
     * selector swap (for example a segment colliding with the direct
     * map) leaves the current page-replacement policy untouched.
     *
     * @param loader the running machine, not {@code null}
     * @param module the assembled module from {@link #buildModule},
     *        not {@code null}
     * @param messages the active interface texts, not {@code null}
     * @throws IllegalArgumentException if an argument is {@code null}
     * @throws IllegalStateException if the machine was built without a
     *         frame pool (GUI-6a fix: the default machine of a fresh
     *         session has no page-fault handler; configure a frame pool
     *         in the memory lab before installing)
     */
    static void install(Loader loader, Program module, Messages messages) {
        if (loader == null || module == null || messages == null) {
            throw new IllegalArgumentException(
                    "loader, module and messages must not be null");
        }
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler == null) {
            throw new IllegalStateException(
                    messages.get("editor.module.validation.noFramePool"));
        }
        int address = module.getSymbols().get(VICTIM_FUNCTION);
        loader.loadKernelModule(module);
        GuestVictimSelector selector;
        if (handler.getVictimSelector() instanceof GuestVictimSelector existing) {
            selector = existing;
        } else {
            selector = new GuestVictimSelector(loader.getKernel(), -1);
            handler.setVictimSelector(selector);
        }
        selector.setFunctionAddress(address);
    }

    /**
     * Reattaches an already mapped guest victim selector after a snapshot
     * restore. The frame pool and module mappings come from the snapshot.
     *
     * @param loader the restored machine, not {@code null}
     * @param functionAddress the saved {@code page_victim} address
     */
    static void restore(Loader loader, int functionAddress) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler == null) {
            throw new IllegalStateException("the restored machine has no frame pool");
        }
        if (handler.getVictimSelector() instanceof GuestVictimSelector existing) {
            existing.setFunctionAddress(functionAddress);
            return;
        }
        handler.setVictimSelector(new GuestVictimSelector(loader.getKernel(),
                functionAddress));
    }

    /**
     * Removes the installed guest victim selector: the page-fault
     * handler returns to Java FIFO. The mapped module pages stay in
     * memory but nothing references them any more. The call must run
     * under the machine write lock.
     *
     * @param loader the running machine, not {@code null}
     * @throws IllegalArgumentException if the loader is {@code null}
     */
    static void reset(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler != null && handler.getVictimSelector() != null) {
            handler.setVictimSelector(null);
        }
    }
}