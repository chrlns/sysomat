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

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import javax.swing.AbstractAction;
import javax.swing.AbstractListModel;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.event.ChangeListener;
import javax.swing.table.AbstractTableModel;

import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.Decoder;
import pub.source.sysomat.machine.cpu.RegisterId;

/**
 * The machine views of tasks T7.2, T7.3, T8.1, T8.2, T8.3 and GUI
 * phases 1, 2, 3, 3a and 4: a tabbed panel with a read-only system overview,
 * the register and flags table, a virtualised hexdump, the disassembly with
 * the running instruction and breakpoints marked, the stack, the page-table/TLB
 * memory laboratory, live page-fault statistics, synchronization observation,
 * the project source editor, and the read-only console output.
 *
 * <p>Machine reads are confined to {@link #refresh()}, which the main
 * window calls under the controller's read lock after construction and
 * during session rebinding. Swing models serve the resulting immutable
 * row snapshots, so painting never reads registers, page tables or memory
 * concurrently with a run batch.
 * Unchanged snapshots fire no list/table events. Clicked or
 * keyboard-selected disassembly rows toggle breakpoints through the registered
 * handler.</p>
 */
public final class MachineViews extends JPanel {

    private static final long serialVersionUID = 1L;

    /** Rows of the hexdump shown by default (one 4 KiB page plus slack). */
    static final int DEFAULT_HEX_ROWS = 512;
    /** Instruction slots of the disassembly shown by default. */
    static final int DEFAULT_DISASM_COUNT = 24;
    /** Dwords of the stack shown by default. */
    static final int DEFAULT_STACK_ENTRIES = 16;
    /** Initial width of the project tree beside the source editor. */
    private static final int EDITOR_TREE_WIDTH = 280;

    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_EDITOR = 1;
    private static final int GROUP_CPU = 2;
    private static final int GROUP_MEMORY = 3;
    private static final int TAB_SYNCHRONIZATION = 4;
    private static final int TAB_CONSOLE = 5;

    private static final int CPU_REGISTER = 0;
    private static final int CPU_DISASSEMBLY = 1;
    private static final int CPU_STACK = 2;

    private static final int MEMORY_HEXDUMP = 0;
    private static final int MEMORY_LAB = 1;
    private static final int MEMORY_PAGE_FAULT = 2;

    private static final RegisterId[] REGISTERS = {
            RegisterId.EAX, RegisterId.EBX, RegisterId.ECX, RegisterId.EDX,
            RegisterId.EBP, RegisterId.ESP, RegisterId.EIP,
            RegisterId.EFLAGS, RegisterId.CR0, RegisterId.CR2,
            RegisterId.CR3, RegisterId.IDTR, RegisterId.KSP,
            RegisterId.CPL};

    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 12);

    /** The application model supplying the machine, loader and messages. */
    private final AppModel model;
    /** Shared event model supplying data-bus statistics, or {@code null}. */
    private final EventListModel eventModel;

    /** Action invoked with the instruction address when a disassembly
     *  row is clicked; defaults to a no-op. */
    private IntConsumer breakpointHandler = address -> { };

    /** Wrapper for internal refresh() calls; defaults to direct refresh.
     *  MainWindow sets this to run under the controller read lock
     *  (issue #159: machine reads must not race run batches). */
    private Runnable refreshWrapper = this::refresh;

    /** Shared recipient for physical keyboard and touch input. */
    private BiConsumer<Integer, Integer> keyboardInputHandler =
            (keyCode, character) -> { };

    /** Register and flag snapshot model behind the register tab. */
    private CpuView cpu;
    /** Model behind the virtualised hexdump tab. */
    private HexdumpModel hexdump;
    /** Address navigation controls of the hexdump tab. */
    private AddressNavigation hexNavigation;
    /** Model behind the disassembly tab with breakpoints and the
     *  running instruction marked. */
    private DisassemblyModel disasm;
    /** Address navigation controls of the disassembly tab. */
    private AddressNavigation disasmNavigation;
    /** Model behind the stack tab. */
    private StackModel stack;
    /** Model of the page-table/TLB memory laboratory tab. */
    private MemoryLabModel memoryLab;
    /** Panel of the memory laboratory tab. */
    private MemoryLabPanel memoryPanel;
    /** Locked edit/flush handler forwarded to the memory laboratory and
     *  page-fault panels; {@code null} for read-only access. */
    private MemoryLabPanel.ActionHandler memoryLabActionHandler;
    /** Model of the live page-fault statistics tab. */
    private PageFaultStatsModel pageFaultModel;
    /** Panel of the page-fault statistics tab. */
    private PageFaultPanel pageFaultPanel;
    /** Headless model of the synchronization observation tab. */
    private SynchronizationModel synchronizationModel;
    /** Panel of the synchronization observation tab. */
    private SynchronizationPanel synchronizationPanel;
    /** Headless model of the console output tab. */
    private ConsoleModel consoleModel;
    /** Panel of the console output tab. */
    private ConsolePanel consolePanel;
    /** Headless model of the read-only system overview. */
    private SystemOverviewModel overviewModel;
    /** Panel of the read-only system overview start page. */
    private SystemOverviewPanel overviewPanel;
    /** Headless project model of the GUI-4 editor documents. */
    private final ProjectModel projectModel;
    /** Read-only document of the currently installed scheduler. */
    private ProjectModel.Document systemScheduler;
    /** Read-only document of the currently installed page replacement. */
    private ProjectModel.Document systemPageReplacement;
    /** Read-only document of the currently installed trap handlers. */
    private ProjectModel.Document systemTrapHandlers;
    /** Panel of the GUI-4 project tree. */
    private ProjectTreePanel projectTreePanel;
    /** Panel of the Assembler/SysC source editor. */
    private ProgramEditorPanel editorPanel;

    /** Top-level tabs for the workflow views and the CPU and memory groups. */
    private JTabbedPane tabs;
    /** Table showing the registers in hex and decimal. */
    private JTable registerTable;
    /** Table model serving the register values captured by
     *  {@link #refresh()}. */
    private RegisterTableModel registerModel;
    /** List model publishing the hexdump rows. */
    private RowListModel hexModel;
    /** List model publishing the disassembly rows. */
    private RowListModel disasmModel;
    /** List model publishing the stack rows. */
    private RowListModel stackModel;
    /** List component of the hexdump tab. */
    private JList<String> hexList;
    /** List component of the disassembly tab; row clicks toggle
     *  breakpoints through the registered handler. */
    private JList<String> disasmList;
    /** List component of the stack tab. */
    private JList<String> stackList;
    /** Scroll panes framing the CRT machine-state lists and register table. */
    private final List<JScrollPane> crtScrollPanes = new ArrayList<>();
    /** CRT label naming the flag check boxes below the register table. */
    private CrtLabel flagsLabel;
    /** Read-only check box mirroring the carry flag (CF). */
    private final JCheckBox cfBox = new FlagCheckBox("CF");
    /** Read-only check box mirroring the zero flag (ZF). */
    private final JCheckBox zfBox = new FlagCheckBox("ZF");
    /** Read-only check box mirroring the sign flag (SF). */
    private final JCheckBox sfBox = new FlagCheckBox("SF");
    /** Read-only check box mirroring the interrupt-enable flag (IF). */
    private final JCheckBox ifBox = new FlagCheckBox("IF");
    /** Read-only check box mirroring the overflow flag (OF). */
    private final JCheckBox ofBox = new FlagCheckBox("OF");
    /** Read-only check box mirroring the paging-enabled flag (CR0.PG). */
    private final JCheckBox pgBox = new FlagCheckBox("PG");

    /** A flag indicator that keeps normal foreground contrast but cannot be edited. */
    private static final class FlagCheckBox extends JCheckBox {
        private static final long serialVersionUID = 1L;

        FlagCheckBox(String text) {
            super(text);
            setFocusable(false);
            setRequestFocusEnabled(false);
        }

        @Override
        public void doClick() {
            // The checkbox is a read-only indicator, not an input control.
        }
    }

    /**
     * Creates the tabbed machine views and builds all tab models and
     * components for the machine of the given application model.
     *
     * @param model the application model supplying the machine and the
     *        messages, not {@code null}
     */
    public MachineViews(AppModel model) {
        this(model, null);
    }

    /**
     * Creates the tabbed machine views with a shared event model.
     *
     * @param model the application model supplying the machine and messages
     * @param eventModel shared event model, or {@code null} for zeroed bus data
     */
    public MachineViews(AppModel model, EventListModel eventModel) {
        this.model = model;
        this.eventModel = eventModel;
        projectModel = model.getProjectModel();
        createSystemDocuments(model.getLoader());
        setLayout(new BorderLayout());
        createModels(model.getLoader());
        buildTabs();
        applyTexts();
        refresh();
        applyCrtTheme();
    }

    /**
     * Sets the wrapper used for all internal {@link #refresh()} calls.
     * The main window installs a wrapper that runs under the controller
     * read lock so machine reads never race run batches (issue #159).
     *
     * @param wrapper the refresh wrapper, or {@code null} to restore the
     *        default direct refresh
     */
    public void setRefreshWrapper(Runnable wrapper) {
        this.refreshWrapper = wrapper != null ? wrapper : this::refresh;
    }

    /**
     * Sets the action invoked when a disassembly row is clicked.
     *
     * @param handler receives the instruction address, not {@code null}
     */
    public void setBreakpointHandler(IntConsumer handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        breakpointHandler = handler;
    }

    /** Adds a listener for top-level and CPU-tab selection changes. */
    void addTabSelectionListener(ChangeListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        tabs.addChangeListener(listener);
        groupAt(GROUP_CPU).addChangeListener(listener);
    }

    /** Returns whether the disassembly tab is currently selected. */
    boolean isDisassemblyTabSelected() {
        return tabs.getSelectedIndex() == GROUP_CPU
                && groupAt(GROUP_CPU).getSelectedIndex() == CPU_DISASSEMBLY;
    }

    /**
     * Sets the shared recipient for physical keyboard and touch input.
     *
     * @param handler receives key code and character, not {@code null}
     */
    public void setKeyboardInputHandler(
            BiConsumer<Integer, Integer> handler) {
        if (handler == null) {
            throw new IllegalArgumentException(
                    "keyboard handler must not be null");
        }
        keyboardInputHandler = handler;
        if (consolePanel != null) {
            consolePanel.setKeyboardInputHandler(handler);
        }
    }

    /**
     * Sets the locked machine mutations used by the memory laboratory.
     *
     * @param handler the edit/flush handler, or {@code null} for read-only
     */
    void setMemoryLabActionHandler(MemoryLabPanel.ActionHandler handler) {
        memoryLabActionHandler = handler;
        if (memoryPanel != null) {
            memoryPanel.setActionHandler(handler);
        }
    }

    private void createModels(Loader loader) {
        if (overviewModel == null) {
            overviewModel = new SystemOverviewModel(loader);
        } else {
            overviewModel.setLoader(loader);
        }
        cpu = new CpuView(loader);
        hexdump = new HexdumpModel(loader);
        hexdump.setBaseAddress(Loader.TEXT_VA);
        hexdump.setRowCount(DEFAULT_HEX_ROWS);
        disasm = new DisassemblyModel(loader);
        disasm.setStartAddress(Loader.TEXT_VA);
        disasm.setCount(DEFAULT_DISASM_COUNT);
        if (hexNavigation == null) {
            hexNavigation = new AddressNavigation("hexdump",
                    (address, space) -> hexdump.setBaseAddress(address, space));
            disasmNavigation = new AddressNavigation("disassembly",
                    (address, space) -> disasm.setStartAddress(address, space));
        }
        hexNavigation.setAddress(hexdump.getBaseAddress(),
                hexdump.getAddressSpace());
        disasmNavigation.setAddress(disasm.getStartAddress(),
                disasm.getAddressSpace());
        stack = new StackModel(loader);
        stack.setMessages(model.getMessages());
        disasm.setMessages(model.getMessages());
        stack.setEntryCount(DEFAULT_STACK_ENTRIES);
        memoryLab = new MemoryLabModel(loader);
        if (memoryPanel != null) {
            memoryPanel.setModel(memoryLab);
        }
        if (pageFaultModel == null) {
            pageFaultModel = new PageFaultStatsModel(loader);
        } else {
            pageFaultModel.setLoader(loader);
        }
        if (synchronizationModel == null) {
            synchronizationModel = new SynchronizationModel(loader);
        } else {
            synchronizationModel.setLoader(loader);
        }
        if (consoleModel == null) {
            consoleModel = new ConsoleModel(loader);
        } else {
            consoleModel.setLoader(loader);
        }
    }

    private void createSystemDocuments(Loader loader) {
        Messages messages = model.getMessages();
        systemScheduler = findReadOnly(ProjectModel.Kind.SCHEDULER);
        if (systemScheduler == null) {
            systemScheduler = projectModel.addReadOnlyDocument(
                    messages.get("project.system.scheduler"),
                    ProjectModel.Kind.SCHEDULER,
                    ProgramEditorModel.Language.ASSEMBLER,
                    schedulerText(loader));
        }
        systemPageReplacement = findReadOnly(
                ProjectModel.Kind.PAGE_REPLACEMENT);
        if (systemPageReplacement == null) {
            systemPageReplacement = projectModel.addReadOnlyDocument(
                    messages.get("project.system.pageReplacement"),
                    ProjectModel.Kind.PAGE_REPLACEMENT,
                    ProgramEditorModel.Language.ASSEMBLER,
                    pageReplacementText(loader));
        }
        systemTrapHandlers = findReadOnly(ProjectModel.Kind.TRAP_HANDLER);
        if (systemTrapHandlers == null) {
            systemTrapHandlers = projectModel.addReadOnlyDocument(
                    messages.get("project.system.trapHandlers"),
                    ProjectModel.Kind.TRAP_HANDLER,
                    ProgramEditorModel.Language.ASSEMBLER,
                    trapHandlersText(loader));
        }
    }

    /** Refreshes the read-only system documents after a machine or locale change. */
    private void updateSystemDocuments(Loader loader) {
        if (systemScheduler == null) {
            createSystemDocuments(loader);
            return;
        }
        Messages messages = model.getMessages();
        updateSystemDocument(systemScheduler,
                messages.get("project.system.scheduler"), schedulerText(loader));
        updateSystemDocument(systemPageReplacement,
                messages.get("project.system.pageReplacement"),
                pageReplacementText(loader));
        updateSystemDocument(systemTrapHandlers,
                messages.get("project.system.trapHandlers"),
                trapHandlersText(loader));
    }

    private void updateSystemDocument(ProjectModel.Document document,
            String name, String text) {
        if (name.equals(document.getName())
                && text.equals(document.getModel().getSource())) {
            return;
        }
        projectModel.updateReadOnlyDocument(document, name, text);
        if (projectModel.getSelected() == document && editorPanel != null) {
            editorPanel.refreshReadOnlyModel();
        }
    }

    private String schedulerText(Loader loader) {
        Object scheduler = loader.getKernel().getScheduler();
        String technicalName = typeName(scheduler);
        String description = model.getSchedulerDescription(technicalName);
        String details = description.equals(technicalName) ? description
                : description + " [" + technicalName + "]";
        return model.getMessages().get("project.system.scheduler.text",
                details);
    }

    private String pageReplacementText(Loader loader) {
        PageFaultHandler handler = loader.getPageFaultHandler();
        Messages messages = model.getMessages();
        String implementation = pageFaultImplementation(handler);
        String strategy = handler == null
                ? model.getReplacementStrategy().name()
                : handler.getReplacementStrategy().name();
        if (handler != null && handler.getVictimSelector() != null) {
            implementation = messages.get("overview.os.pageFault.guest")
                    + " [GuestVictimSelector]";
        }
        return messages.get("project.system.pageReplacement.text",
                implementation, strategy);
    }

    private String trapHandlersText(Loader loader) {
        PageFaultHandler handler = loader.getPageFaultHandler();
        String implementation = pageFaultImplementation(handler);
        return model.getMessages().get("project.system.trapHandlers.text",
                implementation);
    }

    private String pageFaultImplementation(PageFaultHandler handler) {
        if (handler == null) {
            return model.getMessages().get("project.system.notInstalled");
        }
        String technicalName = typeName(handler);
        if ("PageFaultHandler".equals(technicalName)) {
            return model.getMessages().get("overview.os.pageFault.java")
                    + " [" + technicalName + "]";
        }
        return technicalName;
    }

    private static String typeName(Object value) {
        String name = value.getClass().getSimpleName();
        return name.isEmpty() ? value.getClass().getName() : name;
    }

    private void buildTabs() {
        tabs = new HoverStableTabbedPane();
        JTabbedPane cpuTabs = new HoverStableTabbedPane();
        JTabbedPane memoryTabs = new HoverStableTabbedPane();
        overviewPanel = new SystemOverviewPanel(model, overviewModel,
                consoleModel, eventModel);
        overviewPanel.setDetailHandler(this::openDetail);
        editorPanel = new ProgramEditorPanel(model,
                projectModel.getSelected().getModel());
        editorPanel.setModuleActionsVisible(false);
        projectTreePanel = new ProjectTreePanel(model, projectModel);
        projectTreePanel.setSelectionHandler(this::selectDocument);
        projectTreePanel.setMinimumSize(new Dimension(180, 200));
        editorPanel.setMinimumSize(new Dimension(320, 200));
        JSplitPane editorSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                projectTreePanel, editorPanel);
        editorSplit.setResizeWeight(0.0);
        editorSplit.setDividerLocation(EDITOR_TREE_WIDTH);
        editorSplit.setContinuousLayout(true);
        JPanel editorTab = new JPanel(new BorderLayout());
        editorTab.add(editorSplit, BorderLayout.CENTER);
        cpuTabs.addTab(null, buildRegisterTab());
        cpuTabs.addTab(null, buildDisassemblyTab());
        cpuTabs.addTab(null, buildStackTab());
        memoryTabs.addTab(null, buildHexdumpTab());
        memoryPanel = new MemoryLabPanel(model, memoryLab);
        memoryPanel.setActionHandler(memoryLabActionHandler);
        memoryTabs.addTab(null, memoryPanel);
        pageFaultPanel = new PageFaultPanel(model, pageFaultModel);
        memoryTabs.addTab(null, pageFaultPanel);
        synchronizationPanel = new SynchronizationPanel(model,
                synchronizationModel);
        consolePanel = new ConsolePanel(model, consoleModel);
        consolePanel.setKeyboardInputHandler(keyboardInputHandler);
        tabs.addTab(null, overviewPanel);
        tabs.addTab(null, editorTab);
        tabs.addTab(null, cpuTabs);
        tabs.addTab(null, memoryTabs);
        tabs.addTab(null, synchronizationPanel);
        tabs.addTab(null, consolePanel);
        add(tabs, BorderLayout.CENTER);
    }

    private JTabbedPane groupAt(int index) {
        return (JTabbedPane) tabs.getComponentAt(index);
    }

    private void selectTab(int groupIndex, int tabIndex) {
        JTabbedPane group = groupAt(groupIndex);
        group.setSelectedIndex(tabIndex);
        tabs.setSelectedIndex(groupIndex);
    }

    /** Opens the existing detail view requested by an overview card. */
    private void openDetail(SystemOverviewPanel.Detail detail) {
        switch (detail) {
            case CPU -> selectTab(GROUP_CPU, CPU_REGISTER);
            case MEMORY, PROCESSES -> selectTab(GROUP_MEMORY, MEMORY_LAB);
            case OPERATING_SYSTEM -> selectTab(GROUP_MEMORY,
                    MEMORY_PAGE_FAULT);
            case DEVICES, TIMER -> openDeviceHexdump(0xF0000000);
            case SWAP -> openDeviceHexdump(0xF0002000);
            case CONSOLE -> tabs.setSelectedIndex(TAB_CONSOLE);
            case RAM, TLB -> selectTab(GROUP_MEMORY, MEMORY_LAB);
            case BUS -> tabs.setSelectedIndex(TAB_OVERVIEW);
        }
    }

    private void openDeviceHexdump(int address) {
        hexNavigation.showAddress(address, MemoryReader.AddressSpace.VIRTUAL);
        selectTab(GROUP_MEMORY, MEMORY_HEXDUMP);
        refreshWrapper.run();
    }

    private JPanel buildRegisterTab() {
        registerModel = new RegisterTableModel();
        registerTable = new JTable(registerModel);
        registerTable.setFont(MONO);
        registerTable.setFillsViewportHeight(true);
        registerTable.setRowSelectionAllowed(false);
        registerTable.setColumnSelectionAllowed(false);
        JPanel panel = new JPanel(new BorderLayout());
        JScrollPane scroll = new JScrollPane(registerTable);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        crtScrollPanes.add(scroll);
        panel.add(scroll, BorderLayout.CENTER);

        flagsLabel = new CrtLabel();
        JPanel flags = new JPanel(new java.awt.FlowLayout(
                java.awt.FlowLayout.LEFT, 8, 4));
        flags.add(flagsLabel);
        flags.add(cfBox);
        flags.add(zfBox);
        flags.add(sfBox);
        flags.add(ifBox);
        flags.add(ofBox);
        flags.add(pgBox);
        for (JCheckBox box : new JCheckBox[] {cfBox, zfBox, sfBox, ifBox,
                ofBox, pgBox}) {
            box.setOpaque(false);
        }
        panel.add(flags, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildHexdumpTab() {
        hexModel = new RowListModel();
        hexList = monoList(hexModel);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(hexNavigation.controls(), BorderLayout.NORTH);
        panel.add(scrollOf(hexList), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildDisassemblyTab() {
        disasmModel = new RowListModel();
        disasmList = monoList(disasmModel);
        disasmList.setCellRenderer(new DisassemblyRenderer());
        disasmList.setName("disassembly.list");
        disasmList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getButton() != MouseEvent.BUTTON1) {
                    return;
                }
                int index = disasmList.locationToIndex(event.getPoint());
                Rectangle bounds = index < 0 ? null
                        : disasmList.getCellBounds(index, index);
                if (bounds == null || !bounds.contains(event.getPoint())) {
                    return;
                }
                toggleBreakpointAt(index);
            }
        });
        installBreakpointKeyboardAction();
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(disasmNavigation.controls(), BorderLayout.NORTH);
        panel.add(scrollOf(disasmList), BorderLayout.CENTER);
        return panel;
    }

    /**
     * Render the two flags from the published DisassemblyModel row. Reading
     * the CPU here could put a new EIP on an old instruction snapshot.
     */
    private static final class DisassemblyRenderer extends DefaultListCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean selected, boolean focused) {
            super.getListCellRendererComponent(list, value, index, selected, focused);
            String row = getText();
            if (row == null || row.length() < 2) {
                return this;
            }
            char marker = row.charAt(0);
            boolean current = marker == '>' || marker == '*';
            boolean breakpoint = marker == 'B' || marker == '*';
            // Keep separate gutter columns even when both flags are set.
            String dot = breakpoint ? (getFont().canDisplay('●') ? "●" : "B") : " ";
            setText((current ? ">" : " ") + dot + row.substring(1));
            if (current && !selected) {
                setBackground(list.getForeground());
                setForeground(list.getBackground());
            }
            return this;
        }
    }

    /** Makes the selected disassembly row operable without a mouse. */
    private void installBreakpointKeyboardAction() {
        AbstractAction toggle = new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent event) {
                toggleBreakpointAt(disasmList.getSelectedIndex());
            }
        };
        String actionKey = "toggleBreakpoint";
        disasmList.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), actionKey);
        disasmList.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), actionKey);
        disasmList.getActionMap().put(actionKey, toggle);
    }

    private void toggleBreakpointAt(int index) {
        if (index < 0 || index >= disasm.getCount()
                || !disasm.isValidAddress(index)
                || disasm.getAddressSpace()
                        != MemoryReader.AddressSpace.VIRTUAL) {
            // Breakpoints are virtual instruction addresses. A physical
            // disassembly slot has no unambiguous virtual counterpart.
            return;
        }
        breakpointHandler.accept(disasm.getStartAddress()
                + index * Decoder.LENGTH);
    }

    private JPanel buildStackTab() {
        stackModel = new RowListModel();
        stackList = monoList(stackModel);
        return scrollOf(stackList);
    }

    private static JList<String> monoList(ListModel<String> listModel) {
        JList<String> list = new JList<>(listModel);
        list.setFont(MONO);
        list.setFixedCellHeight(18);
        return list;
    }

    private JPanel scrollOf(JList<String> list) {
        JScrollPane scroll = new JScrollPane(list,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        crtScrollPanes.add(scroll);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(scroll, BorderLayout.CENTER);
        return panel;
    }

    /**
     * Binds the views to a different machine, called when the session
     * changes.
     *
     * @param loader the new machine
     */
    public void setLoader(Loader loader) {
        createModels(loader);
        if (overviewPanel != null) {
            overviewPanel.resetHardwareState();
        }
        rebindProject(loader);
        updateSystemDocuments(loader);
        refreshWrapper.run();
    }

    /** Rebinds tree, editor and system nodes after New or Load. */
    private void rebindProject(Loader loader) {
        systemScheduler = findReadOnly(ProjectModel.Kind.SCHEDULER);
        systemPageReplacement = findReadOnly(
                ProjectModel.Kind.PAGE_REPLACEMENT);
        systemTrapHandlers = findReadOnly(ProjectModel.Kind.TRAP_HANDLER);
        Messages messages = model.getMessages();
        if (systemScheduler == null) {
            systemScheduler = projectModel.addReadOnlyDocument(
                    messages.get("project.system.scheduler"),
                    ProjectModel.Kind.SCHEDULER,
                    ProgramEditorModel.Language.ASSEMBLER,
                    schedulerText(loader));
        }
        if (systemPageReplacement == null) {
            systemPageReplacement = projectModel.addReadOnlyDocument(
                    messages.get("project.system.pageReplacement"),
                    ProjectModel.Kind.PAGE_REPLACEMENT,
                    ProgramEditorModel.Language.ASSEMBLER,
                    pageReplacementText(loader));
        }
        if (systemTrapHandlers == null) {
            systemTrapHandlers = projectModel.addReadOnlyDocument(
                    messages.get("project.system.trapHandlers"),
                    ProjectModel.Kind.TRAP_HANDLER,
                    ProgramEditorModel.Language.ASSEMBLER,
                    trapHandlersText(loader));
        }
        projectTreePanel.rebuild();
        selectDocument(projectModel.getSelected());
    }

    private ProjectModel.Document findReadOnly(ProjectModel.Kind kind) {
        for (ProjectModel.Document document : projectModel.getDocuments()) {
            if (!document.isEditable() && document.getKind() == kind) {
                return document;
            }
        }
        return null;
    }

    /** Selects a project document and shows it in the existing editor. */
    private void selectDocument(ProjectModel.Document document) {
        projectModel.select(document);
        editorPanel.setModel(document.getModel(), document.isEditable());
        // GUI-5/GUI-6a/GUI-6b: editable module documents get the module
        // buttons; read-only system documents stay button-free.
        editorPanel.setModuleActionsVisible(document.isEditable()
                && (document.getKind() == ProjectModel.Kind.SCHEDULER
                        || document.getKind() == ProjectModel.Kind.PAGE_REPLACEMENT
                        || document.getKind() == ProjectModel.Kind.TRAP_HANDLER),
                document.getKind() == ProjectModel.Kind.TRAP_HANDLER);
        updateModuleActions();
    }

    /** Keeps reset scoped to the document that owns the active module. */
    void updateModuleActions() {
        editorPanel.setModuleResetEnabled(
                model.isModuleInstalled(projectModel.getSelected()));
    }

    /** Returns the source model of the currently selected document. */
    ProgramEditorModel getEditorModel() {
        return projectModel.getSelected().getModel();
    }

    /** Returns the hexdump model for focused navigation tests. */
    HexdumpModel getHexdumpModel() {
        return hexdump;
    }

    /** Returns the disassembly model for focused navigation tests. */
    DisassemblyModel getDisassemblyModel() {
        return disasm;
    }

    /** Returns the currently selected project document. */
    ProjectModel.Document getSelectedDocument() {
        return projectModel.getSelected();
    }

    /** Returns whether Step/Start may load the selected document as a program. */
    boolean isProgramDocumentSelected() {
        return projectModel.getSelected().getKind() == ProjectModel.Kind.PROGRAM;
    }

    /** Returns the kind of the currently selected project document. */
    ProjectModel.Kind getSelectedDocumentKind() {
        return projectModel.getSelected().getKind();
    }

    /** Returns the project model for focused GUI-4 tests. */
    ProjectModel getProjectModel() {
        return projectModel;
    }

    /** Returns the editor panel used for inline build/check messages. */
    ProgramEditorPanel getEditorPanel() {
        return editorPanel;
    }

    /** Reapplies view-specific colours after a theme change. */
    public void applyTheme() {
        if (overviewPanel != null) {
            overviewPanel.applyTheme();
        }
        if (editorPanel != null) {
            editorPanel.applyTheme();
        }
        if (memoryPanel != null) {
            memoryPanel.applyTheme();
        }
        if (pageFaultPanel != null) {
            pageFaultPanel.applyTheme();
        }
        if (synchronizationPanel != null) {
            synchronizationPanel.applyTheme();
        }
        applyCrtTheme();
    }

    /** Reapplies the CRT palette after a theme switch. */
    private void applyCrtTheme() {
        Theme theme = model.getTheme();
        CrtLabel.applyTo(registerTable, theme);
        CrtLabel.applyTo(hexList, theme);
        CrtLabel.applyTo(disasmList, theme);
        CrtLabel.applyTo(stackList, theme);
        for (JScrollPane scroll : crtScrollPanes) {
            CrtLabel.applyTo(scroll, theme);
        }
        flagsLabel.applyTheme(theme);
        if (consolePanel != null) {
            consolePanel.applyCrtTheme();
        }
    }

    /** Re-reads every visible string from the current messages. */
    public void applyTexts() {
        Messages messages = model.getMessages();
        if (registerTable.getAccessibleContext() != null) {
            registerTable.getAccessibleContext().setAccessibleName(
                    messages.get("access.registerView"));
        }
        if (disasmList.getAccessibleContext() != null) {
            disasmList.getAccessibleContext().setAccessibleName(
                    messages.get("access.disassembly"));
        }
        if (hexList.getAccessibleContext() != null) {
            hexList.getAccessibleContext().setAccessibleName(
                    messages.get("access.memoryHexdump"));
        }
        if (stackList.getAccessibleContext() != null) {
            stackList.getAccessibleContext().setAccessibleName(
                    messages.get("access.stackView"));
        }
        disasm.setMessages(messages);
        stack.setMessages(messages);
        updateSystemDocuments(model.getLoader());
        tabs.setTitleAt(TAB_OVERVIEW, messages.get("view.tab.overview"));
        tabs.setTitleAt(TAB_EDITOR, messages.get("view.tab.editor"));
        tabs.setTitleAt(GROUP_CPU, messages.get("view.group.cpu"));
        tabs.setTitleAt(GROUP_MEMORY, messages.get("view.group.memory"));
        tabs.setTitleAt(TAB_SYNCHRONIZATION,
                messages.get("view.tab.synchronization"));
        tabs.setTitleAt(TAB_CONSOLE, messages.get("view.tab.console"));
        JTabbedPane cpuTabs = groupAt(GROUP_CPU);
        cpuTabs.setTitleAt(CPU_REGISTER, messages.get("view.tab.register"));
        cpuTabs.setTitleAt(CPU_DISASSEMBLY,
                messages.get("view.tab.disassembly"));
        cpuTabs.setTitleAt(CPU_STACK, messages.get("view.tab.stack"));
        JTabbedPane memoryTabs = groupAt(GROUP_MEMORY);
        memoryTabs.setTitleAt(MEMORY_HEXDUMP,
                messages.get("view.tab.hexdump"));
        memoryTabs.setTitleAt(MEMORY_LAB, messages.get("view.tab.memory"));
        memoryTabs.setTitleAt(MEMORY_PAGE_FAULT,
                messages.get("view.tab.pagefault"));
        overviewPanel.applyTexts();
        projectTreePanel.applyTexts();
        editorPanel.applyTexts();
        hexNavigation.applyTexts(messages);
        disasmNavigation.applyTexts(messages);
        disasmList.setToolTipText(messages.get(
                "view.disassembly.breakpoint.tip"));
        memoryPanel.applyTexts();
        pageFaultPanel.applyTexts();
        synchronizationPanel.applyTexts();
        consolePanel.applyTexts();
        flagsLabel.setText(messages.get("view.flags"));
        for (JCheckBox box : new JCheckBox[] {cfBox, zfBox, sfBox, ifBox,
                ofBox, pgBox}) {
            box.setToolTipText(messages.get("view.flags.readOnly"));
        }
        registerModel.headers[0] = messages.get("view.column.register");
        registerModel.headers[1] = messages.get("view.column.hex");
        registerModel.headers[2] = messages.get("view.column.decimal");
        registerTable.getTableHeader().repaint();
    }

    /**
     * Formats a fresh consistent snapshot of every view. The main window
     * calls this under the machine controller's read lock; Swing painting
     * afterwards uses only the published rows and values.
     */
    public void refresh() {
        updateSystemDocuments(model.getLoader());
        projectTreePanel.repaint();
        updateModuleActions();
        overviewModel.refresh();
        overviewPanel.refresh();
        cpu.refresh();
        if (hexNavigation.isFollowSelected()) {
            int eip = model.getLoader().getRegisters().getEip();
            hexdump.setBaseAddress(eip, MemoryReader.AddressSpace.VIRTUAL);
            hexNavigation.setAddress(eip, MemoryReader.AddressSpace.VIRTUAL);
        }
        if (disasmNavigation.isFollowSelected()) {
            int eip = model.getLoader().getRegisters().getEip();
            disasm.setStartAddress(eip, MemoryReader.AddressSpace.VIRTUAL);
            disasmNavigation.setAddress(eip,
                    MemoryReader.AddressSpace.VIRTUAL);
        }
        hexdump.refresh();
        disasm.refresh();
        stack.refresh();
        memoryPanel.refresh();
        pageFaultPanel.refresh();
        synchronizationPanel.refresh();
        consolePanel.refresh();
        hexModel.setRows(formatRows(hexdump.getRowCount(), hexdump::getRow));
        disasmModel.setRows(formatRows(disasm.getCount(), disasm::getRow));
        stackModel.setRows(formatRows(stack.getEntryCount(), stack::getRow));
        registerModel.setValues(captureRegisterValues());
        cfBox.setSelected(cpu.isCf());
        zfBox.setSelected(cpu.isZf());
        sfBox.setSelected(cpu.isSf());
        ifBox.setSelected(cpu.isIf());
        ofBox.setSelected(cpu.isOf());
        pgBox.setSelected(cpu.isPagingEnabled());
    }

    private Object[][] captureRegisterValues() {
        Object[][] values = new Object[REGISTERS.length][3];
        for (int row = 0; row < REGISTERS.length; row++) {
            RegisterId id = REGISTERS[row];
            values[row][0] = id.name().toLowerCase(Locale.ROOT);
            values[row][1] = cpu.getHex(id);
            values[row][2] = cpu.getDecimal(id);
        }
        return values;
    }

    private static List<String> formatRows(int count,
            IntFunction<String> formatter) {
        List<String> rows = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            rows.add(formatter.apply(index));
        }
        return List.copyOf(rows);
    }

    /**
     * Address navigation and optional EIP following for one memory view.
     * The outer refresh method remains the only place that reads the machine.
     */
    private final class AddressNavigation {

        private final JCheckBox follow = new JCheckBox();
        private final JLabel addressSpaceLabel = new JLabel();
        private final JComboBox<String> addressSpace = new JComboBox<>();
        private final JLabel addressLabel = new JLabel();
        private final JTextField address = new JTextField(10);
        private final JButton go = new JButton();
        private final JLabel error = new JLabel(" ");
        private final BiConsumer<Integer, MemoryReader.AddressSpace> handler;
        private MemoryReader.AddressSpace selectedSpace =
                MemoryReader.AddressSpace.VIRTUAL;
        private boolean invalid;
        private boolean updating;

        AddressNavigation(String name,
                BiConsumer<Integer, MemoryReader.AddressSpace> handler) {
            this.handler = handler;
            follow.setName(name + ".followEip");
            addressSpace.setName(name + ".addressSpace");
            address.setName(name + ".address");
            go.setName(name + ".go");
            error.setName(name + ".error");
            addressSpaceLabel.setLabelFor(addressSpace);
            addressLabel.setLabelFor(address);
            go.addActionListener(event -> navigate());
            address.addActionListener(event -> navigate());
            addressSpace.addActionListener(event -> {
                if (updating) {
                    return;
                }
                selectedSpace = addressSpace.getSelectedIndex() == 1
                        ? MemoryReader.AddressSpace.PHYSICAL
                        : MemoryReader.AddressSpace.VIRTUAL;
                if (selectedSpace == MemoryReader.AddressSpace.PHYSICAL) {
                    follow.setSelected(false);
                }
            });
            follow.addActionListener(event -> {
                if (follow.isSelected()) {
                    setAddressSpace(MemoryReader.AddressSpace.VIRTUAL);
                    refreshWrapper.run();
                }
            });
        }

        JPanel controls() {
            JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
            panel.add(follow);
            panel.add(addressSpaceLabel);
            panel.add(addressSpace);
            panel.add(addressLabel);
            panel.add(address);
            panel.add(go);
            panel.add(error);
            return panel;
        }

        void applyTexts(Messages messages) {
            follow.setText(messages.get("view.followEip"));
            addressSpaceLabel.setText(messages.get("view.addressSpace"));
            addressLabel.setText(messages.get("view.address"));
            go.setText(messages.get("view.go"));
            updating = true;
            try {
                addressSpace.removeAllItems();
                addressSpace.addItem(messages.get("view.addressSpace.virtual"));
                addressSpace.addItem(messages.get("view.addressSpace.physical"));
                addressSpace.setSelectedIndex(selectedSpace
                        == MemoryReader.AddressSpace.PHYSICAL ? 1 : 0);
            } finally {
                updating = false;
            }
            error.setText(invalid ? messages.get("view.invalidAddress") : " ");
        }

        boolean isFollowSelected() {
            return follow.isSelected();
        }

        void setAddress(int value) {
            setAddress(value, MemoryReader.AddressSpace.VIRTUAL);
        }

        void setAddress(int value, MemoryReader.AddressSpace space) {
            setAddressSpace(space);
            address.setText(String.format(Locale.ROOT, "0x%08X", value));
            invalid = false;
            error.setText(" ");
        }

        private void setAddressSpace(MemoryReader.AddressSpace space) {
            selectedSpace = space;
            updating = true;
            try {
                if (addressSpace.getItemCount() > 0) {
                    addressSpace.setSelectedIndex(space
                            == MemoryReader.AddressSpace.PHYSICAL ? 1 : 0);
                }
            } finally {
                updating = false;
            }
        }

        void showAddress(int value, MemoryReader.AddressSpace space) {
            follow.setSelected(false);
            handler.accept(value, space);
            setAddress(value, space);
        }

        private void navigate() {
            Integer value = parseAddress(address.getText());
            if (value == null) {
                invalid = true;
                error.setText(model.getMessages().get("view.invalidAddress"));
                return;
            }
            invalid = false;
            error.setText(" ");
            showAddress(value, selectedSpace);
            refreshWrapper.run();
        }

        private static Integer parseAddress(String text) {
            String value = text.trim();
            if (value.startsWith("0x") || value.startsWith("0X")) {
                value = value.substring(2);
            }
            if (!value.matches("[0-9a-fA-F]{1,8}")) {
                return null;
            }
            return (int) Long.parseLong(value, 16);
        }
    }

    /** A list model that publishes immutable rows only on the EDT. */
    private static final class RowListModel extends AbstractListModel<String> {
        private static final long serialVersionUID = 1L;

        private List<String> rows = List.of();

        @Override
        public int getSize() {
            return rows.size();
        }

        @Override
        public String getElementAt(int index) {
            return rows.get(index);
        }

        void setRows(List<String> updated) {
            if (rows.equals(updated)) {
                return;
            }
            List<String> previous = rows;
            if (previous.size() == updated.size()) {
                rows = updated;
                if (!updated.isEmpty()) {
                    fireContentsChanged(this, 0, updated.size() - 1);
                }
                return;
            }
            rows = List.of();
            if (!previous.isEmpty()) {
                fireIntervalRemoved(this, 0, previous.size() - 1);
            }
            rows = updated;
            if (!updated.isEmpty()) {
                fireIntervalAdded(this, 0, updated.size() - 1);
            }
        }
    }

    /** The register table serves values captured by {@link #refresh()}. */
    private final class RegisterTableModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;

        private String[] headers = {"", "", ""};
        private Object[][] values = new Object[REGISTERS.length][3];

        @Override
        public int getRowCount() {
            return REGISTERS.length;
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return headers[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            return values[row][column];
        }

        void setValues(Object[][] updated) {
            if (Arrays.deepEquals(values, updated)) {
                return;
            }
            values = updated;
            fireTableDataChanged();
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    }
}