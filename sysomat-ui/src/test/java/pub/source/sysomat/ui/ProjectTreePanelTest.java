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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import javax.accessibility.Accessible;
import javax.swing.Icon;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreeNode;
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
    @DisplayName("only the installed editable document has a localized green check")
    void installedDocumentsHaveLocalizedGreenChecks() {
        for (ProjectModel.Kind kind : ProjectModel.Kind.values()) {
            if (kind == ProjectModel.Kind.PROGRAM) {
                continue;
            }
            AppModel appModel = germanModel();
            ProjectModel project = appModel.getProjectModel();
            ProjectModel.Document installed = project.addDocument(
                    "installed-" + kind, kind,
                    ProgramEditorModel.Language.SYSC, "source");
            ProjectModel.Document other = project.addDocument(
                    "other-" + kind, kind,
                    ProgramEditorModel.Language.SYSC, "source");
            ProjectModel.Document readOnly = project.addReadOnlyDocument(
                    installed.getName(), kind,
                    ProgramEditorModel.Language.ASSEMBLER, "information");
            ProjectTreePanel panel = new ProjectTreePanel(appModel, project);
            appModel.moduleInstalled(new ModuleSession.Entry(kind,
                    installed.getName(), ProgramEditorModel.Language.SYSC,
                    "source", kind == ProjectModel.Kind.TRAP_HANDLER ? -1 : 1,
                    kind == ProjectModel.Kind.TRAP_HANDLER
                            ? Set.of(14) : Set.of()));

            assertInstalledMark(panel, installed, true,
                    "Installiertes Modul: " + installed.getName());
            assertInstalledMark(panel, other, false, null);
            assertInstalledMark(panel, readOnly, false, null);

            appModel.setLocale(Locale.ENGLISH);
            panel.applyTexts();
            assertInstalledMark(panel, installed, true,
                    "Installed module: " + installed.getName());
            appModel.moduleReset(kind);
            assertInstalledMark(panel, installed, false, null);
        }
    }

    @Test
    @DisplayName("equal document names and sources do not share an installation mark")
    void duplicateDocumentsHaveIndependentInstallationMarks() {
        AppModel appModel = germanModel();
        ProjectModel project = appModel.getProjectModel();
        ProjectModel.Document first = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "same source");
        ProjectModel.Document second = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "same source");
        ProjectTreePanel panel = new ProjectTreePanel(appModel, project);
        project.select(second);
        appModel.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, second.getName(),
                ProgramEditorModel.Language.SYSC, "same source", 1, Set.of()));

        assertInstalledMark(panel, first, false, null);
        assertInstalledMark(panel, second, true,
                "Installiertes Modul: Scheduler");
        project.select(first);
        assertInstalledMark(panel, first, false, null);
        assertInstalledMark(panel, second, true,
                "Installiertes Modul: Scheduler");

        appModel.moduleReset(ProjectModel.Kind.SCHEDULER);
        assertInstalledMark(panel, second, false, null);
    }

    private static void assertInstalledMark(ProjectTreePanel panel,
            ProjectModel.Document document, boolean expected, String tooltip) {
        DefaultMutableTreeNode leaf = documentLeaf(panel, document);
        Component renderer = panel.getTree().getCellRenderer()
                .getTreeCellRendererComponent(panel.getTree(), leaf, false,
                        true, true, 0, false);
        JLabel label = (JLabel) renderer;
        assertEquals(SwingConstants.TRAILING,
                label.getHorizontalTextPosition(),
                "the icon must remain left of the document name");
        Icon icon = label.getIcon();
        Component defaultRenderer = new DefaultTreeCellRenderer()
                .getTreeCellRendererComponent(panel.getTree(), leaf, false,
                        true, true, 0, false);
        Icon defaultIcon = ((JLabel) defaultRenderer).getIcon();
        assertNotNull(icon);
        if (expected) {
            assertNotSame(defaultIcon, icon,
                    "the document icon must be replaced");
            assertTrue(hasGreenPixel(icon), "the replacement icon must be green");
        } else {
            assertSame(defaultIcon, icon,
                    "other documents must keep their standard icon");
        }
        assertEquals(tooltip, ((JComponent) renderer).getToolTipText());
        Accessible accessible = panel.getTree().getAccessibleContext()
                .getAccessibleChild(0);
        TreeNode[] path = leaf.getPath();
        for (int index = 1; index < path.length; index++) {
            assertNotNull(accessible, "missing accessible tree node");
            int childIndex = ((DefaultMutableTreeNode) path[index - 1])
                    .getIndex(path[index]);
            accessible = accessible.getAccessibleContext()
                    .getAccessibleChild(childIndex);
        }
        assertNotNull(accessible, "missing accessible document node");
        assertEquals(tooltip, accessible.getAccessibleContext()
                .getAccessibleDescription());
    }

    private static boolean hasGreenPixel(Icon icon) {
        BufferedImage image = new BufferedImage(icon.getIconWidth(),
                icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            icon.paintIcon(null, graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        int green = new Color(0x00, 0x88, 0x00).getRGB();
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                if (image.getRGB(x, y) == green) {
                    return true;
                }
            }
        }
        return false;
    }

    private static DefaultMutableTreeNode documentLeaf(
            ProjectTreePanel panel, ProjectModel.Document document) {
        DefaultMutableTreeNode root = root(panel);
        for (int category = 0; category < root.getChildCount(); category++) {
            DefaultMutableTreeNode node =
                    (DefaultMutableTreeNode) root.getChildAt(category);
            for (int child = 0; child < node.getChildCount(); child++) {
                DefaultMutableTreeNode leaf =
                        (DefaultMutableTreeNode) node.getChildAt(child);
                if (leaf.getUserObject() == document) {
                    return leaf;
                }
            }
        }
        throw new AssertionError("missing project document: " + document);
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
        return new AppModel(Locale.GERMAN, Theme.WORKBENCH,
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
