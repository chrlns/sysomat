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

import static org.junit.jupiter.api.Assertions.fail;

import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.ExampleSources;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;
import pub.source.sysomat.machine.cpu.CpuState;

/** Shared fixtures for the canonical synchronization observation tests. */
final class SynchronizationTestSupport {

    static final int RAM = 4 * 1024 * 1024;

    private SynchronizationTestSupport() {
    }

    static Program program(String fileName) throws Exception {
        SyscUnit unit = new SyscParser(ExampleSources.read(fileName)).parseUnit();
        SyscAnalyzer.analyze(unit);
        return new Assembler().assemble(SyscCodeGenerator.generate(unit));
    }

    static Loader loadCopies(Program program, int count) {
        Loader loader = new Loader(RAM);
        loader.load(program);
        for (int index = 1; index < count; index++) {
            loader.createProcess(program);
        }
        return loader;
    }

    static void runSteps(Loader loader, int steps) {
        for (int index = 0; index < steps; index++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                return;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
    }

    static void runToEndOrFail(Loader loader, int maxSteps) {
        runSteps(loader, maxSteps);
        if (loader.getCpu().getState() != CpuState.STOPPED) {
            fail("machine did not stop within " + maxSteps + " steps");
        }
    }

    static int sharedWord(Loader loader, Program program, String symbol,
            int offset) {
        int sharedOffset = program.getSymbols().get(symbol)
                - Loader.SHARED_VA + offset;
        return loader.getMemory().readWord(
                loader.getSharedUserFrame() + sharedOffset);
    }
}
