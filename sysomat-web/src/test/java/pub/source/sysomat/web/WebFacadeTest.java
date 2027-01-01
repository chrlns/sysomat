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
package pub.source.sysomat.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;

/** Unit tests for the JavaScript-facing {@link WebFacade} adapter. */
class WebFacadeTest {

    @BeforeEach
    void initialize() {
        WebFacade.init();
    }

    @Test
    void assemblesAndLoadsProgram() {
        byte[] image = WebFacade.assemble("section .text\nstart:\n    nop\n");

        assertEquals("", WebFacade.getLastError());
        assertTrue(image.length > 0);
        assertTrue(WebFacade.loadProgram(image));
        assertEquals("", WebFacade.getLastError());
        assertEquals(WebFacade.REG_COUNT + 2,
                WebFacade.getMachineView().split(",").length);
    }

    @Test
    void compilesSyscToAssembler() {
        String assembly = WebFacade.compileSysc("int main() { return 0; }");

        assertEquals("", WebFacade.getLastError());
        assertTrue(assembly.contains("section .text"));
    }

    @Test
    void failedLoadKeepsCurrentMachine() {
        byte[] image = WebFacade.assemble("section .text\nstart:\n    nop\n");
        assertTrue(WebFacade.loadProgram(image));
        String before = WebFacade.getMachineView();

        assertFalse(WebFacade.loadProgram(new byte[] {1, 2, 3}));

        assertEquals(before, WebFacade.getMachineView());
        assertFalse(WebFacade.getLastError().isEmpty());
    }

    @Test
    void executesProgramAndPublishesConsoleOutput() {
        byte[] image = WebFacade.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 2",
                "    mov ebx, message",
                "    mov ecx, 2",
                "    int 0x80",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "message:",
                "    db 72, 105"));
        assertTrue(WebFacade.loadProgram(image));

        WebFacade.run(100);

        assertEquals("", WebFacade.getLastError());
        assertTrue(WebFacade.getConsoleText().contains("Hi"));

        String stoppedView = WebFacade.getMachineView();
        WebFacade.step();
        assertEquals(stoppedView, WebFacade.getMachineView());
    }

    @Test
    void runClampsMaxInstructionsToBoundedBatch() {
        byte[] image = WebFacade.assemble(String.join("\n",
                "section .text",
                "start:",
                "loop:",
                "    nop",
                "    jmp loop"));
        assertTrue(WebFacade.loadProgram(image));

        // Integer.MAX_VALUE would block the JS main thread without a clamp.
        int executed = WebFacade.run(Integer.MAX_VALUE);

        assertEquals("", WebFacade.getLastError());
        assertTrue(executed <= 100_000,
                "run must clamp to MAX_RUN_INSTRUCTIONS, was " + executed);
    }

    @Test
    void exposesReadOnlyMemoryRows() {
        byte[] image = WebFacade.assemble(
                "section .text\nstart:\n    db 1, 2, 3, 4\n");
        assertTrue(WebFacade.loadProgram(image));

        String row = WebFacade.getMemoryRows(Loader.TEXT_VA, 1,
                WebFacade.ADDRESS_SPACE_VIRTUAL);

        assertEquals("", WebFacade.getLastError());
        assertTrue(row.startsWith("00400000  "), row);
        assertTrue(row.contains("01 02 03 04"), row);
    }
}
