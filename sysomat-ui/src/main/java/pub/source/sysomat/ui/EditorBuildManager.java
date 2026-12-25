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

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import pub.source.sysomat.lang.Loader;

/**
 * Coordinates the GUI-3 editor build with the machine controller. Building
 * happens without the machine write lock; only a successful build pauses and
 * replaces the current machine. A source error is reported and cancels the
 * requested Step/Start without changing the old loader. GUI-4 rejects
 * Step/Start for OS-component documents until their installation phase.
 *
 * <p>GUI-4 supplies the currently selected project document through a
 * supplier. The fixed-model constructor remains available for the original
 * GUI-3 tests and callers.</p>
 *
 * <p>The explicit Check action routes by the selected document kind
 * (GUI-5/GUI-6a/GUI-6b): a program is checked as a program, while scheduler,
 * page-replacement and trap-handler documents are checked with the same
 * module build that Install uses, so a valid module without a {@code main}
 * function passes and a missing module function or label fails with its
 * positioned error. Callers that supply no kind keep the original
 * program-only behaviour.</p>
 *
 * <p>For a program build, installed OS modules are rebuilt from their
 * installation-time sources into the same private candidate loader. Publication
 * happens only after every module is active; a module error therefore has the
 * same atomic behavior as a program source error.</p>
 */
final class EditorBuildManager {

    private final AppModel model;
    private final MachineController controller;
    private final Supplier<ProgramEditorModel> editorSupplier;
    /** Whether the selected document is a user program that may be loaded. */
    private final BooleanSupplier programDocument;
    /** The kind of the selected document, routing the explicit Check. */
    private final Supplier<ProjectModel.Kind> kindSupplier;
    private final Consumer<ProgramBuildException> errorHandler;
    private final Runnable builtHandler;

    EditorBuildManager(AppModel model, MachineController controller,
            ProgramEditorModel editor,
            Consumer<ProgramBuildException> errorHandler,
            Runnable builtHandler) {
        this(model, controller, fixedEditor(editor), errorHandler, builtHandler);
    }

    private static Supplier<ProgramEditorModel> fixedEditor(
            ProgramEditorModel editor) {
        if (editor == null) {
            throw new IllegalArgumentException("editor must not be null");
        }
        return () -> editor;
    }

    EditorBuildManager(AppModel model, MachineController controller,
            Supplier<ProgramEditorModel> editorSupplier,
            Consumer<ProgramBuildException> errorHandler,
            Runnable builtHandler) {
        this(model, controller, editorSupplier, () -> true,
                errorHandler, builtHandler);
    }

    EditorBuildManager(AppModel model, MachineController controller,
            Supplier<ProgramEditorModel> editorSupplier,
            BooleanSupplier programDocument,
            Consumer<ProgramBuildException> errorHandler,
            Runnable builtHandler) {
        this(model, controller, editorSupplier, programDocument,
                () -> ProjectModel.Kind.PROGRAM, errorHandler, builtHandler);
    }

    EditorBuildManager(AppModel model, MachineController controller,
            Supplier<ProgramEditorModel> editorSupplier,
            BooleanSupplier programDocument,
            Supplier<ProjectModel.Kind> kindSupplier,
            Consumer<ProgramBuildException> errorHandler,
            Runnable builtHandler) {
        if (model == null || controller == null || editorSupplier == null
                || programDocument == null || kindSupplier == null
                || errorHandler == null || builtHandler == null) {
            throw new IllegalArgumentException("arguments must not be null");
        }
        this.model = model;
        this.controller = controller;
        this.editorSupplier = editorSupplier;
        this.programDocument = programDocument;
        this.kindSupplier = kindSupplier;
        this.errorHandler = errorHandler;
        this.builtHandler = builtHandler;
    }

    private ProgramEditorModel editor() {
        ProgramEditorModel editor = editorSupplier.get();
        if (editor == null) {
            throw new IllegalStateException("selected editor model is null");
        }
        return editor;
    }

    private ProjectModel.Kind kind() {
        ProjectModel.Kind kind = kindSupplier.get();
        return kind == null ? ProjectModel.Kind.PROGRAM : kind;
    }

    /**
     * Rejects a source language that the selected module type cannot install.
     * Scheduler and page-replacement modules are SysC-only; programs and trap
     * handlers accept both supported languages. The error has no source
     * position because the language applies to the whole document.
     *
     * @param kind the selected document kind, not {@code null}
     * @param language the editor source language
     * @param messages the active interface texts, not {@code null}
     * @throws ProgramBuildException if the module type requires SysC
     */
    static void requireSupportedLanguage(ProjectModel.Kind kind,
            ProgramEditorModel.Language language, Messages messages)
            throws ProgramBuildException {
        if ((kind == ProjectModel.Kind.SCHEDULER
                || kind == ProjectModel.Kind.PAGE_REPLACEMENT)
                && language != ProgramEditorModel.Language.SYSC) {
            throw new ProgramBuildException(0, 0,
                    messages.get("editor.module.syscOnly"), null);
        }
    }

    /**
     * Checks the current editor source without loading or running a machine.
     * The check matches the selected document kind: programs go through
     * {@link ProgramBuilder#check}, module documents through the build
     * method of their installer, so module-specific requirements (the
     * {@code sched_pick} function, the {@code page_victim} function, the
     * {@code interrupt_<vector>} labels) are validated as well.
     *
     * @return {@code null} on success, otherwise the build error; a
     *         document-wide error has line and column {@code 0}
     */
    ProgramBuildException check() {
        ProgramEditorModel editor = editor();
        try {
            ProjectModel.Kind kind = kind();
            Messages messages = model.getMessages();
            requireSupportedLanguage(kind, editor.getLanguage(), messages);
            switch (kind) {
                case SCHEDULER -> SchedulerModuleInstaller.buildModule(
                        editor.getLanguage(), editor.getSource(), messages);
                case PAGE_REPLACEMENT -> VictimModuleInstaller.buildModule(
                        editor.getLanguage(), editor.getSource(), messages);
                case TRAP_HANDLER -> TrapModuleInstaller.buildModule(
                        editor.getLanguage(), editor.getSource(), messages);
                case PROGRAM -> ProgramBuilder.check(
                        editor.getLanguage(), editor.getSource());
            }
            return null;
        } catch (ProgramBuildException e) {
            return e;
        }
    }

    /**
     * Prepares a changed editor program for Step/Start. Installed modules are
     * rebuilt into the candidate before the old machine is paused or replaced.
     *
     * @return {@code true} when the requested action may proceed
     */
    boolean prepare() {
        if (!programDocument.getAsBoolean()) {
            errorHandler.accept(new ProgramBuildException(1, 1,
                    model.getMessages().get("editor.component.notProgram"), null));
            return false;
        }
        ProgramEditorModel editor = editor();
        if (!editor.isBuildRequired()) {
            return true;
        }
        ProgramBuilder.Configuration configuration = controller.readValue(
                () -> ProgramBuilder.configurationOf(model.getLoader()));
        Loader built;
        List<ModuleSession.Entry> rebuiltModules;
        try {
            built = ProgramBuilder.build(editor.getLanguage(),
                    editor.getSource(), configuration);
            rebuiltModules = ModuleSession.rebuild(built,
                    model.getActiveModules(), model.getTrapModuleInstaller(),
                    model.getMessages());
        } catch (ProgramBuildException e) {
            errorHandler.accept(e);
            return false;
        } catch (RuntimeException e) {
            String detail = e.getMessage() == null ? e.toString()
                    : e.getMessage();
            errorHandler.accept(new ProgramBuildException(0, 0, detail, e));
            return false;
        }
        controller.pauseAndWait();
        model.replaceMachine(built, rebuiltModules);
        editor.markBuilt();
        builtHandler.run();
        return true;
    }
}
