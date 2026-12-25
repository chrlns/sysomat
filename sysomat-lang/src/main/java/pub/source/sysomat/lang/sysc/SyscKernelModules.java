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
package pub.source.sysomat.lang.sysc;

import java.util.Map;
import java.util.TreeMap;

import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;

/**
 * Installs the interrupt handlers of a SysC kernel module (task T6.5).
 *
 * <p>A kernel module is generated with
 * {@link SyscCodeGenerator#generate(SyscUnit, boolean)} and
 * {@code emitStart = false}, assembled, and mapped with
 * {@link Loader#loadKernelModule(Program)}. This class then marks the
 * vector of every {@code __interrupt(n)} function present in the IDT,
 * so the machine delivers the vector to the guest handler ahead of any
 * Java handler (AGENTS.md section 3.3). The installation handle resolves
 * each function label to its relocated address. Activation is atomic: all
 * labels are resolved and previous gates captured before the first write.</p>
 */
public final class SyscKernelModules {

    private SyscKernelModules() {
    }

    /**
     * Marks the IDT entry of every {@code __interrupt(n)} function of
     * the unit present, using addresses resolved through the installation
     * handle. Previous gates are restored if activation fails.
     * Vector {@code 0x80} uses DPL 3 so ring-3 {@code int 0x80} can
     * reach it; all other vectors use DPL 0.
     *
     * @param loader  the loaded machine, not {@code null}
     * @param unit    the analyzed kernel module unit, not {@code null}
     * @param module the isolated installation, not {@code null}
     * @throws SyscException if a handler function has no label in the
     *         original program
     */
    public static void installInterruptHandlers(Loader loader,
            SyscUnit unit, LoadedKernelModule module) throws SyscException {
        if (loader == null || unit == null || module == null
                || loader.findKernelModule(module.getBaseAddress()) != module) {
            throw new IllegalArgumentException(
                    "loader, unit and an installation owned by the loader are required");
        }
        Map<Integer, Integer> handlers = new TreeMap<>();
        // Resolve every handler before changing the first gate.
        for (SyscFunction function : unit.getFunctions()) {
            int vector = function.getInterruptVector();
            if (vector < 0) {
                continue;
            }
            if (!module.getImage().getSymbols().containsKey(function.getName())) {
                throw new SyscException("handler label is missing from the"
                        + " program", function.getLine(), function.getColumn());
            }
            handlers.put(vector, module.getSymbolAddress(function.getName()));
        }
        Map<Integer, int[]> previousGates = new TreeMap<>();
        for (int vector : handlers.keySet()) {
            int entry = loader.getIdtFrame() + vector * 8;
            previousGates.put(vector, new int[] {
                    loader.getMemory().readWord(entry),
                    loader.getMemory().readWord(entry + 4)});
        }
        try {
            for (Map.Entry<Integer, Integer> handler : handlers.entrySet()) {
                int vector = handler.getKey();
                loader.setIdtHandler(vector, handler.getValue(),
                        vector == 0x80 ? 3 : 0);
            }
        } catch (RuntimeException e) {
            for (Map.Entry<Integer, int[]> gate : previousGates.entrySet()) {
                int vector = gate.getKey();
                int[] value = gate.getValue();
                if ((value[1] & 1) == 0) {
                    loader.clearIdtHandler(vector);
                } else {
                    loader.setIdtHandler(vector, value[0], (value[1] >>> 1) & 3);
                }
            }
            throw e;
        }
    }
}