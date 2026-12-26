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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Headless tests for the GUI-2 source-editor model. */
class ProgramEditorModelTest {

    @Test
    @DisplayName("a new editor contains an Assembler template")
    void defaultsToAssemblerTemplate() {
        ProgramEditorModel model = new ProgramEditorModel();

        assertEquals(ProgramEditorModel.Language.ASSEMBLER,
                model.getLanguage());
        assertTrue(model.getSource().contains("section .text"));
    }

    @Test
    @DisplayName("newProgram selects the requested language and template")
    void newProgramSelectsTemplate() {
        ProgramEditorModel model = new ProgramEditorModel();

        model.newProgram(ProgramEditorModel.Language.SYSC);

        assertEquals(ProgramEditorModel.Language.SYSC, model.getLanguage());
        assertTrue(model.getSource().contains("int main()"));
    }

    @Test
    @DisplayName("changing source language preserves the current text")
    void changingLanguagePreservesSource() {
        ProgramEditorModel model = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "mov eax, 1\n");

        model.setLanguage(ProgramEditorModel.Language.SYSC);
        model.setSource("int main() { return 0; }\n");
        model.setLanguage(ProgramEditorModel.Language.ASSEMBLER);

        assertEquals("int main() { return 0; }\n", model.getSource());
        assertEquals(ProgramEditorModel.Language.ASSEMBLER,
                model.getLanguage());
    }

    @Test
    @DisplayName("build demand is set by edits and cleared only by markBuilt")
    void tracksBuildDemand() {
        ProgramEditorModel model = new ProgramEditorModel();
        assertEquals(false, model.isBuildRequired());

        model.setSource("section .text\nstart: nop\n");
        assertEquals(true, model.isBuildRequired());
        model.markBuilt();
        assertEquals(false, model.isBuildRequired());

        model.newProgram(ProgramEditorModel.Language.SYSC);
        assertEquals(true, model.isBuildRequired());
        model.markBuilt();
        model.requestBuild();
        assertEquals(true, model.isBuildRequired());
    }

    @Test
    @DisplayName("dirty state survives builds and is cleared only by saving")
    void tracksDirtyState() {
        ProgramEditorModel model = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "section .text\n");
        assertFalse(model.isDirty());

        model.setSource("section .text\nstart: nop\n");
        model.markBuilt();
        assertTrue(model.isDirty(), "building is not saving");
        model.markSaved();
        assertFalse(model.isDirty());

        model.setLanguage(ProgramEditorModel.Language.SYSC);
        assertTrue(model.isDirty());
        model.markSaved();
        model.newProgram(ProgramEditorModel.Language.ASSEMBLER);
        assertTrue(model.isDirty());
    }

    @Test
    @DisplayName("null model values are rejected")
    void rejectsNullValues() {
        ProgramEditorModel model = new ProgramEditorModel();

        assertThrows(IllegalArgumentException.class,
                () -> model.setLanguage(null));
        assertThrows(IllegalArgumentException.class,
                () -> model.setSource(null));
        assertThrows(IllegalArgumentException.class,
                () -> model.newProgram(null));
    }
}
