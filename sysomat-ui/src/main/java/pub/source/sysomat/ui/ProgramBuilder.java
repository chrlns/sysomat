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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscException;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;
import pub.source.sysomat.machine.mmu.Mmu;

/** Headless builder of a fresh loader from editor source text. */
final class ProgramBuilder {

    private static final Pattern SYSC_LINE =
            Pattern.compile("; sysc (\\d+)");

    private ProgramBuilder() {
    }

    /** Immutable hardware configuration captured from the current loader. */
    static final class Configuration {

        private final int ramSize;
        private final int swapSlots;
        private final int maxProcesses;
        private final int framePoolFrames;

        private Configuration(Loader loader) {
            FramePool pool = loader.getFramePool();
            this.ramSize = loader.getRamSize();
            this.swapSlots = loader.getSwap().getSlotCount();
            this.maxProcesses = loader.getKernel().getTable().getMaxProcesses();
            this.framePoolFrames = pool == null ? 0 : pool.getCapacity();
        }

        private Loader newLoader() {
            return new Loader(ramSize, swapSlots, maxProcesses,
                    framePoolFrames * Mmu.PAGE_SIZE);
        }
    }

    /**
     * Captures the hardware configuration without retaining mutable loader
     * state. The current machine can therefore keep running during a build.
     *
     * @param loader configuration source, not {@code null}
     * @return immutable configuration
     */
    static Configuration configurationOf(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        return new Configuration(loader);
    }

    /**
     * Builds and loads a fresh machine. The supplied configuration and the
     * current machine are never mutated; any failure leaves them untouched.
     *
     * @param language source language, not {@code null}
     * @param source source text, not {@code null}
     * @param configuration hardware configuration, not {@code null}
     * @return the successfully loaded fresh loader
     * @throws ProgramBuildException if compilation, assembly or loading fails
     */
    static Loader build(ProgramEditorModel.Language language, String source,
            Configuration configuration) throws ProgramBuildException {
        if (language == null || source == null || configuration == null) {
            throw new IllegalArgumentException(
                    "language, source and configuration must not be null");
        }
        Program program = check(language, source);
        try {
            Loader loader = configuration.newLoader();
            loader.load(program);
            return loader;
        } catch (RuntimeException e) {
            throw new ProgramBuildException(1, 1, message(e), e);
        }
    }

    /**
     * Checks source correctness without creating or loading a machine.
     *
     * @param language source language, not {@code null}
     * @param source source text, not {@code null}
     * @return the assembled program, which the caller may discard
     * @throws ProgramBuildException if compilation or assembly fails
     */
    static Program check(ProgramEditorModel.Language language, String source)
            throws ProgramBuildException {
        if (language == null || source == null) {
            throw new IllegalArgumentException(
                    "language and source must not be null");
        }
        return assemble(language, source);
    }

    private static Program assemble(ProgramEditorModel.Language language,
            String source) throws ProgramBuildException {
        if (language == ProgramEditorModel.Language.ASSEMBLER) {
            try {
                return new Assembler().assemble(source);
            } catch (AssemblerException e) {
                throw new ProgramBuildException(e.getLine(), 1,
                        e.getMessage(), e);
            }
        }
        try {
            SyscUnit unit = new SyscParser(source).parseUnit();
            SyscAnalyzer.analyze(unit);
            String assembly = SyscCodeGenerator.generate(unit);
            try {
                return new Assembler().assemble(assembly);
            } catch (AssemblerException e) {
                throw new ProgramBuildException(
                        sourceLine(assembly, e.getLine()), 1,
                        e.getMessage(), e);
            }
        } catch (SyscException e) {
            throw new ProgramBuildException(e.getLine(), e.getColumn(),
                    e.getMessage(), e);
        }
    }

    /**
     * Maps a generated assembler line back to its SysC source line.
     * Package-private so the GUI-5 kernel-module builder reports the
     * same positioned errors as the program build.
     */
    static int sourceLine(String assembly, int generatedLine) {
        if (generatedLine < 1) {
            return 1;
        }
        String[] lines = assembly.split("\\n", -1);
        int mapped = 1;
        for (int index = 0; index < generatedLine && index < lines.length;
                index++) {
            Matcher matcher = SYSC_LINE.matcher(lines[index]);
            if (matcher.find()) {
                mapped = Integer.parseInt(matcher.group(1));
            }
        }
        return mapped;
    }

    private static String message(Throwable failure) {
        return failure.getMessage() == null
                ? failure.toString() : failure.getMessage();
    }
}
