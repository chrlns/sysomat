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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.mmu.Mmu;

/** Headless tests for Assembler/SysC building into fresh loaders. */
class ProgramBuilderTest {

    @Test
    @DisplayName("Assembler builds a fresh executable without touching the old machine")
    void buildsAssemblerProgram() throws Exception {
        Loader old = TestMachines.sampleLoader();
        old.getCpu().step();
        long oldTime = old.getCpu().getLogicalTime();
        ProgramBuilder.Configuration configuration =
                ProgramBuilder.configurationOf(old);
        String source = "section .text\nstart:\n"
                + "    mov eax, 1\n    mov ebx, 42\n    int 0x80\n";

        Loader built = ProgramBuilder.build(
                ProgramEditorModel.Language.ASSEMBLER, source, configuration);
        Process process = built.getKernel().getRunning();
        built.getCpu().run(20);

        assertNotSame(old, built);
        assertEquals(oldTime, old.getCpu().getLogicalTime());
        assertEquals(42, process.getExitCode());
    }

    @Test
    @DisplayName("SysC is compiled, assembled and executed")
    void buildsSyscProgram() throws Exception {
        Loader old = TestMachines.sampleLoader();
        ProgramBuilder.Configuration configuration =
                ProgramBuilder.configurationOf(old);

        Loader built = ProgramBuilder.build(
                ProgramEditorModel.Language.SYSC,
                "int main() {\n    return 7;\n}\n", configuration);
        Process process = built.getKernel().getRunning();
        built.getCpu().run(100);

        assertEquals(7, process.getExitCode());
    }

    @Test
    @DisplayName("Assembler errors carry line and column and leave the old machine alone")
    void assemblerErrorHasPosition() {
        Loader old = TestMachines.sampleLoader();
        old.getCpu().step();
        long oldTime = old.getCpu().getLogicalTime();
        ProgramBuilder.Configuration configuration =
                ProgramBuilder.configurationOf(old);

        ProgramBuildException error = assertThrows(ProgramBuildException.class,
                () -> ProgramBuilder.build(
                        ProgramEditorModel.Language.ASSEMBLER,
                        "section .text\nstart:\n    mov eax, missing\n",
                        configuration));

        assertEquals(3, error.getLine());
        assertEquals(1, error.getColumn());
        assertEquals(oldTime, old.getCpu().getLogicalTime());
    }

    @Test
    @DisplayName("SysC errors carry line and column")
    void syscErrorHasPosition() {
        ProgramBuilder.Configuration configuration =
                ProgramBuilder.configurationOf(TestMachines.sampleLoader());

        ProgramBuildException error = assertThrows(ProgramBuildException.class,
                () -> ProgramBuilder.build(
                        ProgramEditorModel.Language.SYSC,
                        "int main() {\n    return ;\n}\n", configuration));

        assertEquals(2, error.getLine());
        assertTrue(error.getColumn() > 0);
    }

    @Test
    @DisplayName("the editor hello template prints exactly Hello plus newline, no NULs")
    void helloTemplatePrintsExactConsoleOutput() throws Exception {
        ProgramEditorModel editor = new ProgramEditorModel();
        ProgramBuilder.Configuration configuration =
                ProgramBuilder.configurationOf(TestMachines.sampleLoader());

        Loader built = ProgramBuilder.build(editor.getLanguage(),
                editor.getSource(), configuration);
        Process process = built.getKernel().getRunning();
        built.getCpu().run(100);

        String output = built.getConsole().getOutputText();
        assertEquals(0, process.getExitCode());
        assertEquals("Hello\n", output,
                "the write length must match the 6 message bytes");
        assertEquals(6, output.length());
        assertFalse(output.contains("\0"),
                "no NUL padding may follow the message");
    }

    @Test
    @DisplayName("the fresh machine keeps RAM, pool and replacement configuration")
    void preservesHardwareConfiguration() throws Exception {
        Loader base = new Loader(4 * 1024 * 1024, 1024, 64,
                2 * Mmu.PAGE_SIZE);
        base.load(new Assembler().assemble(TestMachines.SAMPLE));
        base.getPageFaultHandler().setReplacementStrategy(ReplacementStrategy.LRU);
        ProgramBuilder.Configuration configuration =
                ProgramBuilder.configurationOf(base);

        Loader built = ProgramBuilder.build(
                ProgramEditorModel.Language.ASSEMBLER, TestMachines.SAMPLE,
                configuration);

        assertEquals(base.getRamSize(), built.getRamSize());
        assertEquals(2, built.getFramePool().getCapacity());
        assertEquals(ReplacementStrategy.LRU,
                built.getPageFaultHandler().getReplacementStrategy());
    }
}
