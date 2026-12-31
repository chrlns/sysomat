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
import java.awt.Dimension;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.util.Locale;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JSplitPane;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Program;

/**
 * The main window (tasks T7.1 to T9.4 and GUI-3): menu bar, execution
 * controls, machine views including the memory laboratory and live
 * page-fault statistics, filterable event list and status bar. Every visible
 * string comes from {@link Messages} (AGENTS.md section 2.2); switching
 * the language in the View menu re-reads all texts at runtime.
 *
 * <p>The window is a thin Swing layer over {@link AppModel} and
 * {@link MachineController}. A Swing timer refreshes the views under the
 * controller's read lock, while run batches execute on the controller's
 * own executor. Session actions pause first so snapshots and loader
 * replacement never race a running machine.</p>
 */
public class MainWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    /** The view model this window displays and controls. */
    private final AppModel model;
    /** The controller running and pausing the simulated machine. */
    private final MachineController controller;

    /** The File menu holding the session items. */
    private JMenu fileMenu;
    /** The View menu holding the language and theme submenus. */
    private JMenu viewMenu;
    /** The Help menu holding the manual and about items. */
    private JMenu helpMenu;
    /** Submenu of the View menu selecting the interface language. */
    private JMenu languageMenu;
    /** Submenu of the View menu selecting the colour theme. */
    private JMenu themeMenu;
    /** File item creating a new session (accelerator Ctrl+N). */
    private JMenuItem newItem;
    /** File item loading a session from disk (accelerator Ctrl+O). */
    private JMenuItem openItem;
    /** File item saving the session to disk (accelerator Ctrl+S). */
    private JMenuItem saveItem;
    /** File item closing the window (accelerator Ctrl+Q). */
    private JMenuItem exitItem;
    /** Language radio button selecting German texts. */
    private JRadioButtonMenuItem germanItem;
    /** Language radio button selecting English texts. */
    private JRadioButtonMenuItem englishItem;
    /** Theme radio button selecting the Workbench colour theme. */
    private JRadioButtonMenuItem workbenchItem;
    /** Theme radio button selecting the Phosphor colour theme. */
    private JRadioButtonMenuItem phosphorItem;
    /** Help item showing the about dialog. */
    private JMenuItem aboutItem;
    /** Help item opening the manual dialog (accelerator F1). */
    private JMenuItem manualItem;
    /** Dialog showing the manual, or {@code null} while closed. */
    private JDialog manualDialog;
    /** Panel rendering the manual inside the manual dialog. */
    private ManualPanel manualPanel;
    /** Content pane of the main window. */
    private JPanel contentPanel;
    /** Label showing the status bar text at the window bottom. */
    private JLabel statusLabel;
    /** Resource key for the current status text. */
    private String statusKey = "status.ready";
    /** Arguments for the current status text. */
    private Object[] statusArguments = new Object[0];
    /** Views displaying the current machine state. */
    private MachineViews machineViews;
    /** Coordinates editor builds with controller-owned machine changes. */
    private EditorBuildManager editorBuildManager;
    /** Control bar with the execution buttons and tempo slider. */
    private MachineControls controls;
    /** Filterable list of the machine events. */
    private EventPanel eventPanel;
    /** Split pane controlling the event area's initial and toggled height. */
    private MainSplitPane mainSplitPane;
    /** Button showing and toggling the event area, including its event count. */
    private JToggleButton eventLogToggle;
    /** Swing timer refreshing views during run batches only. */
    private Timer runRefreshTimer;
    /** Guard flag making {@link #dispose()} clean up exactly once. */
    private boolean closed;

    /** Button group pairing the language radio buttons. */
    private final ButtonGroup languageGroup = new ButtonGroup();
    /** Button group pairing the theme radio buttons. */
    private final ButtonGroup themeGroup = new ButtonGroup();

    /**
     * Creates the main window around the given view model: builds the
     * menu bar and content, applies all texts and the current colour theme,
     * and registers the model listener that rebinds the views
     * on session changes.
     *
     * @param model the view model this window displays and controls
     */
    public MainWindow(AppModel model) {
        this.model = model;
        this.controller = new MachineController(model.getLoader(),
                model.getEventModel());
        this.controller.setStateChangeListener(this::onStateChange);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                requestClose();
            }
        });
        buildMenu();
        buildContent();
        applyTexts();
        applyTheme(false);
        model.addPropertyChangeListener(event -> {
            switch (event.getPropertyName()) {
                case AppModel.PROP_LOCALE -> {
                    applyTexts();
                    if (manualPanel != null) {
                        try {
                            manualPanel.setMessages(model.getMessages());
                            if (manualDialog != null) {
                                manualDialog.setTitle(model.getMessages()
                                        .get("manual.title"));
                            }
                        } catch (IOException | RuntimeException e) {
                            showError(model.getMessages().get("manual.failed"),
                                    e);
                        }
                    }
                }
                case AppModel.PROP_THEME -> applyTheme(true);
                default -> {
                    // PROP_SESSION: rebind execution and all machine views
                    controller.setLoader(model.getLoader(), true);
                    controller.read(() ->
                            machineViews.setLoader(model.getLoader()));
                    refreshMachine();
                }
            }
        });
    }

    private void buildMenu() {
        JMenuBar menuBar = new JMenuBar();

        fileMenu = new JMenu();
        newItem = accelItem(KeyEvent.VK_N);
        openItem = accelItem(KeyEvent.VK_O);
        saveItem = accelItem(KeyEvent.VK_S);
        exitItem = accelItem(KeyEvent.VK_Q);
        fileMenu.add(newItem);
        fileMenu.add(openItem);
        fileMenu.add(saveItem);
        fileMenu.addSeparator();
        fileMenu.add(exitItem);

        viewMenu = new JMenu();
        languageMenu = new JMenu();
        germanItem = new JRadioButtonMenuItem();
        englishItem = new JRadioButtonMenuItem();
        languageGroup.add(germanItem);
        languageGroup.add(englishItem);
        languageMenu.add(germanItem);
        languageMenu.add(englishItem);
        themeMenu = new JMenu();
        workbenchItem = new JRadioButtonMenuItem();
        phosphorItem = new JRadioButtonMenuItem();
        themeGroup.add(workbenchItem);
        themeGroup.add(phosphorItem);
        themeMenu.add(workbenchItem);
        themeMenu.add(phosphorItem);

        viewMenu.add(languageMenu);
        viewMenu.add(themeMenu);

        helpMenu = new JMenu();
        manualItem = new JMenuItem();
        manualItem.setAccelerator(KeyStroke.getKeyStroke(
                KeyEvent.VK_F1, 0));
        aboutItem = new JMenuItem();
        helpMenu.add(manualItem);
        helpMenu.add(aboutItem);

        menuBar.add(fileMenu);
        menuBar.add(viewMenu);
        menuBar.add(helpMenu);
        setJMenuBar(menuBar);

        // actions only mutate the model; the listener above refreshes
        newItem.addActionListener(e -> {
            if (!confirmDiscard()) {
                return;
            }
            controller.pauseAndWait();
            model.newSession();
            setStatusKey("status.new");
        });
        openItem.addActionListener(e -> openSession());
        saveItem.addActionListener(e -> saveSession());
        exitItem.addActionListener(e -> requestClose());
        germanItem.addActionListener(e -> model.setLocale(Locale.GERMAN));
        englishItem.addActionListener(e -> model.setLocale(Locale.ENGLISH));
        workbenchItem.addActionListener(e -> model.setTheme(Theme.WORKBENCH));
        phosphorItem.addActionListener(e -> model.setTheme(Theme.PHOSPHOR));
        aboutItem.addActionListener(e -> showAbout());
        manualItem.addActionListener(e -> showManual());
    }

    private JMenuItem accelItem(int keyCode) {
        JMenuItem item = new JMenuItem();
        item.setAccelerator(KeyStroke.getKeyStroke(
                keyCode, InputEvent.CTRL_DOWN_MASK));
        return item;
    }

    /** Applies a bundle-provided mnemonic and its visible underline. */
    private void applyMnemonic(JMenuItem item, String key) {
        String mnemonic = model.getMessages().get(key);
        if (mnemonic.isEmpty()) {
            item.setMnemonic(0);
            return;
        }
        char character = mnemonic.charAt(0);
        item.setMnemonic(character);
        String text = item.getText();
        int index = text == null ? -1 : text.toLowerCase(Locale.ROOT)
                .indexOf(Character.toLowerCase(character));
        item.setDisplayedMnemonicIndex(index);
    }

    /**
     * Controls the event area without letting its content resize a windowed
     * frame. The empty log starts collapsed; the first event opens it unless
     * the user explicitly hid it.
     */
    static final class MainSplitPane extends JSplitPane {
        private static final long serialVersionUID = 1L;
        private static final int EMPTY_EVENT_LOG_HEIGHT = 160;
        private static final int POPULATED_EVENT_LOG_HEIGHT = 160;

        private int eventCount;
        private int eventLogHeight;
        private int savedEventLogHeight;
        private boolean eventLogVisible;
        private boolean manuallyHidden;
        private boolean initialLayout = true;

        MainSplitPane(JComponent machineViews, JComponent eventPanel,
                int eventCount) {
            super(VERTICAL_SPLIT, machineViews, eventPanel);
            this.eventCount = eventCount;
            eventLogVisible = eventCount > 0;
            eventLogHeight = eventCount == 0
                    ? EMPTY_EVENT_LOG_HEIGHT : POPULATED_EVENT_LOG_HEIGHT;
            savedEventLogHeight = eventLogHeight;
            // Event rows must not change the split pane's preferred or minimum
            // height: that would make a windowed frame grow instead of moving
            // its divider. Explicit divider locations still control the height.
            eventPanel.setMinimumSize(new Dimension(0, 0));
            eventPanel.setPreferredSize(new Dimension(0, 0));
        }

        @Override
        public void doLayout() {
            if (initialLayout && getHeight() > 0) {
                initialLayout = false;
                applyEventLogHeight();
            }
            super.doLayout();
        }

        /** Opens or expands the log when the first event arrives on the EDT. */
        void updateEventCount(int newEventCount) {
            boolean firstEvent = eventCount == 0 && newEventCount > 0;
            eventCount = newEventCount;
            if (!firstEvent) {
                return;
            }
            if (!eventLogVisible && !manuallyHidden) {
                eventLogVisible = true;
                eventLogHeight = POPULATED_EVENT_LOG_HEIGHT;
                savedEventLogHeight = eventLogHeight;
                if (!initialLayout) {
                    applyEventLogHeight();
                }
            } else if (eventLogVisible) {
                int currentHeight = currentEventLogHeight();
                if (currentHeight < POPULATED_EVENT_LOG_HEIGHT) {
                    eventLogHeight = POPULATED_EVENT_LOG_HEIGHT;
                    savedEventLogHeight = eventLogHeight;
                    if (!initialLayout) {
                        applyEventLogHeight();
                    }
                } else {
                    eventLogHeight = currentHeight;
                    savedEventLogHeight = currentHeight;
                }
            } else {
                eventLogHeight = POPULATED_EVENT_LOG_HEIGHT;
                savedEventLogHeight = eventLogHeight;
            }
        }

        /** Hides or restores the event area without disabling manual resizing. */
        void toggleEventLog() {
            if (eventLogVisible) {
                int currentHeight = currentEventLogHeight();
                savedEventLogHeight = currentHeight > 0
                        ? currentHeight : eventLogHeight;
                eventLogVisible = false;
                manuallyHidden = true;
            } else {
                eventLogVisible = true;
                manuallyHidden = false;
                eventLogHeight = savedEventLogHeight;
            }
            if (!initialLayout) {
                applyEventLogHeight();
            }
        }

        /** @return whether the event area is currently shown */
        boolean isEventLogVisible() {
            return eventLogVisible;
        }

        private int currentEventLogHeight() {
            int location = getDividerLocation();
            if (getHeight() <= 0 || location < 0) {
                return eventLogHeight;
            }
            return Math.max(0, getHeight() - location - getDividerSize());
        }

        private void applyEventLogHeight() {
            int height = eventLogVisible ? eventLogHeight : 0;
            setDividerLocation(Math.max(0,
                    getHeight() - height - getDividerSize()));
        }
    }

    private void buildContent() {
        controls = new MachineControls(model, controller);
        machineViews = new MachineViews(model, controller.getEventModel());
        // Route all internal refresh() calls through the controller read
        // lock so machine reads never race run batches (issue #159).
        machineViews.setRefreshWrapper(() -> controller.read(machineViews::refresh));
        machineViews.addTabSelectionListener(event ->
                controls.setBreakpointHintVisible(
                        machineViews.isDisassemblyTabSelected()));
        controls.setBreakpointHintVisible(
                machineViews.isDisassemblyTabSelected());
        machineViews.setBreakpointHandler(controller::toggleBreakpoint);
        machineViews.setKeyboardInputHandler(controller::injectKeyboardInput);
        machineViews.setMemoryLabActionHandler(
                new MemoryLabActions(controller, model));
        editorBuildManager = new EditorBuildManager(model, controller,
                machineViews::getEditorModel,
                machineViews::isProgramDocumentSelected,
                machineViews::getSelectedDocumentKind, this::showBuildError,
                () -> {
                    machineViews.getEditorPanel().clearBuildError();
                    String statusKey = model.getActiveModules().isEmpty()
                            ? "status.built" : "status.built.modules";
                    setStatusKey(statusKey);
                });
        machineViews.getEditorPanel().setCheckHandler(this::checkEditorProgram);
        machineViews.getEditorPanel().setModuleHandlers(
                this::installSelectedModule, this::resetSelectedModule);
        controller.setExecutionGuard(this::prepareEditorProgram);
        eventPanel = new EventPanel(model, controller.getEventModel());

        mainSplitPane = new MainSplitPane(machineViews, eventPanel,
                controller.getEventModel().size());
        mainSplitPane.setResizeWeight(0.75);
        mainSplitPane.setContinuousLayout(true);

        contentPanel = new JPanel(new BorderLayout());
        contentPanel.add(controls, BorderLayout.NORTH);
        contentPanel.add(mainSplitPane, BorderLayout.CENTER);
        statusLabel = new JLabel();
        statusLabel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        eventLogToggle = new JToggleButton();
        eventLogToggle.addActionListener(event -> {
            mainSplitPane.toggleEventLog();
            updateEventLogToggle();
        });
        JPanel statusBar = new JPanel(new BorderLayout());
        statusBar.add(statusLabel, BorderLayout.CENTER);
        statusBar.add(eventLogToggle, BorderLayout.EAST);
        contentPanel.add(statusBar, BorderLayout.SOUTH);
        setContentPane(contentPanel);
        updateEventLogToggle();

        // Issue #102: the refresh timer only runs while the machine is
        // running. When paused/idle, views refresh on actual state changes
        // (Step/Pause/Reset call refreshMachine directly via listeners).
        runRefreshTimer = new Timer(100, event -> refreshMachine());
        runRefreshTimer.setInitialDelay(100);
        // Start paused: timer stays stopped until Run begins.
    }

    /** Refreshes machine state under the read lock and Swing state freely. */
    private void refreshMachine() {
        controller.read(machineViews::refresh);
        controls.refresh();
        eventPanel.refresh();
        mainSplitPane.updateEventCount(controller.getEventModel().size());
        updateEventLogToggle();
    }

    /** Updates the event toggle's count, state and localized texts. */
    private void updateEventLogToggle() {
        if (eventLogToggle == null || mainSplitPane == null) {
            return;
        }
        Messages messages = model.getMessages();
        int eventCount = controller.getEventModel().size();
        eventLogToggle.setSelected(mainSplitPane.isEventLogVisible());
        eventLogToggle.setText(messages.get("control.events.toggle",
                eventCount));
        eventLogToggle.setToolTipText(
                messages.get("control.events.toggle.tip"));
        eventLogToggle.getAccessibleContext().setAccessibleName(
                eventLogToggle.getText());
    }

    /**
     * Called on the EDT after every machine state change. Starts or stops
     * the run refresh timer depending on whether the machine is running
     * (issue #102: no polling while paused/idle).
     */
    private void onStateChange() {
        boolean running = controller.isRunning();
        if (running && !runRefreshTimer.isRunning()) {
            runRefreshTimer.start();
        } else if (!running && runRefreshTimer.isRunning()) {
            runRefreshTimer.stop();
        }
        refreshMachine();
    }

    /**
     * Builds a changed editor program before Step/Start. The build runs
     * without the machine write lock; only a successful build pauses and
     * replaces the current machine. A failure cancels the requested action.
     *
     * @return whether the requested Step/Start may proceed
     */
    private boolean prepareEditorProgram() {
        try {
            return editorBuildManager.prepare();
        } catch (RuntimeException e) {
            setStatusKey("build.failed.generic");
            machineViews.getEditorPanel().showUnpositionedError(
                    ExceptionMessages.describe(e, model.getMessages()));
            return false;
        }
    }

    private void checkEditorProgram() {
        try {
            ProgramBuildException error = editorBuildManager.check();
            if (error == null) {
                machineViews.getEditorPanel().showBuildSuccess();
                setStatusKey("status.checked");
            } else {
                showBuildError(error);
            }
        } catch (RuntimeException e) {
            machineViews.getEditorPanel().showUnpositionedError(
                    ExceptionMessages.describe(e, model.getMessages()));
            setStatusKey("build.failed.generic");
        }
    }

    private void showBuildError(ProgramBuildException error) {
        if (error.getLine() > 0 && error.getColumn() > 0) {
            setStatusKey("build.failed", error.getLine(), error.getColumn());
        } else {
            setStatusKey("build.failed.generic");
        }
        machineViews.getEditorPanel().showBuildError(error);
    }

    /**
     * GUI-5/GUI-6a/GUI-6b: dispatches the module install button to the
     * installer of the selected component (scheduler, page replacement,
     * or trap handler).
     */
    private void installSelectedModule() {
        ProjectModel.Kind kind = machineViews.getSelectedDocumentKind();
        try {
            EditorBuildManager.requireSupportedLanguage(kind,
                    machineViews.getEditorModel().getLanguage(),
                    model.getMessages());
        } catch (ProgramBuildException e) {
            showBuildError(e);
            return;
        }
        if (kind == ProjectModel.Kind.PAGE_REPLACEMENT) {
            installVictimModule();
        } else if (kind == ProjectModel.Kind.TRAP_HANDLER) {
            installTrapHandlerModule();
        } else {
            installSchedulerModule();
        }
    }

    /** GUI-6a: compiles the selected page-replacement document and
     * installs the module into the running machine. The build runs
     * without the machine write lock; only the validated module is
     * mapped under the lock, so a source error never changes the
     * machine.
     */
    private void installVictimModule() {
        ProgramEditorModel editor = machineViews.getEditorModel();
        try {
            Program module = VictimModuleInstaller.buildModule(
                    editor.getLanguage(), editor.getSource(),
                    model.getMessages());
            LoadedKernelModule[] installed = new LoadedKernelModule[1];
            controller.mutateSync("install page-replacement module",
                    loader -> installed[0] = VictimModuleInstaller.install(
                            loader, module, model.getMessages()));
            ProjectModel.Document document = machineViews.getSelectedDocument();
            model.moduleInstalled(new ModuleSession.Entry(
                    ProjectModel.Kind.PAGE_REPLACEMENT, document.getName(),
                    editor.getLanguage(), editor.getSource(),
                    installed[0].getId(), installed[0].getSymbolAddress(
                            VictimModuleInstaller.VICTIM_FUNCTION),
                    java.util.Set.of()));
            machineViews.getEditorPanel().showModuleInstalled();
            machineViews.updateModuleActions();
            setStatusKey("status.pageReplacement.installed");
        } catch (ProgramBuildException e) {
            showBuildError(e);
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    /** GUI-6a: restores the machine's Java FIFO page replacement. */
    private void resetVictimModule() {
        try {
            controller.mutateSync("reset page-replacement module",
                    VictimModuleInstaller::reset);
            model.moduleReset(ProjectModel.Kind.PAGE_REPLACEMENT);
            machineViews.getEditorPanel().showModuleReset();
            machineViews.updateModuleActions();
            setStatusKey("status.pageReplacement.reset");
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    /** GUI-6b: compiles the selected trap-handler document and installs
     * its IDT handlers into the running machine.
     */
    private void installTrapHandlerModule() {
        ProgramEditorModel editor = machineViews.getEditorModel();
        try {
            TrapModuleInstaller.BuiltModule module = TrapModuleInstaller
                    .buildModule(editor.getLanguage(), editor.getSource(),
                            model.getMessages());
            LoadedKernelModule[] installed = new LoadedKernelModule[1];
            controller.mutateSync("install trap handler module",
                    loader -> installed[0] = model.getTrapModuleInstaller()
                            .install(loader, module));
            ProjectModel.Document document = machineViews.getSelectedDocument();
            model.moduleInstalled(new ModuleSession.Entry(
                    ProjectModel.Kind.TRAP_HANDLER, document.getName(),
                    editor.getLanguage(), editor.getSource(),
                    installed[0].getId(), -1, module.getVectors()));
            machineViews.getEditorPanel().showModuleInstalled();
            machineViews.updateModuleActions();
            setStatusKey("status.trapHandler.installed");
        } catch (ProgramBuildException e) {
            showBuildError(e);
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    /** GUI-6b: restores the Java handlers for the installed trap module. */
    private void resetTrapHandlerModule() {
        try {
            controller.mutateSync("reset trap handler module",
                    model.getTrapModuleInstaller()::reset);
            model.moduleReset(ProjectModel.Kind.TRAP_HANDLER);
            machineViews.getEditorPanel().showModuleReset();
            machineViews.updateModuleActions();
            setStatusKey("status.trapHandler.reset");
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    /**
     * GUI-5: compiles the selected scheduler document and installs the
     * module into the running machine. The build runs without the
     * machine write lock; only the validated module is mapped under the
     * lock, so a source error never changes the machine.
     */
    private void installSchedulerModule() {
        ProgramEditorModel editor = machineViews.getEditorModel();
        try {
            Program module = SchedulerModuleInstaller.buildModule(
                    editor.getLanguage(), editor.getSource(),
                    model.getMessages());
            LoadedKernelModule[] installed = new LoadedKernelModule[1];
            controller.mutateSync("install scheduler module",
                    loader -> installed[0] = SchedulerModuleInstaller.install(
                            loader, module));
            ProjectModel.Document document = machineViews.getSelectedDocument();
            model.moduleInstalled(new ModuleSession.Entry(
                    ProjectModel.Kind.SCHEDULER, document.getName(),
                    editor.getLanguage(), editor.getSource(),
                    installed[0].getId(), installed[0].getSymbolAddress(
                            SchedulerModuleInstaller.PICK_FUNCTION),
                    java.util.Set.of()));
            machineViews.getEditorPanel().showModuleInstalled();
            machineViews.updateModuleActions();
            setStatusKey("status.scheduler.installed");
        } catch (ProgramBuildException e) {
            showBuildError(e);
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    /**
     * GUI-5/GUI-6a/GUI-6b: dispatches the module reset button to the reset
     * method of the selected component (scheduler, page replacement,
     * or trap handler).
     */
    private void resetSelectedModule() {
        if (!model.isModuleInstalled(machineViews.getSelectedDocument())) {
            setStatusKey("editor.module.reset.notInstalled");
            return;
        }
        if (machineViews.getSelectedDocumentKind()
                == ProjectModel.Kind.PAGE_REPLACEMENT) {
            resetVictimModule();
        } else if (machineViews.getSelectedDocumentKind()
                == ProjectModel.Kind.TRAP_HANDLER) {
            resetTrapHandlerModule();
        } else {
            resetSchedulerModule();
        }
    }

    /** GUI-5: restores the Java standard scheduler of the machine. */
    private void resetSchedulerModule() {
        try {
            controller.mutateSync("reset scheduler module",
                    SchedulerModuleInstaller::reset);
            model.moduleReset(ProjectModel.Kind.SCHEDULER);
            machineViews.getEditorPanel().showModuleReset();
            machineViews.updateModuleActions();
            setStatusKey("status.scheduler.reset");
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    private void installFailed(RuntimeException error) {
        setStatusKey("status.moduleActionFailed");
        machineViews.getEditorPanel().showUnpositionedError(
                ExceptionMessages.describe(error, model.getMessages()));
    }

    /** Re-reads every visible string from the current messages. */
    private void applyTexts() {
        Messages messages = model.getMessages();
        DialogSupport.apply(messages);
        setTitle(messages.get("app.title"));
        fileMenu.setText(messages.get("menu.file"));
        viewMenu.setText(messages.get("menu.view"));
        helpMenu.setText(messages.get("menu.help"));
        applyMnemonic(fileMenu, "menu.file.mnemonic");
        applyMnemonic(viewMenu, "menu.view.mnemonic");
        applyMnemonic(helpMenu, "menu.help.mnemonic");
        manualItem.setText(messages.get("help.manual"));
        manualItem.setToolTipText(messages.get("help.manual.tip"));
        languageMenu.setText(messages.get("view.language"));
        themeMenu.setText(messages.get("view.theme"));
        newItem.setText(messages.get("file.new"));
        newItem.setToolTipText(messages.get("file.new.tip"));
        openItem.setText(messages.get("file.open"));
        saveItem.setText(messages.get("file.save"));
        exitItem.setText(messages.get("file.exit"));
        germanItem.setText(messages.get("view.language.de"));
        englishItem.setText(messages.get("view.language.en"));
        workbenchItem.setText(messages.get("view.theme.workbench"));
        phosphorItem.setText(messages.get("view.theme.phosphor"));
        aboutItem.setText(messages.get("help.about"));
        boolean german = Locale.GERMAN.equals(model.getLocale());
        germanItem.setSelected(german);
        englishItem.setSelected(!german);
        workbenchItem.setSelected(model.getTheme() == Theme.WORKBENCH);
        phosphorItem.setSelected(model.getTheme() == Theme.PHOSPHOR);
        machineViews.applyTexts();
        controls.applyTexts();
        eventPanel.applyTexts();
        updateEventLogToggle();
        if (statusLabel.getText() == null || statusLabel.getText().isBlank()) {
            setStatusKey("status.ready");
        } else {
            setStatusKey(statusKey, statusArguments);
        }
    }

    /** Reapplies the selected colour theme and its custom view colours. */
    private void applyTheme(boolean installTheme) {
        workbenchItem.setSelected(model.getTheme() == Theme.WORKBENCH);
        phosphorItem.setSelected(model.getTheme() == Theme.PHOSPHOR);
        if (installTheme) {
            Themes.apply(model.getTheme());
            SwingUtilities.updateComponentTreeUI(this);
            if (manualDialog != null) {
                SwingUtilities.updateComponentTreeUI(manualDialog);
            }
        }
        if (machineViews != null) {
            machineViews.applyTheme();
        }
        if (manualPanel != null) {
            manualPanel.setTheme(model.getTheme());
        }
        revalidate();
        repaint();
        if (manualDialog != null) {
            manualDialog.revalidate();
            manualDialog.repaint();
        }
    }

    /**
     * Protects every unsaved document, not only the selected editor tab.
     * Save is offered explicitly; Discard is the only choice that proceeds
     * without a successful save, and Cancel/Closed always aborts.
     */
    private boolean confirmDiscard() {
        if (!model.isDirty()) {
            return true;
        }
        Messages messages = model.getMessages();
        Object[] options = {messages.get("dialog.unsaved.save"),
                messages.get("dialog.unsaved.discard"),
                messages.get("dialog.unsaved.cancel")};
        int choice = DialogSupport.showOptionDialog(this,
                messages.get("dialog.unsaved.message"),
                messages.get("dialog.unsaved.title"),
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[0], messages);
        if (choice == 0) {
            saveSession();
            return !model.isDirty();
        }
        return choice == 1;
    }

    /** Requests window close through the same unsaved-work guard. */
    private void requestClose() {
        if (confirmDiscard()) {
            dispose();
        }
    }

    private void openSession() {
        if (!confirmDiscard()) {
            return;
        }
        JFileChooser chooser = createChooser(JFileChooser.OPEN_DIALOG);
        chooser.setDialogTitle(model.getMessages().get("dialog.open.title"));
        chooser.setCurrentDirectory(
                model.getFileDialogModel().getOpenDirectory());
        if (DialogSupport.showOpenDialog(chooser, this,
                model.getMessages()) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            try {
                byte[] data = SessionStore.read(file);
                controller.pauseAndWait();
                model.loadSession(data);
                model.getFileDialogModel().rememberOpenedFile(file);
                setStatusKey("status.loaded", file.getName());
            } catch (IOException | RuntimeException e) {
                setStatusKey("status.failed", file.getName());
                showError(model.getMessages().get("dialog.open.title"), e);
            }
        }
    }

    private void saveSession() {
        JFileChooser chooser = createChooser(JFileChooser.SAVE_DIALOG);
        chooser.setDialogTitle(model.getMessages().get("dialog.save.title"));
        if (DialogSupport.showSaveDialog(chooser, this,
                model.getMessages()) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            if (!file.getName().toLowerCase(Locale.ROOT)
                    .endsWith(".sysomat")) {
                file = new File(file.getParentFile(),
                        file.getName() + ".sysomat");
            }
            try {
                controller.pauseAndWait();
                byte[] data = controller.readValue(model::saveSession);
                SessionStore.write(file, data);
                model.markSaved();
                setStatusKey("status.saved", file.getName());
            } catch (IOException | RuntimeException e) {
                setStatusKey("status.saveFailed", file.getName());
                showError(model.getMessages().get("dialog.save.title"), e);
            }
        }
    }

    private JFileChooser createChooser(int dialogType) {
        JFileChooser chooser = new JFileChooser();
        DialogSupport.configureFileChooser(chooser, model.getMessages(),
                dialogType);
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setFileFilter(new FileNameExtensionFilter(
                model.getMessages().get("dialog.session.filter"),
                "sysomat"));
        return chooser;
    }

    private void showManual() {
        if (manualDialog != null) {
            manualDialog.toFront();
            return;
        }
        ManualPanel panel = null;
        try {
            panel = new ManualPanel(model.getMessages(), model.getTheme());
            final ManualPanel openedPanel = panel;
            JDialog dialog = new JDialog(this,
                    model.getMessages().get("manual.title"), false);
            manualPanel = panel;
            manualDialog = dialog;
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            JPanel content = new JPanel(new BorderLayout());
            content.add(panel, BorderLayout.CENTER);
            dialog.setContentPane(content);
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            int width = Math.max(720, Math.min(1400, screen.width - 80));
            int height = Math.max(540, Math.min(1000, screen.height - 80));
            dialog.setSize(width, height);
            dialog.setLocationRelativeTo(this);
            dialog.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent event) {
                    try {
                        openedPanel.close();
                    } catch (IOException e) {
                        showError(model.getMessages().get("manual.failed"), e);
                    }
                    if (manualDialog == dialog) {
                        manualDialog = null;
                        manualPanel = null;
                    }
                }
            });
            dialog.setVisible(true);
        } catch (IOException | RuntimeException e) {
            if (panel != null) {
                try {
                    panel.close();
                } catch (IOException cleanup) {
                    e.addSuppressed(cleanup);
                }
            }
            showError(model.getMessages().get("manual.failed"), e);
        }
    }

    private void showAbout() {
        DialogSupport.showMessageDialog(this,
                model.getMessages().get("help.about.text"),
                model.getMessages().get("help.about.title"),
                JOptionPane.INFORMATION_MESSAGE, model.getMessages());
    }

    private void showError(String title, Exception error) {
        DialogSupport.showMessageDialog(this,
                ExceptionMessages.describe(error, model.getMessages()), title,
                JOptionPane.ERROR_MESSAGE, model.getMessages());
    }

    private void setStatusKey(String key, Object... arguments) {
        statusKey = key;
        statusArguments = arguments.clone();
        statusLabel.setText(model.getMessages().get(key, statusArguments));
    }

    /** Stops the refresh timer and the machine executor exactly once. */
    @Override
    public void dispose() {
        try {
            if (!closed) {
                closed = true;
                if (runRefreshTimer != null) {
                    runRefreshTimer.stop();
                }
                if (manualDialog != null) {
                    manualDialog.dispose();
                }
                controller.close();
            }
        } finally {
            super.dispose();
        }
    }
}