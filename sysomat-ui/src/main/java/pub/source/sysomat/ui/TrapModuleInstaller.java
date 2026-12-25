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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.ListingLine;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscException;
import pub.source.sysomat.lang.sysc.SyscFunction;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;

/**
 * Headless installer of guest trap-handler modules into a running
 * machine (GUI-6b). SysC modules declare handlers with
 * {@code __interrupt(n)}; Assembler modules declare them with labels
 * named {@code interrupt_<vector>}. Building never touches the machine.
 * Installation maps the module and writes its IDT entries, and reset
 * clears only the entries installed by this installer.
 */
final class TrapModuleInstaller {

    /** Prefix of an Assembler handler label; the suffix is the vector. */
    static final String ASSEMBLER_PREFIX = "interrupt_";

    private static final Pattern ASSEMBLER_HANDLER = Pattern.compile(
            "^interrupt_(0[xX][0-9a-fA-F]+|[0-9]+)$",
            Pattern.CASE_INSENSITIVE);

    /** One IDT handler decoded while building a module. */
    private static final class Handler {
        private final int vector;
        private final int address;
        private final int dpl;

        private Handler(int vector, int address, int dpl) {
            this.vector = vector;
            this.address = address;
            this.dpl = dpl;
        }
    }

    /** A validated module and all of its decoded IDT handlers. */
    static final class BuiltModule {
        private final Program program;
        private final List<Handler> handlers;
        private final Set<Integer> vectors;

        private BuiltModule(Program program, List<Handler> handlers) {
            this.program = program;
            this.handlers = Collections.unmodifiableList(
                    new ArrayList<>(handlers));
            Set<Integer> vectorSet = new LinkedHashSet<>();
            for (Handler handler : handlers) {
                vectorSet.add(handler.vector);
            }
            this.vectors = Collections.unmodifiableSet(vectorSet);
        }

        /** @return the assembled kernel module */
        Program getProgram() {
            return program;
        }

        /** @return the vectors installed by this module */
        Set<Integer> getVectors() {
            return vectors;
        }
    }

    /* Weak keys avoid retaining replaced machines for the window lifetime. */
    private final Map<Loader, Set<Integer>> installedVectors =
            new WeakHashMap<>();

    TrapModuleInstaller() {
    }

    /**
     * Builds and validates a SysC or Assembler trap-handler module
     * without touching a machine.
     *
     * @param language source language, not {@code null}
     * @param source source text, not {@code null}
     * @param messages the active interface texts, not {@code null}
     * @return the validated module
     * @throws ProgramBuildException if compilation, assembly, or handler
     *         declaration validation fails
     */
    static BuiltModule buildModule(ProgramEditorModel.Language language,
            String source, Messages messages) throws ProgramBuildException {
        if (language == null) {
            throw new IllegalArgumentException("language must not be null");
        }
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        if (language == ProgramEditorModel.Language.SYSC) {
            return buildSysc(source, messages);
        }
        if (language == ProgramEditorModel.Language.ASSEMBLER) {
            return buildAssembler(source, messages);
        }
        throw new IllegalArgumentException("unsupported language: " + language);
    }

    private static BuiltModule buildSysc(String source, Messages messages)
            throws ProgramBuildException {
        SyscUnit unit;
        Program program;
        try {
            unit = new SyscParser(source).parseUnit();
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

        Map<Integer, Handler> handlers = new TreeMap<>();
        for (SyscFunction function : unit.getFunctions()) {
            int vector = function.getInterruptVector();
            if (vector < 0) {
                continue;
            }
            Integer address = program.getSymbols().get(function.getName());
            if (address == null) {
                throw new ProgramBuildException(function.getLine(),
                        function.getColumn(),
                        messages.get(
                                "editor.module.validation.trap.missingLabel"),
                        null);
            }
            Handler previous = handlers.putIfAbsent(vector,
                    new Handler(vector, address, dplFor(vector)));
            if (previous != null) {
                throw new ProgramBuildException(function.getLine(),
                        function.getColumn(),
                        messages.get(
                                "editor.module.validation.trap.duplicateVector",
                                vector),
                        null);
            }
        }
        if (handlers.isEmpty()) {
            throw new ProgramBuildException(1, 1,
                    messages.get(
                            "editor.module.validation.trap.noSyscHandler"),
                    null);
        }
        return new BuiltModule(program, new ArrayList<>(handlers.values()));
    }

    private static BuiltModule buildAssembler(String source, Messages messages)
            throws ProgramBuildException {
        Program program;
        try {
            program = new Assembler().assemble(source);
        } catch (AssemblerException e) {
            throw new ProgramBuildException(e.getLine(), 1,
                    e.getMessage(), e);
        }

        if (program.getListing() == null) {
            throw new ProgramBuildException(1, 1,
                    messages.get("editor.module.validation.trap.noListing"),
                    null);
        }
        Map<Integer, Handler> handlers = new TreeMap<>();
        String section = ".text";
        for (ListingLine line : program.getListing().getLines()) {
            String text = line.getText();
            if ("section .text".equals(text)) {
                section = ".text";
                continue;
            }
            if ("section .data".equals(text)) {
                section = ".data";
                continue;
            }
            if (!".text".equals(section) || !text.endsWith(":")) {
                continue;
            }
            String label = text.substring(0, text.length() - 1);
            Integer address = program.getSymbols().get(label);
            if (address == null) {
                continue;
            }
            Matcher matcher = ASSEMBLER_HANDLER.matcher(label);
            if (!matcher.matches()) {
                continue;
            }
            int vector;
            try {
                vector = parseVector(matcher.group(1));
            } catch (NumberFormatException e) {
                throw new ProgramBuildException(1, 1,
                        messages.get(
                                "editor.module.validation.trap.invalidVector",
                                label),
                        e);
            }
            if (vector < 0 || vector > 255) {
                throw new ProgramBuildException(1, 1,
                        messages.get(
                                "editor.module.validation.trap.vectorOutOfRange",
                                vector),
                        null);
            }
            Handler previous = handlers.putIfAbsent(vector,
                    new Handler(vector, address, dplFor(vector)));
            if (previous != null) {
                throw new ProgramBuildException(1, 1,
                        messages.get(
                                "editor.module.validation.trap.duplicateVector",
                                vector),
                        null);
            }
        }
        if (handlers.isEmpty()) {
            throw new ProgramBuildException(1, 1,
                    messages.get(
                            "editor.module.validation.trap.noAssemblerHandler"),
                    null);
        }
        return new BuiltModule(program, new ArrayList<>(handlers.values()));
    }

    private static int parseVector(String text) {
        if (text.startsWith("0x") || text.startsWith("0X")) {
            return Integer.parseInt(text.substring(2), 16);
        }
        return Integer.parseInt(text);
    }

    private static int dplFor(int vector) {
        return vector == Kernel.SYSCALL_VECTOR ? 3 : 0;
    }

    /**
     * Maps a validated module and installs all of its IDT handlers. The
     * call must run under the machine write lock. Installing another
     * trap module replaces handlers for vectors used by the new module
     * and clears old vectors that are no longer present.
     *
     * @param loader the running machine, not {@code null}
     * @param module the validated module, not {@code null}
     */
    void install(Loader loader, BuiltModule module) {
        if (loader == null || module == null) {
            throw new IllegalArgumentException(
                    "loader and module must not be null");
        }
        loader.loadKernelModule(module.program);
        for (Handler handler : module.handlers) {
            loader.setIdtHandler(handler.vector, handler.address, handler.dpl);
        }
        Set<Integer> previous = installedVectors.get(loader);
        if (previous != null) {
            for (int vector : previous) {
                if (!module.vectors.contains(vector)) {
                    loader.clearIdtHandler(vector);
                }
            }
        }
        installedVectors.put(loader, new LinkedHashSet<>(module.vectors));
    }

    /**
     * Re-registers the vectors of an already restored trap module. The IDT
     * bytes are part of the restored RAM; this method restores only the
     * installer bookkeeping needed by a later selective reset.
     *
     * @param loader the restored machine, not {@code null}
     * @param vectors vectors installed by the saved module, not {@code null}
     */
    void restore(Loader loader, Set<Integer> vectors) {
        if (loader == null || vectors == null || vectors.isEmpty()) {
            throw new IllegalArgumentException(
                    "loader and a non-empty vector set are required");
        }
        installedVectors.put(loader, new LinkedHashSet<>(vectors));
    }

    /**
     * Clears the IDT entries installed by this installer for {@code loader}
     * and restores the normal Java-handler fallback. The call is
     * idempotent and must run under the machine write lock.
     *
     * @param loader the running machine, not {@code null}
     */
    void reset(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        Set<Integer> vectors = installedVectors.get(loader);
        if (vectors == null) {
            return;
        }
        for (int vector : vectors) {
            loader.clearIdtHandler(vector);
        }
        installedVectors.remove(loader);
    }
}
