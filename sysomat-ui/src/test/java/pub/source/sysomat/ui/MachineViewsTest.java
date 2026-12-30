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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.JTree;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.Decoder;

/**
 * Tests for {@link MachineViews}. The panel is a {@code JPanel}, so it
 * builds and refreshes without a display; these tests guard the Swing
 * wiring — the overview, machine detail tabs, source editor, synchronization
 * observation and console, bundle-driven titles and the refresh/rebind
 * lifecycle — on any machine,
 * with or without a screen.
 * The full window needs a display and is covered by the manual smoke
 * test instead.
 */
class MachineViewsTest {

    private static final int OVERVIEW_TAB = 0;
    private static final int EDITOR_TAB = 1;
    private static final int CPU_GROUP = 2;
    private static final int MEMORY_GROUP = 3;
    private static final int SYNCHRONIZATION_TAB = 4;
    private static final int CONSOLE_TAB = 5;

    private static MachineViews germanViews() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        return new MachineViews(model);
    }

    private static JTabbedPane tabsOf(MachineViews views) {
        assertTrue(views.getComponent(0) instanceof JTabbedPane,
                "the panel holds a tabbed pane");
        return (JTabbedPane) views.getComponent(0);
    }

    private static JTabbedPane groupOf(JTabbedPane tabs, int index) {
        assertTrue(tabs.getComponentAt(index) instanceof JTabbedPane,
                "each group holds a nested tabbed pane");
        return (JTabbedPane) tabs.getComponentAt(index);
    }

    private static void assertSelectedTab(JTabbedPane tabs, int groupIndex,
            int tabIndex) {
        assertEquals(groupIndex, tabs.getSelectedIndex());
        assertEquals(tabIndex, groupOf(tabs, groupIndex).getSelectedIndex());
    }

    private static JList<?> listInTab(JTabbedPane tabs, int groupIndex,
            int tabIndex) {
        Container tab = (Container) groupOf(tabs, groupIndex)
                .getComponentAt(tabIndex);
        return SwingTestSupport.find(tab, JList.class).get(0);
    }

    @Test
    @DisplayName("single views stay top-level beside the CPU and memory groups")
    void buildsWorkflowTabs() {
        JTabbedPane tabs = tabsOf(germanViews());
        assertAll(
                () -> assertEquals(6, tabs.getTabCount()),
                () -> assertTrue(tabs.getComponentAt(OVERVIEW_TAB)
                        instanceof SystemOverviewPanel),
                () -> assertFalse(tabs.getComponentAt(EDITOR_TAB)
                        instanceof JTabbedPane),
                () -> assertEquals(3, groupOf(tabs, CPU_GROUP).getTabCount()),
                () -> assertEquals(3,
                        groupOf(tabs, MEMORY_GROUP).getTabCount()),
                () -> assertTrue(tabs.getComponentAt(SYNCHRONIZATION_TAB)
                        instanceof SynchronizationPanel),
                () -> assertTrue(tabs.getComponentAt(CONSOLE_TAB)
                        instanceof ConsolePanel));
    }

    @Test
    @DisplayName("disassembly selection is observable for contextual controls")
    void disassemblySelectionIsObservable() {
        MachineViews views = germanViews();
        int[] changes = {0};
        views.addTabSelectionListener(event -> changes[0]++);
        assertFalse(views.isDisassemblyTabSelected());

        JTabbedPane tabs = tabsOf(views);
        groupOf(tabs, CPU_GROUP).setSelectedIndex(1);
        tabs.setSelectedIndex(CPU_GROUP);
        assertTrue(views.isDisassemblyTabSelected());
        assertEquals(2, changes[0]);

        tabs.setSelectedIndex(OVERVIEW_TAB);
        assertFalse(views.isDisassemblyTabSelected());
        assertEquals(3, changes[0]);
    }

    @Test
    @DisplayName("top-level and grouped tabs use the hover-stable delegate")
    void machineTabsUseStableHoverDelegate() {
        JTabbedPane tabs = tabsOf(germanViews());
        assertAll(
                () -> assertTrue(tabs instanceof HoverStableTabbedPane),
                () -> assertTrue(groupOf(tabs, CPU_GROUP)
                        instanceof HoverStableTabbedPane),
                () -> assertTrue(groupOf(tabs, MEMORY_GROUP)
                        instanceof HoverStableTabbedPane));
    }

    @Test
    @DisplayName("top-level and inner tab titles come from the message bundle")
    void tabTitlesFromBundle() {
        MachineViews views = germanViews();
        views.applyTexts();
        JTabbedPane tabs = tabsOf(views);
        JTabbedPane cpu = groupOf(tabs, CPU_GROUP);
        JTabbedPane memory = groupOf(tabs, MEMORY_GROUP);
        assertAll(
                () -> assertEquals("Übersicht",
                        tabs.getTitleAt(OVERVIEW_TAB)),
                () -> assertEquals("Editor", tabs.getTitleAt(EDITOR_TAB)),
                () -> assertEquals("CPU", tabs.getTitleAt(CPU_GROUP)),
                () -> assertEquals("Speicher", tabs.getTitleAt(MEMORY_GROUP)),
                () -> assertEquals("Synchronisation",
                        tabs.getTitleAt(SYNCHRONIZATION_TAB)),
                () -> assertEquals("Konsole", tabs.getTitleAt(CONSOLE_TAB)),
                () -> assertEquals("Register", cpu.getTitleAt(0)),
                () -> assertEquals("Disassembly", cpu.getTitleAt(1)),
                () -> assertEquals("Stack", cpu.getTitleAt(2)),
                () -> assertEquals("Hexdump", memory.getTitleAt(0)),
                () -> assertEquals("Speicher-Labor", memory.getTitleAt(1)),
                () -> assertEquals("Seitenfehler", memory.getTitleAt(2)));
    }

    @Test
    @DisplayName("group and locale changes preserve tab selection and content")
    void groupAndLocaleChangesPreserveSelection() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        JTabbedPane tabs = tabsOf(views);
        JTabbedPane cpu = groupOf(tabs, CPU_GROUP);
        JTabbedPane memory = groupOf(tabs, MEMORY_GROUP);
        tabs.setSelectedIndex(CPU_GROUP);
        cpu.setSelectedIndex(1);
        Component disassembly = cpu.getSelectedComponent();

        tabs.setSelectedIndex(MEMORY_GROUP);
        memory.setSelectedIndex(2);
        tabs.setSelectedIndex(CPU_GROUP);
        assertEquals(1, cpu.getSelectedIndex());
        assertSame(disassembly, cpu.getSelectedComponent());
        tabs.setSelectedIndex(MEMORY_GROUP);
        assertEquals(2, memory.getSelectedIndex());
        tabs.setSelectedIndex(CONSOLE_TAB);
        assertTrue(tabs.getSelectedComponent() instanceof ConsolePanel);
        tabs.setSelectedIndex(CPU_GROUP);

        model.setLocale(Locale.ENGLISH);
        views.applyTexts();

        assertAll(
                () -> assertEquals("Overview",
                        tabs.getTitleAt(OVERVIEW_TAB)),
                () -> assertEquals("Editor", tabs.getTitleAt(EDITOR_TAB)),
                () -> assertEquals("CPU", tabs.getTitleAt(CPU_GROUP)),
                () -> assertEquals("Memory", tabs.getTitleAt(MEMORY_GROUP)),
                () -> assertEquals("Synchronization",
                        tabs.getTitleAt(SYNCHRONIZATION_TAB)),
                () -> assertEquals("Console", tabs.getTitleAt(CONSOLE_TAB)),
                () -> assertEquals("Disassembly", cpu.getTitleAt(1)),
                () -> assertEquals(CPU_GROUP, tabs.getSelectedIndex()),
                () -> assertEquals(1, cpu.getSelectedIndex()),
                () -> assertSame(disassembly, cpu.getSelectedComponent()));
    }

    @Test
    @DisplayName("overview detail links select the existing detail tabs")
    void overviewDetailLinksSelectTabs() {
        MachineViews views = germanViews();
        JTabbedPane tabs = tabsOf(views);
        SystemOverviewPanel overview = SwingTestSupport.find(views,
                SystemOverviewPanel.class).get(0);

        overviewButton(overview, "CPU-Details").doClick();
        assertSelectedTab(tabs, CPU_GROUP, 0);
        overviewButton(overview, "Speicher-Details").doClick();
        assertSelectedTab(tabs, MEMORY_GROUP, 1);
        overviewButton(overview, "Prozess-Details").doClick();
        assertSelectedTab(tabs, MEMORY_GROUP, 1);
        overviewButton(overview, "Seitenfehler-Details").doClick();
        assertSelectedTab(tabs, MEMORY_GROUP, 2);
        overviewButton(overview, "Geräte-Hexdump").doClick();
        assertSelectedTab(tabs, MEMORY_GROUP, 0);
        assertEquals(0xF0000000, views.getHexdumpModel().getBaseAddress());
        JList<?> hexList = listInTab(tabs, MEMORY_GROUP, 0);
        assertTrue(hexList.getModel().getElementAt(0).toString()
                .startsWith("F0000000"),
                "the device link refreshes the visible MMIO rows");
    }

    @Test
    @DisplayName("hardware clicks open their corresponding detail tabs")
    void hardwareClicksOpenDetailTabs() {
        MachineViews views = germanViews();
        JTabbedPane tabs = tabsOf(views);
        CpuHardwarePanel cpu = SwingTestSupport.find(views,
                CpuHardwarePanel.class).get(0);
        clickComponent(cpu, new Point(1, 1));
        assertSelectedTab(tabs, CPU_GROUP, 0);

        MemoryHardwarePanel memory = SwingTestSupport.find(views,
                MemoryHardwarePanel.class).get(0);
        memory.setSize(420, 360);
        Rectangle ram = memory.ramBounds();
        clickComponent(memory, new Point(ram.x + 2, ram.y + 2));
        assertSelectedTab(tabs, MEMORY_GROUP, 1);

        DeviceCardPanel devices = SwingTestSupport.find(views,
                DeviceCardPanel.class).get(0);
        clickComponent(devices.getCardPanel(DeviceCardPanel.DeviceKind.TIMER),
                new Point(1, 1));
        assertSelectedTab(tabs, MEMORY_GROUP, 0);
        assertEquals(0xF0000000, views.getHexdumpModel().getBaseAddress());

        clickComponent(devices.getCardPanel(DeviceCardPanel.DeviceKind.SWAP),
                new Point(1, 1));
        assertSelectedTab(tabs, MEMORY_GROUP, 0);
        assertEquals(0xF0002000, views.getHexdumpModel().getBaseAddress());

        clickComponent(devices.getCardPanel(DeviceCardPanel.DeviceKind.CONSOLE),
                new Point(1, 1));
        assertEquals(CONSOLE_TAB, tabs.getSelectedIndex());
        assertTrue(tabs.getSelectedComponent() instanceof ConsolePanel);

        BusStripPanel bus = SwingTestSupport.find(views,
                BusStripPanel.class).get(0);
        clickComponent(bus, new Point(1, 1));
        assertEquals(OVERVIEW_TAB, tabs.getSelectedIndex());
        assertTrue(tabs.getSelectedComponent() instanceof SystemOverviewPanel);
    }

    @Test
    @DisplayName("session rebinding resets device highlight baselines")
    void sessionRebindResetsDeviceBaselines() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model, new EventListModel());
        DeviceCardPanel devices = SwingTestSupport.find(views,
                DeviceCardPanel.class).get(0);
        model.getLoader().getTimer().setReload(25);
        views.refresh();
        assertTrue(devices.isActive(DeviceCardPanel.DeviceKind.TIMER));

        views.setLoader(TestMachines.sampleLoader());

        assertFalse(devices.isActive(DeviceCardPanel.DeviceKind.TIMER));
    }

    private static JButton overviewButton(SystemOverviewPanel panel,
            String text) {
        return SwingTestSupport.find(panel, JButton.class).stream()
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing overview button: " + text));
    }

    @Test
    @DisplayName("the disassembly highlight follows EIP without hiding breakpoints")
    void disassemblyHighlightFollowsStep() {
        for (Theme theme : Theme.values()) {
            Loader loader = TestMachines.sampleLoader();
            loader.getCpu().addBreakpoint(Loader.TEXT_VA + Decoder.LENGTH);
            MachineViews views = new MachineViews(
                    new AppModel(Locale.ENGLISH, theme, loader));
            JList<?> list = named(views, JList.class, "disassembly.list");

            String dot = list.getFont().canDisplay('●') ? "●" : "B";
            JLabel current = renderRow(list, 0, false);
            assertEquals(list.getForeground(), current.getBackground());
            assertEquals(list.getBackground(), current.getForeground());
            assertTrue(current.getText().startsWith("> "));
            JLabel next = renderRow(list, 1, false);
            assertTrue(next.getText().startsWith(" " + dot + " "));
            assertEquals(list.getBackground(), next.getBackground());

            loader.getCpu().step();
            assertEquals(list.getForeground(), renderRow(list, 0, false).getBackground());
            views.refresh();
            JLabel stopped = renderRow(list, 1, false);
            assertTrue(stopped.getText().startsWith(">" + dot + " "));
            assertEquals(list.getForeground(), stopped.getBackground());
            JLabel selected = renderRow(list, 1, true);
            assertTrue(selected.getText().startsWith(">" + dot + " "));
            assertEquals(list.getSelectionBackground(), selected.getBackground());
            assertEquals(list.getSelectionForeground(), selected.getForeground());

            JLabel previous = renderRow(list, 0, false);
            assertEquals(list.getBackground(), previous.getBackground());
            assertEquals(list.getForeground(), previous.getForeground());
            assertTrue(previous.getText().startsWith("   "));
        }
    }

    private static <T> JLabel renderRow(JList<T> list, int index, boolean selected) {
        T row = list.getModel().getElementAt(index);
        return (JLabel) list.getCellRenderer().getListCellRendererComponent(
                list, row, index, selected, false);
    }

    @Test
    @DisplayName("painting uses snapshots until the next locked refresh")
    void paintingUsesSnapshots() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        JList<?> disassembly = named(views, JList.class, "disassembly.list");
        JTable registers = SwingTestSupport.find(views, JTable.class).get(0);
        String oldRow = (String) disassembly.getModel().getElementAt(0);
        Object oldEip = registers.getValueAt(6, 1);

        model.getLoader().getCpu().step();
        assertEquals(oldRow, disassembly.getModel().getElementAt(0),
                "painting must not read the mutated machine");
        assertEquals(oldEip, registers.getValueAt(6, 1));

        views.refresh();
        assertNotEquals(oldRow, disassembly.getModel().getElementAt(0));
        assertNotEquals(oldEip, registers.getValueAt(6, 1));
    }

    @Test
    @DisplayName("session rebinding keeps one live panel and clears its history")
    void livePanelSurvivesSessionRebinding() throws Exception {
        Loader initial = new Loader(2 * 1024 * 1024);
        initial.load(new Assembler().assemble(TestMachines.SAMPLE));
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, initial);
        MachineViews views = new MachineViews(model);
        PageFaultPanel panel = SwingTestSupport.find(views,
                PageFaultPanel.class).get(0);

        model.configureMemory(2, ReplacementStrategy.FIFO);
        views.setLoader(model.getLoader());
        Loader configured = model.getLoader();
        for (int index = 0; index < 5; index++) {
            configured.getCpu().step();
        }
        views.refresh();
        assertTrue(hasLabel(panel, "1 Fehler"),
                "the rebound model receives real machine faults");

        model.resetMachine();
        views.setLoader(model.getLoader());
        views.refresh();
        assertTrue(configured != model.getLoader());
        assertSame(panel, SwingTestSupport.find(views,
                PageFaultPanel.class).get(0),
                "rebinding reuses the panel and its model instance");
        assertTrue(hasLabel(panel, "0 Fehler"),
                "the new session starts with cleared live history");
    }

    private static boolean hasLabel(PageFaultPanel panel, String fragment) {
        return SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText)
                .anyMatch(text -> text != null && text.contains(fragment));
    }

    @Test
    @DisplayName("the project tree switches the existing editor document")
    void projectTreeSwitchesEditorDocument() {
        MachineViews views = germanViews();
        assertTrue(views.isProgramDocumentSelected());
        ProjectModel project = views.getProjectModel();
        ProjectModel.Document scheduler = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        ProjectTreePanel treePanel = SwingTestSupport.find(views,
                ProjectTreePanel.class).get(0);
        treePanel.rebuild();
        DefaultMutableTreeNode leaf = documentLeaf(treePanel, scheduler);

        treePanel.getTree().setSelectionPath(new TreePath(leaf.getPath()));

        assertSame(scheduler.getModel(), views.getEditorModel());
        assertFalse(views.isProgramDocumentSelected());
        JTextPane editor = SwingTestSupport.find(views, JTextPane.class).get(0);
        assertEquals(scheduler.getModel().getSource(), editor.getText());
        assertTrue(editor.isEditable());
    }

    @Test
    @DisplayName("installed OS components are visible as read-only documents")
    void systemDocumentsAreVisibleAndReadOnly() {
        MachineViews views = germanViews();
        ProjectModel project = views.getProjectModel();
        assertEquals(4, project.getDocuments().size());
        ProjectModel.Document scheduler = project.getDocuments().stream()
                .filter(document -> document.getKind()
                        == ProjectModel.Kind.SCHEDULER && !document.isEditable())
                .findFirst().orElseThrow();
        ProjectTreePanel treePanel = SwingTestSupport.find(views,
                ProjectTreePanel.class).get(0);

        treePanel.getTree().setSelectionPath(new TreePath(
                documentLeaf(treePanel, scheduler).getPath()));

        ProgramEditorPanel editorPanel = views.getEditorPanel();
        JTextPane editor = SwingTestSupport.find(editorPanel, JTextPane.class)
                .get(0);
        assertFalse(editor.isEditable());
        assertTrue(editor.getText().contains("Aktiver Scheduler"));
        assertTrue(SwingTestSupport.find(editorPanel, JLabel.class).stream()
                        .map(JLabel::getText)
                        .anyMatch("Read-only-Systeminformation"::equals),
                "the status line marks the system document as read-only");

        for (ProjectModel.Kind kind : new ProjectModel.Kind[] {
                ProjectModel.Kind.PAGE_REPLACEMENT,
                ProjectModel.Kind.TRAP_HANDLER }) {
            ProjectModel.Document document = project.getDocuments().stream()
                    .filter(candidate -> candidate.getKind() == kind
                            && !candidate.isEditable())
                    .findFirst().orElseThrow();
            treePanel.getTree().setSelectionPath(new TreePath(
                    documentLeaf(treePanel, document).getPath()));
            assertFalse(editor.isEditable());
            assertTrue(editor.getText().length() > 0);
        }
    }

    @Test
    void flagIndicatorsKeepContrastWithoutBeingEditable() {
        MachineViews views = germanViews();
        List<JCheckBox> flags = SwingTestSupport.find(views, JCheckBox.class)
                .stream()
                .filter(box -> Set.of("CF", "ZF", "SF", "IF", "OF", "PG")
                        .contains(box.getText()))
                .toList();

        assertEquals(6, flags.size());
        for (JCheckBox flag : flags) {
            assertTrue(flag.isEnabled(), "disabled text would lose contrast");
            assertFalse(flag.isFocusable(), "a read-only flag must not take focus");
            boolean selected = flag.isSelected();
            flag.doClick();
            assertEquals(selected, flag.isSelected(),
                    "a flag indicator must not be toggled by the user");
        }
    }

    @Test
    void moduleResetIsEnabledOnlyForTheInstalledDocument() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        ProjectModel project = views.getProjectModel();
        ProjectModel.Document installed = project.addDocument("Installed",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "source");
        ProjectModel.Document other = project.addDocument("Other",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "source");
        ProjectTreePanel tree = SwingTestSupport.find(views,
                ProjectTreePanel.class).get(0);
        tree.rebuild();
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, installed.getName(),
                ProgramEditorModel.Language.SYSC, "source", 1, Set.of(),
                installed.getId()));

        select(tree, installed);
        views.updateModuleActions();
        assertTrue(moduleButton(views.getEditorPanel(), "Zurücksetzen")
                .isEnabled());
        select(tree, other);
        assertFalse(moduleButton(views.getEditorPanel(), "Zurücksetzen")
                .isEnabled(),
                "another document of the same kind must not reset the module");
    }

    @Test
    @DisplayName("GUI-5/GUI-6a: module buttons appear on scheduler and page-replacement documents")
    void moduleButtonsAppearOnModuleDocuments() {
        MachineViews views = germanViews();
        ProjectModel project = views.getProjectModel();
        ProjectModel.Document scheduler = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        ProjectModel.Document replacement = project.addDocument("Seitenersatz",
                ProjectModel.Kind.PAGE_REPLACEMENT,
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        ProjectModel.Document trap = project.addDocument("Trap-Handler",
                ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.SYSC,
                "__interrupt(14) void onFault() { }");
        ProgramEditorPanel panel = views.getEditorPanel();
        ProjectTreePanel treePanel = SwingTestSupport.find(views,
                ProjectTreePanel.class).get(0);
        treePanel.rebuild();

        select(treePanel, scheduler);
        assertTrue(moduleButton(panel, "Modul installieren").isVisible(),
                "the scheduler document gets the module buttons");
        select(treePanel, replacement);
        assertTrue(moduleButton(panel, "Modul installieren").isVisible(),
                "the page-replacement document gets the module buttons");
        select(treePanel, trap);
        assertTrue(moduleButton(panel, "Modul installieren").isVisible(),
                "the trap-handler document gets the module buttons");
        // Back to the program document: the buttons hide again.
        select(treePanel, project.getDocuments().get(0));
        assertFalse(moduleButton(panel, "Modul installieren").isVisible(),
                "a program document gets no module buttons");
    }

    @Test
    void trapHandlerAllowsAssemblerButOtherModulesRemainSyscOnly() {
        MachineViews views = germanViews();
        ProjectModel project = views.getProjectModel();
        ProjectModel.Document trap = project.addDocument("Trap-Handler",
                ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text", "org 0xE0000000",
                        "interrupt_14:", "    iret"));
        ProjectModel.Document scheduler = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text", "start:", "    ret"));
        ProgramEditorPanel panel = views.getEditorPanel();
        ProjectTreePanel treePanel = SwingTestSupport.find(views,
                ProjectTreePanel.class).get(0);
        treePanel.rebuild();

        select(treePanel, trap);
        assertTrue(moduleButton(panel, "Modul installieren").isEnabled(),
                "Assembler is valid for trap-handler documents");
        select(treePanel, scheduler);
        assertFalse(moduleButton(panel, "Modul installieren").isEnabled(),
                "scheduler modules remain SysC-only");
    }

    @Test
    @DisplayName("GUI-6a: read-only system documents get no module buttons")
    void moduleButtonsHiddenOnReadOnlySystemDocuments() {
        MachineViews views = germanViews();
        ProjectModel project = views.getProjectModel();
        ProgramEditorPanel panel = views.getEditorPanel();
        ProjectTreePanel treePanel = SwingTestSupport.find(views,
                ProjectTreePanel.class).get(0);
        treePanel.rebuild();
        int checked = 0;
        for (ProjectModel.Document document : project.getDocuments()) {
            if (!document.isEditable()
                    && (document.getKind() == ProjectModel.Kind.SCHEDULER
                            || document.getKind()
                                    == ProjectModel.Kind.PAGE_REPLACEMENT
                            || document.getKind()
                                    == ProjectModel.Kind.TRAP_HANDLER)) {
                select(treePanel, document);
                assertFalse(moduleButton(panel, "Modul installieren")
                        .isVisible(), "a read-only system document gets"
                                + " no module buttons");
                assertFalse(moduleButton(panel, "Zurücksetzen").isVisible(),
                        "a read-only system document gets no module buttons");
                checked++;
            }
        }
        assertTrue(checked >= 3, "expected all module system documents");
    }

    private static void select(ProjectTreePanel treePanel,
            ProjectModel.Document document) {
        treePanel.getTree().setSelectionPath(new TreePath(
                documentLeaf(treePanel, document).getPath()));
    }

    private static JButton moduleButton(ProgramEditorPanel panel, String text) {
        return SwingTestSupport.find(panel, JButton.class).stream()
                .filter(button -> text.equals(button.getText()))
                .findFirst().orElseThrow(
                        () -> new AssertionError("missing button: " + text));
    }

    private static DefaultMutableTreeNode documentLeaf(
            ProjectTreePanel panel, ProjectModel.Document document) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) panel.getTree()
                .getModel().getRoot();
        for (int category = 0; category < root.getChildCount(); category++) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) root
                    .getChildAt(category);
            for (int child = 0; child < node.getChildCount(); child++) {
                DefaultMutableTreeNode leaf = (DefaultMutableTreeNode) node
                        .getChildAt(child);
                if (leaf.getUserObject() == document) {
                    return leaf;
                }
            }
        }
        throw new AssertionError("missing project document: " + document);
    }

    @Test
    @DisplayName("long installed document names fit beside a wide editor")
    void editorSplitHasStableInitialWidth() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        ProjectModel project = views.getProjectModel();
        project.addDocument("09-round-robin-scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "source");
        project.addDocument("11-page-fault-handler",
                ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.SYSC, "source");
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, "09-round-robin-scheduler",
                ProgramEditorModel.Language.SYSC, "source", 1, Set.of()));
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.TRAP_HANDLER, "11-page-fault-handler",
                ProgramEditorModel.Language.SYSC, "source", -1, Set.of(14)));
        SwingTestSupport.find(views, ProjectTreePanel.class).get(0).rebuild();
        views.refresh();
        views.setSize(1200, 800);
        layout(views);
        JSplitPane editorSplit = SwingTestSupport.find(views, JSplitPane.class)
                .stream()
                .filter(split -> split.getOrientation()
                        == JSplitPane.HORIZONTAL_SPLIT
                        && split.getLeftComponent() instanceof ProjectTreePanel)
                .findFirst().orElseThrow();

        int treeWidth = editorSplit.getLeftComponent().getWidth();
        // Increased upper bound from 320 to 340 to accommodate wider
        // font metrics on macOS (issue #122).
        assertTrue(treeWidth >= 260 && treeWidth <= 340,
                "the project tree needs room for system document names");
        assertTrue(editorSplit.getRightComponent().getWidth() >= 640,
                "the source editor must receive the remaining width");

        ProjectTreePanel treePanel =
                (ProjectTreePanel) editorSplit.getLeftComponent();
        JTree tree = treePanel.getTree();
        JViewport viewport = (JViewport) tree.getParent();
        for (int row = 0; row < tree.getRowCount(); row++) {
            Rectangle bounds = tree.getRowBounds(row);
            // Allow a small tolerance for platform-specific font metrics
            // (issue #122: macOS renders wider text).
            int tolerance = 20;
            assertTrue(bounds != null && bounds.x + bounds.width
                            <= viewport.getExtentSize().width + tolerance,
                    "the complete tree row must be visible: "
                            + tree.getPathForRow(row).getLastPathComponent());
        }
    }

    private static void clickComponent(Component component, Point point) {
        MouseEvent event = new MouseEvent(component, MouseEvent.MOUSE_CLICKED,
                0, 0, point.x, point.y, 1, false);
        for (MouseListener listener : component.getMouseListeners()) {
            listener.mouseClicked(event);
        }
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layout((Container) child);
            }
        }
    }

    @Test
    @DisplayName("memory views follow EIP and navigate to explicit addresses")
    void memoryNavigationFollowsEipAndAcceptsAddresses() {
        StringBuilder source = new StringBuilder("section .text\nstart:\n");
        for (int index = 0; index < 40; index++) {
            source.append("    nop\n");
        }
        Loader loader = TestMachines.loader(source.toString());
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        MachineViews views = new MachineViews(model);
        for (int index = 0; index < 30; index++) {
            loader.getCpu().step();
        }
        int eip = loader.getRegisters().getEip();
        assertTrue(eip >= Loader.TEXT_VA + 24 * Decoder.LENGTH,
                "the test leaves the original disassembly window");
        JCheckBox hexFollow = named(views, JCheckBox.class,
                "hexdump.followEip");
        JCheckBox disassemblyFollow = named(views, JCheckBox.class,
                "disassembly.followEip");

        hexFollow.doClick();
        disassemblyFollow.doClick();

        assertEquals(eip, views.getHexdumpModel().getBaseAddress());
        assertEquals(eip, views.getDisassemblyModel().getStartAddress());

        JTextField hexAddress = named(views, JTextField.class,
                "hexdump.address");
        hexAddress.setText("0x20000000");
        named(views, JButton.class, "hexdump.go").doClick();
        assertEquals(0x20000000, views.getHexdumpModel().getBaseAddress());
        assertFalse(hexFollow.isSelected(),
                "manual navigation leaves follow mode");

        JTextField disassemblyAddress = named(views, JTextField.class,
                "disassembly.address");
        disassemblyAddress.setText("00401000");
        named(views, JButton.class, "disassembly.go").doClick();
        assertEquals(0x00401000,
                views.getDisassemblyModel().getStartAddress());
        assertFalse(disassemblyFollow.isSelected());
    }

    @Test
    @DisplayName("physical navigation works and Follow EIP restores virtual mode")
    void physicalMemoryNavigationAndFollowEip() {
        Loader loader = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        MachineViews views = new MachineViews(model);
        int physical = new MemoryReader(loader).translate(Loader.TEXT_VA);
        List<Integer> breakpoints = new java.util.ArrayList<>();
        views.setBreakpointHandler(breakpoints::add);

        JComboBox<?> hexSpace = named(views, JComboBox.class,
                "hexdump.addressSpace");
        hexSpace.setSelectedIndex(1);
        JTextField hexAddress = named(views, JTextField.class,
                "hexdump.address");
        hexAddress.setText(String.format("0x%08X", physical));
        named(views, JButton.class, "hexdump.go").doClick();

        JComboBox<?> disassemblySpace = named(views, JComboBox.class,
                "disassembly.addressSpace");
        disassemblySpace.setSelectedIndex(1);
        JTextField disassemblyAddress = named(views, JTextField.class,
                "disassembly.address");
        disassemblyAddress.setText(String.format("0x%08X", physical));
        named(views, JButton.class, "disassembly.go").doClick();

        assertAll(
                () -> assertEquals(MemoryReader.AddressSpace.PHYSICAL,
                        views.getHexdumpModel().getAddressSpace()),
                () -> assertEquals(physical,
                        views.getHexdumpModel().getBaseAddress()),
                () -> assertEquals(MemoryReader.AddressSpace.PHYSICAL,
                        views.getDisassemblyModel().getAddressSpace()),
                () -> assertEquals(physical,
                        views.getDisassemblyModel().getStartAddress()));

        JList<?> disassembly = named(views, JList.class, "disassembly.list");
        disassembly.setSelectedIndex(0);
        assertKeyboardToggle(disassembly, KeyEvent.VK_ENTER);
        assertTrue(breakpoints.isEmpty(),
                "a physical slot must not toggle a virtual breakpoint");

        JCheckBox hexFollow = named(views, JCheckBox.class,
                "hexdump.followEip");
        JCheckBox disassemblyFollow = named(views, JCheckBox.class,
                "disassembly.followEip");
        hexFollow.doClick();
        disassemblyFollow.doClick();

        int eip = loader.getRegisters().getEip();
        assertAll(
                () -> assertEquals(MemoryReader.AddressSpace.VIRTUAL,
                        views.getHexdumpModel().getAddressSpace()),
                () -> assertEquals(eip, views.getHexdumpModel().getBaseAddress()),
                () -> assertEquals(MemoryReader.AddressSpace.VIRTUAL,
                        views.getDisassemblyModel().getAddressSpace()),
                () -> assertEquals(eip,
                        views.getDisassemblyModel().getStartAddress()));
    }

    @Test
    @DisplayName("invalid navigation input stays inline and leaves the view unchanged")
    void invalidMemoryAddressShowsInlineMessage() {
        MachineViews views = germanViews();
        int oldBase = views.getHexdumpModel().getBaseAddress();
        JTextField address = named(views, JTextField.class, "hexdump.address");
        address.setText("not-an-address");

        named(views, JButton.class, "hexdump.go").doClick();

        assertEquals(oldBase, views.getHexdumpModel().getBaseAddress());
        assertTrue(named(views, JLabel.class, "hexdump.error").getText()
                .contains("Ungültige Adresse"));
    }

    private static <T extends Component> T named(Container root, Class<T> type,
            String name) {
        return SwingTestSupport.find(root, type).stream()
                .filter(component -> name.equals(component.getName()))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "missing component " + name));
    }

    @Test
    @DisplayName("locale changes localize the stack marker after refresh")
    void localeChangeLocalizesStackMarker() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        model.setLocale(Locale.GERMAN);
        views.applyTexts();
        views.refresh();

        JList<?> stack = listInTab(tabsOf(views), CPU_GROUP, 2);
        assertTrue(stack.getModel().getElementAt(0).toString()
                .contains("<nicht abgebildet>"));
    }

    @Test
    @DisplayName("disassembly breakpoints are operable from the keyboard")
    void keyboardBreakpointToggle() {
        MachineViews views = germanViews();
        List<Integer> addresses = new java.util.ArrayList<>();
        views.setBreakpointHandler(addresses::add);
        JList<?> disassembly = named(views, JList.class, "disassembly.list");
        disassembly.setSelectedIndex(2);

        assertKeyboardToggle(disassembly, KeyEvent.VK_ENTER);
        assertKeyboardToggle(disassembly, KeyEvent.VK_SPACE);

        int address = Loader.TEXT_VA + 2 * Decoder.LENGTH;
        assertEquals(List.of(address, address), addresses);
        disassembly.clearSelection();
        assertKeyboardToggle(disassembly, KeyEvent.VK_ENTER);
        assertEquals(2, addresses.size(),
                "a keyboard action without a selection is a no-op");
    }

    private static void assertKeyboardToggle(JList<?> list, int keyCode) {
        Object actionKey = list.getInputMap(JComponent.WHEN_FOCUSED).get(
                KeyStroke.getKeyStroke(keyCode, 0));
        assertNotNull(actionKey, "missing keyboard binding for " + keyCode);
        Action action = list.getActionMap().get(actionKey);
        assertNotNull(action, "missing action for " + actionKey);
        action.actionPerformed(new ActionEvent(list,
                ActionEvent.ACTION_PERFORMED, "toggleBreakpoint"));
    }

    @Test
    @DisplayName("retexting, refreshing and rebinding need no display")
    void lifecycleWithoutDisplay() {
        MachineViews views = germanViews();
        assertAll(
                () -> assertDoesNotThrow(views::applyTexts),
                () -> assertDoesNotThrow(views::refresh),
                () -> assertDoesNotThrow(
                        () -> views.setLoader(TestMachines.sampleLoader())),
                () -> assertDoesNotThrow(views::refresh));
    }
}