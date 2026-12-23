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

import java.util.Locale;

import javax.swing.JTextPane;

import org.junit.jupiter.api.Test;

/** Swing rebinding tests for persistent project documents. */
class SessionViewsTest {

    @Test
    void loadAndNewRebindTheProjectTreeAndEditor() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        ProjectModel project = views.getProjectModel();
        String source = "section .text\nstart:\n    nop\n";
        ProjectModel.Document document = project.addDocument("Persist me",
                ProjectModel.Kind.PROGRAM,
                ProgramEditorModel.Language.ASSEMBLER, source);
        project.select(document);
        views.setLoader(model.getLoader());
        byte[] saved = model.saveSession();

        model.newSession();
        views.setLoader(model.getLoader());
        assertEquals(4, project.getDocuments().size(),
                "New leaves one program and three system documents");

        model.loadSession(saved);
        views.setLoader(model.getLoader());

        assertEquals(5, project.getDocuments().size());
        assertEquals("Persist me", project.getSelected().getName());
        JTextPane editor = SwingTestSupport.find(views, JTextPane.class).get(0);
        assertEquals(source, editor.getText());
    }

    @Test
    void loadAnotherLocaleRebindsBeforeRetexting() {
        AppModel english = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews englishViews = new MachineViews(english);
        ProjectModel.Document document = englishViews.getProjectModel()
                .addDocument("Persist me", ProjectModel.Kind.PROGRAM,
                        ProgramEditorModel.Language.ASSEMBLER,
                        "section .text\nstart:\n    nop\n");
        englishViews.getProjectModel().select(document);
        englishViews.setLoader(english.getLoader());
        byte[] saved = english.saveSession();

        AppModel german = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews germanViews = new MachineViews(german);
        german.addPropertyChangeListener(event -> {
            if (AppModel.PROP_SESSION.equals(event.getPropertyName())) {
                germanViews.setLoader(german.getLoader());
            } else if (AppModel.PROP_LOCALE.equals(event.getPropertyName())) {
                germanViews.applyTexts();
            }
        });

        german.loadSession(saved);

        assertEquals(Locale.ENGLISH, german.getLocale());
        assertEquals(5, germanViews.getProjectModel().getDocuments().size());
        assertEquals("Persist me",
                germanViews.getProjectModel().getSelected().getName());
        ProjectModel.Document system = germanViews.getProjectModel()
                .getDocuments().stream()
                .filter(candidate -> !candidate.isEditable()
                        && candidate.getKind()
                                == ProjectModel.Kind.PAGE_REPLACEMENT)
                .findFirst()
                .orElseThrow();
        assertEquals("Page replacement (System)", system.getName());
    }
}
