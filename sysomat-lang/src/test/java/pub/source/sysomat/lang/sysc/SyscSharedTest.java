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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.cpu.CpuState;

/** Tests for the {@code __shared} storage class in SysC. */
class SyscSharedTest {

    private static final int RAM = 4 * 1024 * 1024;

    private static SyscUnit analyze(String source) throws SyscException {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return unit;
    }

    @Test
    void sharedAndPrivateGlobalsUseDifferentSections() throws Exception {
        SyscUnit unit = analyze(String.join("\n",
                "__shared int sharedValue = 7;",
                "int privateValue = 3;",
                "int main() { return sharedValue + privateValue; }"));
        assertTrue(unit.getGlobals().get(0).isShared());
        assertFalse(unit.getGlobals().get(1).isShared());
        String generated = SyscCodeGenerator.generate(unit);
        int sharedSection = generated.indexOf("section .shared");
        int sharedLabel = generated.indexOf("sharedValue:");
        int dataSection = generated.indexOf("section .data");
        int privateLabel = generated.indexOf("privateValue:");
        assertTrue(sharedSection >= 0 && sharedSection < sharedLabel
                && sharedLabel < dataSection && dataSection < privateLabel,
                generated);

        Program program = new Assembler().assemble(generated);
        Loader loader = new Loader(RAM);
        Process first = loader.load(program);
        for (int i = 0; i < 2000
                && loader.getCpu().getState() == CpuState.RUNNING; i++) {
            loader.getCpu().step();
        }
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(10, first.getExitCode());
        assertEquals(7, loader.getMemory().readWord(
                loader.getSharedUserFrame()));
    }

    @Test
    void sharedAttributeIsRejectedOnFunctionsAndKernelModules() throws Exception {
        assertThrows(SyscException.class, () -> new SyscParser(
                "__shared int main() { return 0; }").parseUnit());
        SyscUnit unit = analyze("__shared int value; int main() { return 0; }");
        assertThrows(SyscException.class,
                () -> SyscCodeGenerator.generate(unit, false));
    }
}
