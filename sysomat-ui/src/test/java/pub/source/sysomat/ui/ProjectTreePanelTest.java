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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Swing tests for the GUI-4 project tree. */
class ProjectTreePanelTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("tree categories are localized and leaves are sorted")
    void treeIsLocalizedAndSorted() {
        AppModel appModel = germanModel();
        ProjectModel project = new ProjectModel("Program 1");
        project.addDocument("z-last", ProjectModel.Kind.PROGRAM,
                ProgramEditorModel.Language.ASSEMBLER, "z");
        project.addDocument("a-first", ProjectModel.Kind.PROGRAM,
                ProgramEditorModel.Language.ASSEMBLER, "a");
        project.addDocument("Scheduler", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        ProjectTreePanel panel = new ProjectTreePanel(appModel, project);

        DefaultMutableTreeNode root = root(panel);
        assertEquals("Projekt", root.getUserObject());
        assertEquals(4, root.getChildCount());
        DefaultMutableTreeNode programs =
                (DefaultMutableTreeNode) root.getChildAt(0);
        assertEquals(3, programs.getChildCount());
        assertEquals("a-first", documentAt(programs, 0).getName());
        assertEquals("Program 1", documentAt(programs, 1).getName());
        assertEquals("z-last", documentAt(programs, 2).getName());
        assertEquals("Programm", ((DefaultMutableTreeNode) root.getChildAt(0))
                .getUserObject());

        appModel.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertEquals("Project", root(panel).getUserObject());
        assertEquals("Program", ((DefaultMutableTreeNode) root(panel)
                .getChildAt(0)).getUserObject());
    }

    @Test
    @DisplayName("selecting a leaf selects its independent document")
    void selectingLeafNotifiesOwner() {
        ProjectModel project = new ProjectModel("Program 1");
        ProjectModel.Document document = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        ProjectTreePanel panel = new ProjectTreePanel(germanModel(), project);
        AtomicReference<ProjectModel.Document> selected =
                new AtomicReference<>();
        panel.setSelectionHandler(selected::set);
        DefaultMutableTreeNode root = root(panel);
        DefaultMutableTreeNode category =
                (DefaultMutableTreeNode) root.getChildAt(1);
        DefaultMutableTreeNode leaf =
                (DefaultMutableTreeNode) category.getChildAt(0);

        panel.getTree().setSelectionPath(new TreePath(leaf.getPath()));

        assertSame(document, project.getSelected());
        assertSame(document, selected.get());
    }

    @Test
    @DisplayName("New and Open create selectable UTF-8 documents")
    void newAndOpenCreateDocuments() throws Exception {
        ProjectModel project = new ProjectModel("Program 1");
        ProjectTreePanel panel = new ProjectTreePanel(germanModel(), project);
        java.util.List<JComboBox> boxes =
                SwingTestSupport.find(panel, JComboBox.class);
        assertEquals(1, boxes.size(),
                "only the component selector remains in the tree");
        boxes.get(0).setSelectedIndex(ProjectModel.Kind.SCHEDULER.ordinal());

        ProjectModel.Document created = panel.newDocument(
                ProgramEditorModel.Language.SYSC);
        assertEquals(ProjectModel.Kind.SCHEDULER, created.getKind());
        assertEquals(ProgramEditorModel.Language.SYSC,
                created.getModel().getLanguage());
        assertTrue(created.getModel().getSource().contains("sched_pick"));
        assertSame(created, project.getSelected());

        Path source = tempDir.resolve("trap.sysc");
        String text = "int main() {\n    return 7;\n}\n// Grüße\n";
        Files.writeString(source, text);
        ProjectModel.Document opened = panel.open(source.toFile());
        assertEquals("trap", opened.getName());
        assertEquals(text, opened.getModel().getSource());
        assertEquals(ProgramEditorModel.Language.SYSC,
                opened.getModel().getLanguage());
        assertSame(opened, project.getSelected());
    }

    @Test
    @DisplayName("source open remembers its directory only after a successful read")
    void sourceOpenUpdatesDirectoryAfterSuccess() throws Exception {
        AppModel appModel = germanModel();
        ProjectModel project = new ProjectModel("Program 1");
        ProjectTreePanel panel = new ProjectTreePanel(appModel, project);
        Path directory = Files.createDirectory(tempDir.resolve("sources"));
        Path source = Files.writeString(directory.resolve("program.asm"),
                "section .text\nstart:\n    nop\n");

        panel.open(source.toFile());

        assertEquals(directory.toFile().getAbsoluteFile(),
                appModel.getFileDialogModel().getOpenDirectory());
        assertThrows(IOException.class,
                () -> panel.open(tempDir.resolve("missing.asm").toFile()));
        assertEquals(directory.toFile().getAbsoluteFile(),
                appModel.getFileDialogModel().getOpenDirectory());
    }

    @Test
    @DisplayName("new documents support both source languages")
    void newDocumentSupportsBothLanguages() {
        ProjectModel project = new ProjectModel("Program 1");
        ProjectTreePanel panel = new ProjectTreePanel(germanModel(), project);

        ProjectModel.Document assembler = panel.newDocument(
                ProgramEditorModel.Language.ASSEMBLER);
        ProjectModel.Document sysc = panel.newDocument(
                ProgramEditorModel.Language.SYSC);

        assertEquals(ProgramEditorModel.Language.ASSEMBLER,
                assembler.getModel().getLanguage());
        assertEquals(ProgramEditorModel.Language.SYSC,
                sysc.getModel().getLanguage());
    }

    @Test
    @DisplayName("New document follows the selected tree node, not a stale dropdown")
    void newDocumentFollowsTreeSelection() {
        ProjectModel project = new ProjectModel("Program 1");
        project.addReadOnlyDocument("Scheduler (System)",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.ASSEMBLER, "Round Robin");
        project.addReadOnlyDocument("Trap-Handler (System)",
                ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.ASSEMBLER, "none");
        ProjectTreePanel panel = new ProjectTreePanel(germanModel(), project);

        DefaultMutableTreeNode root = root(panel);
        DefaultMutableTreeNode trapCategory =
                (DefaultMutableTreeNode) root.getChildAt(3);
        panel.getTree().setSelectionPath(
                new TreePath(trapCategory.getPath()));
        ProjectModel.Document fromCategory = panel.newDocument();
        assertEquals(ProjectModel.Kind.TRAP_HANDLER, fromCategory.getKind());

        DefaultMutableTreeNode schedulerCategory =
                (DefaultMutableTreeNode) root.getChildAt(1);
        DefaultMutableTreeNode schedulerLeaf =
                (DefaultMutableTreeNode) schedulerCategory.getChildAt(0);
        panel.getTree().setSelectionPath(
                new TreePath(schedulerLeaf.getPath()));
        ProjectModel.Document fromLeaf = panel.newDocument();
        assertEquals(ProjectModel.Kind.SCHEDULER, fromLeaf.getKind());
        assertEquals(ProgramEditorModel.Language.SYSC,
                fromLeaf.getModel().getLanguage());
        assertTrue(fromLeaf.isEditable());
        assertTrue(fromLeaf.getModel().getSource().contains("sched_pick"));
    }

    @Test
    @DisplayName("every component kind can be created as an editable document")
    void createsEveryComponentKind() {
        for (ProjectModel.Kind kind : ProjectModel.Kind.values()) {
            ProjectModel project = new ProjectModel("Program 1");
            ProjectTreePanel panel = new ProjectTreePanel(germanModel(), project);
            java.util.List<JComboBox> boxes =
                    SwingTestSupport.find(panel, JComboBox.class);
            assertEquals(1, boxes.size());
            boxes.get(0).setSelectedIndex(kind.ordinal());

            ProjectModel.Document document = panel.newDocument(
                    ProgramEditorModel.Language.SYSC);

            assertEquals(kind, document.getKind());
            assertTrue(document.isEditable());
            if (kind == ProjectModel.Kind.SCHEDULER) {
                assertTrue(document.getModel().getSource().contains("sched_pick"));
            } else if (kind == ProjectModel.Kind.PAGE_REPLACEMENT) {
                assertTrue(document.getModel().getSource().contains("page_victim"));
            } else if (kind == ProjectModel.Kind.TRAP_HANDLER) {
                assertTrue(document.getModel().getSource().contains("__interrupt(14)"));
                ProjectModel.Document assembler = panel.newDocument(
                        ProgramEditorModel.Language.ASSEMBLER);
                assertTrue(assembler.getModel().getSource()
                        .contains("interrupt_14:"));
            }
        }
    }

    @Test
    @DisplayName("the component hint wraps onto two localized lines instead of truncating")
    void hintWrapsOntoTwoLines() {
        AppModel appModel = germanModel();
        ProjectModel project = new ProjectModel("Program 1");
        ProjectTreePanel panel = new ProjectTreePanel(appModel, project);

        JLabel hint = hintLabel(panel);
        assertTrue(hint.getText().startsWith("<html>"),
                "the hint uses wrapping markup");
        assertTrue(hint.getText().contains("<br>"),
                "the hint breaks into two lines");
        int lineHeight = hint.getFontMetrics(hint.getFont()).getHeight();
        assertTrue(hint.getPreferredSize().getHeight() > lineHeight * 1.5,
                "the hint needs room for two lines, not one truncated line");

        appModel.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertTrue(hintLabel(panel).getText().contains("<br>"),
                "the English hint also wraps onto two lines");
    }

    private static JLabel hintLabel(ProjectTreePanel panel) {
        return SwingTestSupport.find(panel, JLabel.class).stream()
                .filter(label -> label.getText() != null
                        && label.getText().startsWith("<html>"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing hint label"));
    }

    private static AppModel germanModel() {
        return new AppModel(Locale.GERMAN, Theme.LIGHT,
                TestMachines.sampleLoader());
    }

    private static DefaultMutableTreeNode root(ProjectTreePanel panel) {
        return (DefaultMutableTreeNode) panel.getTree().getModel().getRoot();
    }

    private static ProjectModel.Document documentAt(
            DefaultMutableTreeNode category, int index) {
        return (ProjectModel.Document) ((DefaultMutableTreeNode)
                category.getChildAt(index)).getUserObject();
    }
}
