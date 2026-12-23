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

import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.MachineSnapshot;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The view model of the main window (task T7.1). It holds the current
 * interface language, colour theme, visual variant and machine session and is
 * the single place the Swing layer reads from. All logic here is headless,
 * so the behaviour is unit-testable without a display (AGENTS.md
 * section 7: UI logic lives in testable view models).
 *
 * <p>A "session" is a machine snapshot (task T5.4) together with the
 * view settings language, theme and visual variant and, since GUI-6, the
 * project documents and installed OS-module records; {@link SessionStore}
 * serialises them to and from bytes. The model also retains the session's
 * initial machine and module baseline so Reset can restore them without
 * resetting language, theme, variant, editor texts or the user's breakpoints.</p>
 */
public class AppModel {

    /** Property name of a language change. */
    public static final String PROP_LOCALE = "locale";
    /** Property name of a theme change. */
    public static final String PROP_THEME = "theme";
    /** Property name of a visual surface variant change. */
    public static final String PROP_VARIANT = "variant";
    /** Property name of a new or restored machine session. */
    public static final String PROP_SESSION = "session";

    /**
     * The small program a fresh machine starts with, so the machine
     * views of task T7.2 have content to show. Six instructions in
     * {@code .text} and one dword in {@code .data}; the entry point is
     * the first instruction. The final jump repeats the whole program so
     * task T7.3 has visible register and event changes during Run.
     * Shared with the tests via {@link TestMachines}.
     */
    static final String SAMPLE_SOURCE = "section .text\n"
            + "start:\n"
            + "    mov eax, 10\n"
            + "    mov ebx, 20\n"
            + "    add eax, ebx\n"
            + "    sub eax, 5\n"
            + "    mov [total], eax\n"
            + "spin:\n"
            + "    jmp start\n"
            + "section .data\n"
            + "total:\n"
            + "    dd 0\n";

    private final PropertyChangeSupport support =
            new PropertyChangeSupport(this);

    private Messages messages;
    private Theme theme;
    private UiVariant variant = UiVariant.NORMAL;
    private Loader loader;
    private byte[] initialMachine;
    private volatile Integer framePoolFrames;
    private volatile ReplacementStrategy replacementStrategy =
            ReplacementStrategy.FIFO;
    /** Project documents shared with the Swing project tree and editor. */
    private final ProjectModel projectModel;
    /** Starting directory shared by all file-open dialogs. */
    private final FileDialogModel fileDialogModel = new FileDialogModel();
    /** Installer whose per-loader trap bookkeeping survives session restore. */
    private final TrapModuleInstaller trapModuleInstaller =
            new TrapModuleInstaller();
    /** Currently installed modules, keyed by component kind. */
    private final EnumMap<ProjectModel.Kind, ModuleSession.Entry> activeModules =
            new EnumMap<>(ProjectModel.Kind.class);
    /** Module configuration of the reset baseline. */
    private EnumMap<ProjectModel.Kind, ModuleSession.Entry> initialModules =
            new EnumMap<>(ProjectModel.Kind.class);

    /**
     * Creates a model with the JVM default language, a light theme and
     * a fresh machine.
     */
    public AppModel() {
        this(Locale.getDefault(), Theme.WORKBENCH, null);
    }

    /**
     * Creates a model with a preferred language and theme.
     *
     * @param locale the preferred interface language, normalised by
     *        {@link Messages#normalize(Locale)}
     * @param theme  the initial colour theme, {@code null} selects
     *        {@link Theme#WORKBENCH}
     */
    public AppModel(Locale locale, Theme theme) {
        this(locale, theme, null);
    }

    /**
     * Creates a model around an existing machine; used by tests and by
     * callers that bring their own loader.
     *
     * @param locale the preferred interface language, normalised
     * @param theme  the initial colour theme, {@code null} selects
     *        {@link Theme#WORKBENCH}
     * @param loader the machine of the first session, {@code null}
     *        creates a fresh default loader
     */
    public AppModel(Locale locale, Theme theme, Loader loader) {
        this.messages = Messages.forLocale(locale);
        this.theme = theme == null ? Theme.WORKBENCH : theme;
        this.loader = loader == null ? createDefaultLoader() : loader;
        this.projectModel = new ProjectModel(
                this.messages.get("project.initialProgram"));
        if (this.loader.getFramePool() != null) {
            framePoolFrames = this.loader.getFramePool().getCapacity();
            replacementStrategy = this.loader.getPageFaultHandler()
                    .getReplacementStrategy();
        }
        initialMachine = MachineSnapshot.saveForSession(this.loader);
    }

    /**
     * Creates the machine of a fresh session: an empty loader with the
     * sample program ({@link #SAMPLE_SOURCE}) loaded, so the machine
     * views have something to display. A sample that fails to assemble
     * or load must never crash the application (AGENTS.md section 3.3);
     * the views then simply show an empty address space.
     *
     * @return a new machine with the sample program loaded
     */
    private static Loader createDefaultLoader() {
        Loader loader = new Loader();
        try {
            loader.load(new Assembler().assemble(SAMPLE_SOURCE));
        } catch (AssemblerException | RuntimeException e) {
            System.err.println("Sys-O-Mat: the sample program could not "
                    + "be loaded: " + e);
        }
        return loader;
    }

    /**
     * Returns the interface messages of the current language.
     *
     * @return the current interface messages
     */
    public Messages getMessages() {
        return messages;
    }

    /**
     * Returns the current interface language.
     *
     * @return the current interface language (normalised)
     */
    public Locale getLocale() {
        return messages.getLocale();
    }

    /**
     * Switches the interface language at runtime (task T7.1: language
     * change without restart). Fires {@link #PROP_LOCALE} when the
     * normalised language actually changes.
     *
     * @param locale the preferred language, normalised
     */
    public void setLocale(Locale locale) {
        Locale previous = getLocale();
        Messages next = Messages.forLocale(locale);
        if (next.getLocale().equals(previous)) {
            return;
        }
        this.messages = next;
        support.firePropertyChange(PROP_LOCALE, previous,
                next.getLocale());
    }

    /**
     * Returns the current colour theme.
     *
     * @return the current colour theme
     */
    public Theme getTheme() {
        return theme;
    }

    /**
     * Switches the colour theme. Fires {@link #PROP_THEME} when the
     * theme actually changes.
     *
     * @param theme the new theme, {@code null} selects
     *        {@link Theme#WORKBENCH}
     */
    public void setTheme(Theme theme) {
        Theme next = theme == null ? Theme.WORKBENCH : theme;
        Theme previous = this.theme;
        if (previous == next) {
            return;
        }
        this.theme = next;
        support.firePropertyChange(PROP_THEME, previous, next);
    }

    /**
     * Returns the current visual surface variant.
     *
     * @return the current visual surface variant
     */
    public UiVariant getVariant() {
        return variant;
    }

    /**
     * Switches the visual surface variant without restarting the machine.
     * Fires {@link #PROP_VARIANT} when the variant actually changes.
     *
     * @param variant the new variant, {@code null} selects
     *        {@link UiVariant#NORMAL}
     */
    public void setVariant(UiVariant variant) {
        UiVariant next = variant == null ? UiVariant.NORMAL : variant;
        UiVariant previous = this.variant;
        if (previous == next) {
            return;
        }
        this.variant = next;
        support.firePropertyChange(PROP_VARIANT, previous, next);
    }

    /**
     * Returns the machine of the current session.
     *
     * @return the machine of the current session, never {@code null}
     */
    public Loader getLoader() {
        return loader;
    }

    /** @return the project shared with the Swing views */
    ProjectModel getProjectModel() {
        return projectModel;
    }

    /** @return the starting-directory memory shared by open dialogs */
    FileDialogModel getFileDialogModel() {
        return fileDialogModel;
    }

    /** @return the trap installer shared with the main window */
    TrapModuleInstaller getTrapModuleInstaller() {
        return trapModuleInstaller;
    }

    /**
     * Records a successfully installed module without changing the machine.
     * The runtime address and vector set come from the validated build.
     *
     * @param entry installed module description
     */
    void moduleInstalled(ModuleSession.Entry entry) {
        if (entry == null) {
            throw new IllegalArgumentException("entry must not be null");
        }
        activeModules.put(entry.getKind(), entry.copy());
    }

    /** Removes the active-module record of one component kind. */
    void moduleReset(ProjectModel.Kind kind) {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        activeModules.remove(kind);
    }

    /** @return an immutable ordered snapshot of active module entries */
    List<ModuleSession.Entry> getActiveModules() {
        return moduleList(activeModules);
    }

    private static List<ModuleSession.Entry> moduleList(
            Map<ProjectModel.Kind, ModuleSession.Entry> modules) {
        List<ModuleSession.Entry> result = new ArrayList<>();
        for (ProjectModel.Kind kind : ProjectModel.Kind.values()) {
            ModuleSession.Entry entry = modules.get(kind);
            if (entry != null) {
                result.add(entry.copy());
            }
        }
        return List.copyOf(result);
    }

    private static EnumMap<ProjectModel.Kind, ModuleSession.Entry> copyModules(
            Map<ProjectModel.Kind, ModuleSession.Entry> source) {
        EnumMap<ProjectModel.Kind, ModuleSession.Entry> copy =
                new EnumMap<>(ProjectModel.Kind.class);
        for (Map.Entry<ProjectModel.Kind, ModuleSession.Entry> entry
                : source.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().copy());
        }
        return copy;
    }

    private Loader restoreWithModules(byte[] snapshot,
            List<ModuleSession.Entry> modules) {
        Loader restored = MachineSnapshot.restore(snapshot);
        for (ModuleSession.Entry module : modules) {
            ModuleSession.restore(restored, module, trapModuleInstaller);
        }
        return restored;
    }

    private void captureInitialState() {
        initialMachine = MachineSnapshot.saveForSession(loader);
        initialModules = copyModules(activeModules);
    }

    /**
     * Whether the current machine can be rebuilt with a new frame pool
     * (task T8.2), that is, whether retained programs exist.
     *
     * @return whether the current machine can be rebuilt with a new pool
     */
    public boolean canConfigureMemory() {
        return loader.hasRetainedPrograms();
    }

    /**
     * Returns the configured frame-pool capacity.
     *
     * @return the configured pool frames, 0 when pooling is disabled
     */
    public int getFramePoolFrames() {
        return framePoolFrames == null ? 0 : framePoolFrames;
    }

    /**
     * Returns the selected Java page-replacement strategy.
     *
     * @return the selected Java replacement strategy
     */
    public ReplacementStrategy getReplacementStrategy() {
        return replacementStrategy;
    }

    /**
     * Changes the Java strategy without rebuilding the machine. The
     * caller serializes this through the controller; without a pool the
     * selection is retained for the next explicit pool configuration.
     *
     * @param strategy the new strategy, not {@code null}
     */
    public void setReplacementStrategy(ReplacementStrategy strategy) {
        if (strategy == null) {
            throw new IllegalArgumentException("strategy must not be null");
        }
        replacementStrategy = strategy;
        if (loader.getPageFaultHandler() != null) {
            loader.getPageFaultHandler().setReplacementStrategy(strategy);
        }
    }

    /**
     * Rebuilds the retained programs with a new pool size (task T8.2).
     * Language, theme, visual variant and breakpoints survive; machine state
     * starts over.
     * Fires {@link #PROP_SESSION}.
     *
     * @param frameCount the new pool capacity, at least 1
     * @param strategy   the initial replacement strategy
     */
    public void configureMemory(int frameCount,
            ReplacementStrategy strategy) {
        Loader previous = loader;
        List<Integer> breakpoints = previous.getCpu().getBreakpoints();
        Loader rebuilt = previous.rebuildWithFramePool(frameCount, strategy);
        rebuilt.getCpu().restoreBreakpoints(breakpoints);
        loader = rebuilt;
        framePoolFrames = frameCount;
        replacementStrategy = strategy;
        // A pool rebuild creates a fresh loader and therefore drops guest
        // modules. Keep the project documents, but start with no active or
        // baseline modules until the user installs them again.
        activeModules.clear();
        captureInitialState();
        support.firePropertyChange(PROP_SESSION, previous, rebuilt);
    }

    /**
     * Installs a successfully built fresh machine as the current session.
     * The editor and its source text are deliberately not changed here.
     * Fires {@link #PROP_SESSION} so the controller and all views rebind.
     *
     * @param newLoader the built machine, not {@code null}
     */
    public void replaceMachine(Loader newLoader) {
        if (newLoader == null) {
            throw new IllegalArgumentException("newLoader must not be null");
        }
        Loader previous = this.loader;
        this.loader = newLoader;
        activeModules.clear();
        captureInitialState();
        this.framePoolFrames = newLoader.getFramePool() == null ? null
                : newLoader.getFramePool().getCapacity();
        this.replacementStrategy = newLoader.getPageFaultHandler() == null
                ? ReplacementStrategy.FIFO
                : newLoader.getPageFaultHandler().getReplacementStrategy();
        support.firePropertyChange(PROP_SESSION, previous, newLoader);
    }

    /**
     * Starts a new session with a fresh machine. Fires
     * {@link #PROP_SESSION}.
     */
    public void newSession() {
        Loader previous = this.loader;
        framePoolFrames = null;
        replacementStrategy = ReplacementStrategy.FIFO;
        this.loader = createDefaultLoader();
        activeModules.clear();
        projectModel.reset(messages.get("project.initialProgram"));
        captureInitialState();
        support.firePropertyChange(PROP_SESSION, previous, this.loader);
    }

    /**
     * Restores the machine and installed modules to the last saved, loaded,
     * or created session baseline (tasks T7.3 and GUI-6). Language, theme,
     * visual variant, current editor texts, and the user's breakpoints are
     * control settings and deliberately remain unchanged.
     * Fires {@link #PROP_SESSION} so the controller and all views rebind to
     * the restored machine.
     */
    public void resetMachine() {
        Loader previous = this.loader;
        List<Integer> breakpoints = previous.getCpu().getBreakpoints();
        Loader restored = restoreWithModules(initialMachine,
                moduleList(initialModules));
        restored.getCpu().restoreBreakpoints(breakpoints);
        this.loader = restored;
        activeModules.clear();
        activeModules.putAll(copyModules(initialModules));
        framePoolFrames = restored.getFramePool() == null ? null
                : restored.getFramePool().getCapacity();
        replacementStrategy = restored.getPageFaultHandler() == null
                ? ReplacementStrategy.FIFO
                : restored.getPageFaultHandler().getReplacementStrategy();
        support.firePropertyChange(PROP_SESSION, previous, this.loader);
    }

    /**
     * Serialises the current session: machine snapshot, project documents,
     * installed modules, and the view settings language, theme and variant.
     * Saving also establishes the reset baseline.
     *
     * @return the session bytes
     */
    public byte[] saveSession() {
        byte[] snapshot = MachineSnapshot.saveForSession(loader);
        // Saving also establishes the reset baseline: reset returns to the
        // last saved (or loaded/created) machine and module configuration,
        // while the current editor texts remain untouched.
        initialMachine = snapshot;
        initialModules = copyModules(activeModules);
        return SessionStore.saveProject(getLocale(), getTheme(), getVariant(),
                snapshot, projectModel, getActiveModules());
    }

    /**
     * Restores a session: machine, project documents, installed modules,
     * language, theme and visual variant. Fires {@link #PROP_SESSION}
     * before {@link #PROP_THEME}, {@link #PROP_VARIANT} and
     * {@link #PROP_LOCALE} as appropriate, so views rebind replaced project
     * documents before locale-driven retexting.
     *
     * @param data the session bytes from {@link #saveSession()}
     * @throws IllegalArgumentException if the data is malformed or of
     *         an unknown version
     */
    public void loadSession(byte[] data) {
        SessionStore.SessionData restored = SessionStore.load(data);
        Loader previousLoader = this.loader;
        Theme previousTheme = this.theme;
        UiVariant previousVariant = this.variant;
        Locale previousLocale = getLocale();

        Loader restoredLoader = restoreWithModules(restored.getSnapshot(),
                restored.getModules());
        if (!restored.getDocuments().isEmpty()) {
            projectModel.replaceWith(restored.getDocuments(),
                    restored.getSelectedDocumentIndex());
        }
        this.loader = restoredLoader;
        this.initialMachine = restored.getSnapshot();
        activeModules.clear();
        for (ModuleSession.Entry module : restored.getModules()) {
            activeModules.put(module.getKind(), module.copy());
        }
        initialModules = copyModules(activeModules);
        framePoolFrames = restoredLoader.getFramePool() == null ? null
                : restoredLoader.getFramePool().getCapacity();
        replacementStrategy = restoredLoader.getPageFaultHandler() == null
                ? ReplacementStrategy.FIFO
                : restoredLoader.getPageFaultHandler()
                        .getReplacementStrategy();
        this.theme = restored.getTheme();
        this.variant = restored.getVariant() == null
                ? UiVariant.NORMAL : restored.getVariant();
        this.messages = Messages.forLocale(restored.getLocale());

        // Project replacement invalidates the views' read-only document
        // references. Rebind first; otherwise a locale event can retexture
        // those stale references before PROP_SESSION refreshes them.
        support.firePropertyChange(PROP_SESSION, previousLoader,
                this.loader);
        if (previousTheme != this.theme) {
            support.firePropertyChange(PROP_THEME, previousTheme,
                    this.theme);
        }
        if (previousVariant != this.variant) {
            support.firePropertyChange(PROP_VARIANT, previousVariant,
                    this.variant);
        }
        if (!previousLocale.equals(getLocale())) {
            support.firePropertyChange(PROP_LOCALE, previousLocale,
                    getLocale());
        }
    }

    /**
     * Registers a listener for language, theme, variant and session changes.
     *
     * @param listener the listener to add
     */
    public void addPropertyChangeListener(
            PropertyChangeListener listener) {
        support.addPropertyChangeListener(listener);
    }

    /**
     * Removes a previously registered listener.
     *
     * @param listener the listener to remove
     */
    public void removePropertyChangeListener(
            PropertyChangeListener listener) {
        support.removePropertyChangeListener(listener);
    }
}