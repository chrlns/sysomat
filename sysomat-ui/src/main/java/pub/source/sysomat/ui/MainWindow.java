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
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JSplitPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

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
    /** The View menu holding the language, variant and theme submenus. */
    private JMenu viewMenu;
    /** The Help menu holding the manual and about items. */
    private JMenu helpMenu;
    /** Submenu of the View menu selecting the interface language. */
    private JMenu languageMenu;
    /** Submenu of the View menu selecting the colour theme. */
    private JMenu themeMenu;
    /** Submenu of the View menu selecting the visual variant. */
    private JMenu variantMenu;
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
    /** Variant radio button selecting the normal visual variant. */
    private JRadioButtonMenuItem normalVariantItem;
    /** Variant radio button selecting the retro visual variant. */
    private JRadioButtonMenuItem retroVariantItem;
    /** Variant radio button selecting the CRT visual variant. */
    private JRadioButtonMenuItem crtVariantItem;
    /** Help item showing the about dialog. */
    private JMenuItem aboutItem;
    /** Help item opening the manual dialog (accelerator F1). */
    private JMenuItem manualItem;
    /** Dialog showing the manual, or {@code null} while closed. */
    private JDialog manualDialog;
    /** Panel rendering the manual inside the manual dialog. */
    private ManualPanel manualPanel;
    /** CRT-aware content pane of the manual dialog. */
    private CRTContentPanel manualContentPanel;
    /** CRT-aware content pane of the main window. */
    private CRTContentPanel contentPanel;
    /** Helper applying and restoring the visual variants. */
    private final VariantSupport variantSupport = new VariantSupport();
    /** Label showing the status bar text at the window bottom. */
    private JLabel statusLabel;
    /** Views displaying the current machine state. */
    private MachineViews machineViews;
    /** Coordinates editor builds with controller-owned machine changes. */
    private EditorBuildManager editorBuildManager;
    /** Control bar with the execution buttons and tempo slider. */
    private MachineControls controls;
    /** Filterable list of the machine events. */
    private EventPanel eventPanel;
    /** Swing timer periodically refreshing the machine views. */
    private Timer refreshTimer;
    /** Guard flag making {@link #dispose()} clean up exactly once. */
    private boolean closed;

    /** Button group pairing the language radio buttons. */
    private final ButtonGroup languageGroup = new ButtonGroup();
    /** Button group pairing the theme radio buttons. */
    private final ButtonGroup themeGroup = new ButtonGroup();
    /** Button group pairing the variant radio buttons. */
    private final ButtonGroup variantGroup = new ButtonGroup();

    /**
     * Creates the main window around the given view model: builds the
     * menu bar and content, applies all texts and the current visual
     * variant, and registers the model listener that rebinds the views
     * on session changes.
     *
     * @param model the view model this window displays and controls
     */
    public MainWindow(AppModel model) {
        this.model = model;
        this.controller = new MachineController(model.getLoader());
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        buildMenu();
        buildContent();
        applyTexts();
        applyVariant(false);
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
                case AppModel.PROP_THEME -> applyVariant(true);
                case AppModel.PROP_VARIANT -> applyVariant(false);
                default -> {
                    // PROP_SESSION: rebind execution and all machine views
                    controller.setLoader(model.getLoader());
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

        variantMenu = new JMenu();
        normalVariantItem = new JRadioButtonMenuItem();
        retroVariantItem = new JRadioButtonMenuItem();
        crtVariantItem = new JRadioButtonMenuItem();
        variantGroup.add(normalVariantItem);
        variantGroup.add(retroVariantItem);
        variantGroup.add(crtVariantItem);
        variantMenu.add(normalVariantItem);
        variantMenu.add(retroVariantItem);
        variantMenu.add(crtVariantItem);
        viewMenu.add(languageMenu);
        viewMenu.add(variantMenu);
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
            controller.pauseAndWait();
            model.newSession();
            setStatus(model.getMessages().get("status.new"));
        });
        openItem.addActionListener(e -> openSession());
        saveItem.addActionListener(e -> saveSession());
        exitItem.addActionListener(e -> dispose());
        germanItem.addActionListener(e -> model.setLocale(Locale.GERMAN));
        englishItem.addActionListener(e -> model.setLocale(Locale.ENGLISH));
        workbenchItem.addActionListener(e -> model.setTheme(Theme.WORKBENCH));
        phosphorItem.addActionListener(e -> model.setTheme(Theme.PHOSPHOR));
        normalVariantItem.addActionListener(
                e -> model.setVariant(UiVariant.NORMAL));
        retroVariantItem.addActionListener(
                e -> model.setVariant(UiVariant.RETRO));
        crtVariantItem.addActionListener(
                e -> model.setVariant(UiVariant.CRT));
        aboutItem.addActionListener(e -> showAbout());
        manualItem.addActionListener(e -> showManual());
    }

    private JMenuItem accelItem(int keyCode) {
        JMenuItem item = new JMenuItem();
        item.setAccelerator(KeyStroke.getKeyStroke(
                keyCode, InputEvent.CTRL_DOWN_MASK));
        return item;
    }

    private void buildContent() {
        controls = new MachineControls(model, controller);
        machineViews = new MachineViews(model);
        machineViews.setBreakpointHandler(controller::toggleBreakpoint);
        machineViews.setMemoryLabActionHandler(
                new MemoryLabActions(controller, model));
        editorBuildManager = new EditorBuildManager(model, controller,
                machineViews::getEditorModel,
                machineViews::isProgramDocumentSelected,
                machineViews::getSelectedDocumentKind, this::showBuildError,
                () -> {
                    machineViews.getEditorPanel().clearBuildError();
                    setStatus(model.getMessages().get("status.built"));
                });
        machineViews.getEditorPanel().setCheckHandler(this::checkEditorProgram);
        machineViews.getEditorPanel().setModuleHandlers(
                this::installSelectedModule, this::resetSelectedModule);
        controller.setExecutionGuard(this::prepareEditorProgram);
        eventPanel = new EventPanel(model, controller.getEventModel());

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                machineViews, eventPanel);
        split.setResizeWeight(0.75);
        split.setContinuousLayout(true);

        contentPanel = new CRTContentPanel();
        contentPanel.add(controls, BorderLayout.NORTH);
        contentPanel.add(split, BorderLayout.CENTER);
        statusLabel = new JLabel();
        statusLabel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        contentPanel.add(statusLabel, BorderLayout.SOUTH);
        setContentPane(contentPanel);

        refreshTimer = new Timer(100, event -> refreshMachine());
        refreshTimer.setInitialDelay(100);
        refreshTimer.start();
    }

    /** Refreshes machine state under the read lock and Swing state freely. */
    private void refreshMachine() {
        controller.read(machineViews::refresh);
        controls.refresh();
        eventPanel.refresh();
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
            setStatus(model.getMessages().get("build.failed.generic"));
            String detail = e.getMessage() == null ? e.toString() : e.getMessage();
            machineViews.getEditorPanel().showUnpositionedError(detail);
            return false;
        }
    }

    private void checkEditorProgram() {
        try {
            ProgramBuildException error = editorBuildManager.check();
            if (error == null) {
                machineViews.getEditorPanel().showBuildSuccess();
                setStatus(model.getMessages().get("status.checked"));
            } else {
                showBuildError(error);
            }
        } catch (RuntimeException e) {
            String detail = e.getMessage() == null ? e.toString() : e.getMessage();
            machineViews.getEditorPanel().showUnpositionedError(detail);
            setStatus(model.getMessages().get("build.failed.generic"));
        }
    }

    private void showBuildError(ProgramBuildException error) {
        if (error.getLine() > 0 && error.getColumn() > 0) {
            setStatus(model.getMessages().get("build.failed", error.getLine(),
                    error.getColumn()));
        } else {
            setStatus(model.getMessages().get("build.failed.generic"));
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
                    editor.getLanguage(), editor.getSource());
            controller.mutateSync("install page-replacement module",
                    loader -> VictimModuleInstaller.install(loader, module));
            ProjectModel.Document document = machineViews.getSelectedDocument();
            model.moduleInstalled(new ModuleSession.Entry(
                    ProjectModel.Kind.PAGE_REPLACEMENT, document.getName(),
                    editor.getLanguage(), editor.getSource(),
                    module.getSymbols().get(VictimModuleInstaller.VICTIM_FUNCTION),
                    java.util.Set.of()));
            machineViews.getEditorPanel().showModuleInstalled();
            setStatus(model.getMessages().get("status.pageReplacement.installed"));
        } catch (ProgramBuildException e) {
            showBuildError(e);
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    /** GUI-6a: restores the Java page-replacement strategy of the machine. */
    private void resetVictimModule() {
        try {
            controller.mutateSync("reset page-replacement module",
                    VictimModuleInstaller::reset);
            model.moduleReset(ProjectModel.Kind.PAGE_REPLACEMENT);
            machineViews.getEditorPanel().showModuleReset();
            setStatus(model.getMessages().get("status.pageReplacement.reset"));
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
                    .buildModule(editor.getLanguage(), editor.getSource());
            controller.mutateSync("install trap handler module",
                    loader -> model.getTrapModuleInstaller().install(loader, module));
            ProjectModel.Document document = machineViews.getSelectedDocument();
            model.moduleInstalled(new ModuleSession.Entry(
                    ProjectModel.Kind.TRAP_HANDLER, document.getName(),
                    editor.getLanguage(), editor.getSource(), -1,
                    module.getVectors()));
            machineViews.getEditorPanel().showModuleInstalled();
            setStatus(model.getMessages().get("status.trapHandler.installed"));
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
            setStatus(model.getMessages().get("status.trapHandler.reset"));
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
                    editor.getLanguage(), editor.getSource());
            controller.mutateSync("install scheduler module",
                    loader -> SchedulerModuleInstaller.install(loader, module));
            ProjectModel.Document document = machineViews.getSelectedDocument();
            model.moduleInstalled(new ModuleSession.Entry(
                    ProjectModel.Kind.SCHEDULER, document.getName(),
                    editor.getLanguage(), editor.getSource(),
                    module.getSymbols().get(SchedulerModuleInstaller.PICK_FUNCTION),
                    java.util.Set.of()));
            machineViews.getEditorPanel().showModuleInstalled();
            setStatus(model.getMessages().get("status.scheduler.installed"));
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
            setStatus(model.getMessages().get("status.scheduler.reset"));
        } catch (RuntimeException e) {
            installFailed(e);
        }
    }

    private void installFailed(RuntimeException failure) {
        setStatus(model.getMessages().get("status.moduleActionFailed"));
        String detail = failure.getMessage() == null
                ? failure.toString() : failure.getMessage();
        machineViews.getEditorPanel().showUnpositionedError(detail);
    }

    /** Re-reads every visible string from the current messages. */
    private void applyTexts() {
        Messages messages = model.getMessages();
        setTitle(messages.get("app.title"));
        fileMenu.setText(messages.get("menu.file"));
        viewMenu.setText(messages.get("menu.view"));
        helpMenu.setText(messages.get("menu.help"));
        manualItem.setText(messages.get("help.manual"));
        manualItem.setToolTipText(messages.get("help.manual.tip"));
        languageMenu.setText(messages.get("view.language"));
        themeMenu.setText(messages.get("view.theme"));
        variantMenu.setText(messages.get("view.variant"));
        newItem.setText(messages.get("file.new"));
        newItem.setToolTipText(messages.get("file.new.tip"));
        openItem.setText(messages.get("file.open"));
        saveItem.setText(messages.get("file.save"));
        exitItem.setText(messages.get("file.exit"));
        germanItem.setText(messages.get("view.language.de"));
        englishItem.setText(messages.get("view.language.en"));
        workbenchItem.setText(messages.get("view.theme.workbench"));
        phosphorItem.setText(messages.get("view.theme.phosphor"));
        normalVariantItem.setText(messages.get("view.variant.normal"));
        retroVariantItem.setText(messages.get("view.variant.retro"));
        crtVariantItem.setText(messages.get("view.variant.crt"));
        aboutItem.setText(messages.get("help.about"));
        boolean german = Locale.GERMAN.equals(model.getLocale());
        germanItem.setSelected(german);
        englishItem.setSelected(!german);
        workbenchItem.setSelected(model.getTheme() == Theme.WORKBENCH);
        phosphorItem.setSelected(model.getTheme() == Theme.PHOSPHOR);
        normalVariantItem.setSelected(model.getVariant() == UiVariant.NORMAL);
        retroVariantItem.setSelected(model.getVariant() == UiVariant.RETRO);
        crtVariantItem.setSelected(model.getVariant() == UiVariant.CRT);
        machineViews.applyTexts();
        controls.applyTexts();
        eventPanel.applyTexts();
        setStatus(messages.get("status.ready"));
    }

    /** Reapplies the current variant and optionally the colour theme. */
    private void applyVariant(boolean installTheme) {
        workbenchItem.setSelected(model.getTheme() == Theme.WORKBENCH);
        phosphorItem.setSelected(model.getTheme() == Theme.PHOSPHOR);
        normalVariantItem.setSelected(
                model.getVariant() == UiVariant.NORMAL);
        retroVariantItem.setSelected(
                model.getVariant() == UiVariant.RETRO);
        crtVariantItem.setSelected(
                model.getVariant() == UiVariant.CRT);
        variantSupport.restore();
        if (installTheme) {
            Themes.apply(model.getTheme());
            SwingUtilities.updateComponentTreeUI(this);
            if (manualDialog != null) {
                SwingUtilities.updateComponentTreeUI(manualDialog);
            }
        }
        variantSupport.apply(this, model.getVariant());
        if (machineViews != null) {
            machineViews.applyVariant();
        }
        if (getJMenuBar() != null) {
            variantSupport.apply(getJMenuBar(), model.getVariant());
        }
        if (manualDialog != null) {
            variantSupport.apply(manualDialog, model.getVariant());
        }
        if (contentPanel != null) {
            contentPanel.setCrtEnabled(model.getVariant() == UiVariant.CRT);
        }
        if (manualContentPanel != null) {
            manualContentPanel.setCrtEnabled(
                    model.getVariant() == UiVariant.CRT);
        }
        revalidate();
        repaint();
        if (manualDialog != null) {
            manualDialog.revalidate();
            manualDialog.repaint();
        }
    }

    private void openSession() {
        JFileChooser chooser = createChooser();
        chooser.setDialogTitle(model.getMessages().get("dialog.open.title"));
        chooser.setCurrentDirectory(
                model.getFileDialogModel().getOpenDirectory());
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            try {
                byte[] data = SessionStore.read(file);
                controller.pauseAndWait();
                model.loadSession(data);
                model.getFileDialogModel().rememberOpenedFile(file);
                setStatus(model.getMessages().get("status.loaded",
                        file.getName()));
            } catch (IOException | RuntimeException e) {
                setStatus(model.getMessages().get("status.failed",
                        file.getName()));
                showError(model.getMessages().get("dialog.open.title"), e);
            }
        }
    }

    private void saveSession() {
        JFileChooser chooser = createChooser();
        chooser.setDialogTitle(model.getMessages().get("dialog.save.title"));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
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
                setStatus(model.getMessages().get("status.saved",
                        file.getName()));
            } catch (IOException | RuntimeException e) {
                setStatus(model.getMessages().get("status.saveFailed",
                        file.getName()));
                showError(model.getMessages().get("dialog.save.title"), e);
            }
        }
    }

    private JFileChooser createChooser() {
        JFileChooser chooser = new JFileChooser();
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
            panel = new ManualPanel(model.getMessages());
            final ManualPanel openedPanel = panel;
            JDialog dialog = new JDialog(this,
                    model.getMessages().get("manual.title"), false);
            manualPanel = panel;
            manualDialog = dialog;
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            CRTContentPanel content = new CRTContentPanel();
            content.add(panel, BorderLayout.CENTER);
            dialog.setContentPane(content);
            manualContentPanel = content;
            variantSupport.apply(dialog, model.getVariant());
            content.setCrtEnabled(model.getVariant() == UiVariant.CRT);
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
                        manualContentPanel = null;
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
        JOptionPane.showMessageDialog(this,
                model.getMessages().get("help.about.text"),
                model.getMessages().get("help.about.title"),
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void showError(String title, Exception error) {
        JOptionPane.showMessageDialog(this, String.valueOf(error.getMessage()),
                title, JOptionPane.ERROR_MESSAGE);
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
    }

    /** Stops the refresh timer and the machine executor exactly once. */
    @Override
    public void dispose() {
        try {
            if (!closed) {
                closed = true;
                if (refreshTimer != null) {
                    refreshTimer.stop();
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