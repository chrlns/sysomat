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

import java.util.Map;
import java.util.WeakHashMap;

import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.VictimSelector;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.LoadedKernelModule;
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
 * restores Java FIFO and reclaims the module.</p>
 */
final class VictimModuleInstaller {

    /** The upcall function every page-replacement module must provide. */
    static final String VICTIM_FUNCTION = "page_victim";

    /** Current installation handles; weak keys do not retain replaced loaders. */
    private static final Map<Loader, LoadedKernelModule> INSTALLED =
            new WeakHashMap<>();
    private static final Map<Loader, Long> GENERATIONS = new WeakHashMap<>();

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
     * Loads an isolated module and lets a {@link GuestVictimSelector}
     * consult its relocated {@code page_victim}. The previous installation
     * is validated before loading and unloaded only after the new selector
     * is active. Activation failure restores the previous selector and
     * removes the new mapping. The call must run under the machine write lock.
     *
     * @param loader the running machine, not {@code null}
     * @param module the assembled module from {@link #buildModule},
     *        not {@code null}
     * @param messages the active interface texts, not {@code null}
     * @return the new installation handle
     * @throws IllegalArgumentException if an argument is {@code null}
     * @throws IllegalStateException if the machine was built without a
     *         frame pool (GUI-6a fix: the default machine of a fresh
     *         session has no page-fault handler; configure a frame pool
     *         in the memory lab before installing)
     */
    static LoadedKernelModule install(Loader loader, Program module,
            Messages messages) {
        if (loader == null || module == null || messages == null) {
            throw new IllegalArgumentException(
                    "loader, module and messages must not be null");
        }
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler == null) {
            throw new IllegalStateException(
                    messages.get("editor.module.validation.noFramePool"));
        }
        LoadedKernelModule previous = installedModule(loader);
        if (previous != null) {
            loader.validateKernelModuleUnload(previous);
        }
        VictimSelector current = handler.getVictimSelector();
        int previousAddress = current instanceof GuestVictimSelector guest
                ? guest.getFunctionAddress() : -1;
        LoadedKernelModule installed = loader.loadKernelModuleForActivation(module);
        try {
            int address = installed.getSymbolAddress(VICTIM_FUNCTION);
            GuestVictimSelector selector;
            if (current instanceof GuestVictimSelector existing) {
                selector = existing;
            } else {
                selector = new GuestVictimSelector(loader.getKernel(), -1);
                handler.setVictimSelector(selector);
            }
            selector.setFunctionAddress(address);
            loader.commitKernelModuleInstallation(installed);
        } catch (RuntimeException e) {
            if (current instanceof GuestVictimSelector guest) {
                guest.setFunctionAddress(previousAddress);
            }
            handler.setVictimSelector(current);
            loader.abortKernelModuleInstallation(installed);
            throw e;
        }
        rememberModule(loader, installed);
        if (previous != null) {
            loader.unloadKernelModule(previous);
        }
        return installed;
    }

    /**
     * Reattaches a session entry by its saved function address.
     *
     * @param loader the restored machine, not {@code null}
     * @param functionAddress the saved {@code page_victim} address
     */
    static void restore(Loader loader, int functionAddress) {
        restore(loader, -1, functionAddress);
    }

    /**
     * Reattaches an already mapped guest victim selector after a snapshot
     * restore. The frame pool and module mappings come from the snapshot.
     * Entries with an installation ID verify the relocated entry point;
     * entries without an ID use the address fallback.
     *
     * @param loader the restored machine, not {@code null}
     * @param moduleId the saved installation ID, or -1 for the address fallback
     * @param functionAddress the saved {@code page_victim} address
     */
    static void restore(Loader loader, long moduleId, int functionAddress) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        if (moduleId == 0 || moduleId < -1) {
            throw new IllegalArgumentException("invalid module ID");
        }
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler == null) {
            throw new IllegalStateException(
                    "the restored machine has no frame pool");
        }
        LoadedKernelModule installed;
        if (moduleId > 0) {
            installed = loader.getKernelModule(moduleId);
            if (installed == null || installed.getSymbolAddress(VICTIM_FUNCTION)
                    != functionAddress) {
                throw new IllegalArgumentException(
                        "saved victim module does not match its installation");
            }
        } else {
            installed = loader.findKernelModule(functionAddress);
            if (installed != null && installed.getSymbolAddress(VICTIM_FUNCTION)
                    != functionAddress) {
                throw new IllegalArgumentException(
                        "saved victim address is not its entry point");
            }
        }
        if (installed != null) {
            rememberModule(loader, installed);
        } else {
            forgetModule(loader);
        }
        if (handler.getVictimSelector() instanceof GuestVictimSelector existing) {
            existing.setFunctionAddress(functionAddress);
            return;
        }
        handler.setVictimSelector(new GuestVictimSelector(loader.getKernel(),
                functionAddress));
    }

    /**
     * Returns the page-fault handler to Java FIFO and unloads the installed
     * module, reclaiming its frames. Unload preconditions are checked before
     * the active selector changes. The call must run under the machine write lock.
     *
     * @param loader the running machine, not {@code null}
     * @throws IllegalArgumentException if the loader is {@code null}
     */
    static void reset(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        LoadedKernelModule installed = installedModule(loader);
        if (installed != null) {
            loader.validateKernelModuleUnload(installed);
        }
        PageFaultHandler handler = loader.getPageFaultHandler();
        if (handler != null && handler.getVictimSelector() != null) {
            handler.setVictimSelector(null);
        }
        if (installed != null) {
            loader.unloadKernelModule(installed);
        }
        forgetModule(loader);
    }

    /** Returns bookkeeping only while it belongs to the current machine image. */
    private static synchronized LoadedKernelModule installedModule(Loader loader) {
        LoadedKernelModule installed = INSTALLED.get(loader);
        Long generation = GENERATIONS.get(loader);
        if (installed == null || generation == null
                || generation.longValue() != loader.getMachineGeneration()
                || loader.getKernelModule(installed.getId()) != installed) {
            forgetModule(loader);
            return null;
        }
        return installed;
    }

    /** Records a handle together with its machine generation. */
    private static synchronized void rememberModule(Loader loader, LoadedKernelModule module) {
        INSTALLED.put(loader, module);
        GENERATIONS.put(loader, loader.getMachineGeneration());
    }

    /** Drops all bookkeeping for one loader. */
    private static synchronized void forgetModule(Loader loader) {
        INSTALLED.remove(loader);
        GENERATIONS.remove(loader);
    }
}