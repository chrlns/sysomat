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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.LoadedKernelModule;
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
 * Installation maps an isolated module and transactionally writes its IDT
 * entries. Replacement and reset reclaim the retired installation after its
 * gates and other references have been removed.
 */
final class TrapModuleInstaller {

    /** Prefix of an Assembler handler label; the suffix is the vector. */
    static final String ASSEMBLER_PREFIX = "interrupt_";
    /** Vector of the page-fault exception, which has an error code. */
    private static final int PAGE_FAULT_VECTOR = 14;

    private static final Pattern ASSEMBLER_HANDLER = Pattern.compile(
            "^interrupt_(0[xX][0-9a-fA-F]+|[0-9]+)$",
            Pattern.CASE_INSENSITIVE);

    /** One IDT handler decoded while building a module. */
    private static final class Handler {
        private final int vector;
        private final String name;
        private final int dpl;

        private Handler(int vector, String name, int dpl) {
            this.vector = vector;
            this.name = name;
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
    private final Map<Loader, LoadedKernelModule> installedModules =
            new WeakHashMap<>();
    private final Map<Loader, Long> generations = new WeakHashMap<>();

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
            if (vector == PAGE_FAULT_VECTOR
                    && function.getBody().getStatements().isEmpty()) {
                throw new ProgramBuildException(function.getLine(),
                        function.getColumn(), messages.get(
                                "editor.module.validation.trap.emptyPageFault"),
                        null);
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
                    new Handler(vector, function.getName(), dplFor(vector)));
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
            if (vector == PAGE_FAULT_VECTOR
                    && isEmptyAssemblerHandler(program, label)) {
                throw new ProgramBuildException(line.getSourceLine(), 1,
                        messages.get(
                                "editor.module.validation.trap.emptyPageFault"),
                        null);
            }
            Handler previous = handlers.putIfAbsent(vector,
                    new Handler(vector, label, dplFor(vector)));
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

    /**
     * Recognizes the empty Assembler page-fault stubs accepted by the old
     * template. A real handler may contain setup and a balanced error-code
     * discard, but an `iret`/`nop` only body would repeatedly fault or return
     * with the error code still on the stack.
     */
    private static boolean isEmptyAssemblerHandler(Program program,
            String label) {
        boolean textSection = false;
        boolean inHandler = false;
        boolean hasErrorCodeDiscard = false;
        for (ListingLine line : program.getListing().getLines()) {
            String text = line.getText();
            if ("section .text".equals(text)) {
                if (inHandler) {
                    break;
                }
                textSection = true;
                continue;
            }
            if ("section .data".equals(text)) {
                if (inHandler) {
                    break;
                }
                textSection = false;
                continue;
            }
            if (!textSection) {
                continue;
            }
            if (text.equalsIgnoreCase(label + ":")) {
                inHandler = true;
                continue;
            }
            if (!inHandler) {
                continue;
            }
            if (text.endsWith(":")) {
                String nextLabel = text.substring(0, text.length() - 1);
                if (ASSEMBLER_HANDLER.matcher(nextLabel).matches()) {
                    break;
                }
                continue;
            }
            if (line.getBytes() == null) {
                continue;
            }
            String instruction = text.trim().toLowerCase(Locale.ROOT);
            if (instruction.equals("add esp, 4")) {
                hasErrorCodeDiscard = true;
                continue;
            }
            if (!instruction.equals("iret") && !instruction.equals("nop")) {
                return false;
            }
        }
        // A handler is "empty" only if it returns without discarding the
        // error code. Vectors 8, 13, 14 push an error code that iret does
        // not remove; add esp, 4 before iret is the correct minimal handler.
        return inHandler && !hasErrorCodeDiscard;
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
     * Maps a validated module and installs all of its relocated IDT handlers.
     * Previous gates are captured and restored on activation failure. The
     * previous module is unloaded only after the new gates are active. The
     * call must run under the machine write lock.
     *
     * @param loader the running machine, not {@code null}
     * @param module the validated module, not {@code null}
     * @return the new installation handle
     */
    LoadedKernelModule install(Loader loader, BuiltModule module) {
        if (loader == null || module == null) {
            throw new IllegalArgumentException(
                    "loader and module must not be null");
        }
        if (loader.getIdtFrame() < 0) {
            throw new IllegalStateException("the machine is not loaded");
        }
        LoadedKernelModule previousModule = currentModule(loader);
        if (previousModule != null) {
            loader.validateKernelModuleUnload(previousModule);
        }
        Set<Integer> previousVectors = installedVectors.get(loader);
        Set<Integer> affected = new TreeSet<>();
        affected.addAll(module.vectors);
        if (previousVectors != null) {
            affected.addAll(previousVectors);
        }
        Map<Integer, int[]> previousGates = new TreeMap<>();
        for (int vector : affected) {
            int entry = loader.getIdtFrame() + vector * 8;
            previousGates.put(vector, new int[] {
                    loader.getMemory().readWord(entry),
                    loader.getMemory().readWord(entry + 4)});
        }
        LoadedKernelModule installed = loader.loadKernelModuleForActivation(
                module.program);
        try {
            for (Handler handler : module.handlers) {
                loader.setIdtHandler(handler.vector,
                        installed.getSymbolAddress(handler.name), handler.dpl);
            }
            if (previousVectors != null) {
                for (int vector : previousVectors) {
                    if (!module.vectors.contains(vector)) {
                        loader.clearIdtHandler(vector);
                    }
                }
            }
            loader.commitKernelModuleInstallation(installed);
        } catch (RuntimeException e) {
            for (Map.Entry<Integer, int[]> gate : previousGates.entrySet()) {
                restoreGate(loader, gate.getKey(), gate.getValue());
            }
            loader.abortKernelModuleInstallation(installed);
            throw e;
        }
        rememberModule(loader, installed, module.vectors);
        if (previousModule != null) {
            loader.unloadKernelModule(previousModule);
        }
        return installed;
    }

    /** Restores one captured IDT gate during activation rollback. */
    private static void restoreGate(Loader loader, int vector, int[] gate) {
        if ((gate[1] & 1) == 0) {
            loader.clearIdtHandler(vector);
        } else {
            loader.setIdtHandler(vector, gate[0], (gate[1] >>> 1) & 3);
        }
    }

    /**
     * Re-registers a session entry by its saved IDT addresses.
     *
     * @param loader the restored machine, not {@code null}
     * @param vectors vectors installed by the saved module, not {@code null}
     */
    void restore(Loader loader, Set<Integer> vectors) {
        restore(loader, -1, vectors);
    }

    /**
     * Re-registers the vectors of an already restored trap module. The IDT
     * bytes are part of the restored RAM; this method restores only the
     * installer bookkeeping needed by a later selective reset. Entries with
     * an installation ID require every gate to point into that module;
     * entries without an ID use a consistent address fallback.
     *
     * @param loader the restored machine, not {@code null}
     * @param moduleId the saved installation ID, or -1 for the address fallback
     * @param vectors vectors installed by the saved module, not {@code null}
     */
    void restore(Loader loader, long moduleId, Set<Integer> vectors) {
        if (loader == null || vectors == null || vectors.isEmpty()) {
            throw new IllegalArgumentException(
                    "loader and a non-empty vector set are required");
        }
        if (moduleId == 0 || moduleId < -1) {
            throw new IllegalArgumentException("invalid module ID");
        }
        if (loader.getIdtFrame() < 0) {
            throw new IllegalStateException("the machine is not loaded");
        }
        LoadedKernelModule identified = moduleId > 0
                ? loader.getKernelModule(moduleId) : null;
        if (moduleId > 0 && identified == null) {
            throw new IllegalArgumentException(
                    "saved trap module installation is missing");
        }
        LoadedKernelModule legacyModule = null;
        for (int vector : vectors) {
            int entry = loader.getIdtFrame() + vector * 8;
            int address = loader.getMemory().readWord(entry);
            boolean present = (loader.getMemory().readWord(entry + 4) & 1) != 0;
            if (identified != null) {
                if (!present || !identified.contains(address)) {
                    throw new IllegalArgumentException(
                            "saved trap gate does not match its installation");
                }
                continue;
            }
            LoadedKernelModule candidate = present
                    ? loader.findKernelModule(address) : null;
            if (candidate != null) {
                if (legacyModule != null
                        && legacyModule.getId() != candidate.getId()) {
                    throw new IllegalArgumentException(
                            "saved trap gates belong to different modules");
                }
                legacyModule = candidate;
            }
        }
        rememberModule(loader, identified != null ? identified : legacyModule,
                vectors);
    }

    /**
     * Clears this installer's IDT entries, restores the Java-handler fallback,
     * and unloads the module after validating all retirement preconditions.
     * The call is idempotent and must run under the machine write lock.
     *
     * @param loader the running machine, not {@code null}
     */
    void reset(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        Set<Integer> vectors = currentVectors(loader);
        if (vectors == null) {
            return;
        }
        LoadedKernelModule installed = installedModules.get(loader);
        if (installed != null) {
            loader.validateKernelModuleUnload(installed);
        }
        for (int vector : vectors) {
            loader.clearIdtHandler(vector);
        }
        if (installed != null) {
            loader.unloadKernelModule(installed);
        }
        clearBookkeeping(loader);
    }

    /** Returns the module only if its bookkeeping matches this machine image. */
    private LoadedKernelModule currentModule(Loader loader) {
        Long generation = generations.get(loader);
        LoadedKernelModule installed = installedModules.get(loader);
        if (generation == null
                || generation.longValue() != loader.getMachineGeneration()
                || (installed != null
                        && loader.getKernelModule(installed.getId()) != installed)) {
            clearBookkeeping(loader);
            return null;
        }
        return installed;
    }

    /** Returns vectors after validating their machine generation. */
    private Set<Integer> currentVectors(Loader loader) {
        currentModule(loader);
        return installedVectors.get(loader);
    }

    /** Records module and vector bookkeeping for one machine generation. */
    private void rememberModule(Loader loader, LoadedKernelModule module,
            Set<Integer> vectors) {
        if (module == null) {
            installedModules.remove(loader);
        } else {
            installedModules.put(loader, module);
        }
        installedVectors.put(loader, new LinkedHashSet<>(vectors));
        generations.put(loader, loader.getMachineGeneration());
    }

    /** Drops all trap bookkeeping for one loader. */
    private void clearBookkeeping(Loader loader) {
        installedModules.remove(loader);
        installedVectors.remove(loader);
        generations.remove(loader);
    }
}
