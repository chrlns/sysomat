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
 * Java handler (AGENTS.md section 3.3). The handler address is the
 * function's label in the program's symbol table.</p>
 */
public final class SyscKernelModules {

    private SyscKernelModules() {
    }

    /**
     * Marks the IDT entry of every {@code __interrupt(n)} function of
     * the unit present, with the function's address from the program.
     * Vector {@code 0x80} uses DPL 3 so ring-3 {@code int 0x80} can
     * reach it; all other vectors use DPL 0.
     *
     * @param loader  the loaded machine, not {@code null}
     * @param unit    the analyzed kernel module unit, not {@code null}
     * @param program the assembled module, not {@code null}
     * @throws SyscException if a handler function has no label in the
     *         program
     */
    public static void installInterruptHandlers(Loader loader,
            SyscUnit unit, Program program) throws SyscException {
        for (SyscFunction function : unit.getFunctions()) {
            int vector = function.getInterruptVector();
            if (vector < 0) {
                continue;
            }
            Integer address = program.getSymbols().get(function.getName());
            if (address == null) {
                throw new SyscException("handler label is missing from the"
                        + " program", function.getLine(), function.getColumn());
            }
            loader.setIdtHandler(vector, address, vector == 0x80 ? 3 : 0);
        }
    }
}