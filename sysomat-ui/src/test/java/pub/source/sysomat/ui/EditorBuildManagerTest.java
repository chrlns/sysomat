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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.lang.Loader;

/** Tests for the GUI-3 editor-build/controller coordination. */
class EditorBuildManagerTest {

    @Test
    @DisplayName("a successful build replaces the machine and clears build demand")
    void successfulBuildReplacesMachine() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "old");
        List<ProgramBuildException> errors = new ArrayList<>();
        AtomicInteger built = new AtomicInteger();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, editor, errors::add, built::incrementAndGet);

            assertTrue(manager.prepare());
            assertSame(old, model.getLoader());
            assertEquals(0, built.get());

            old.getCpu().step();
            long oldTime = old.getCpu().getLogicalTime();
            editor.setSource("section .text\nstart:\n"
                    + "    mov eax, 1\n    mov ebx, 42\n    int 0x80\n");
            assertTrue(manager.prepare());

            assertNotSame(old, model.getLoader());
            assertFalse(editor.isBuildRequired());
            assertEquals(1, built.get());
            assertTrue(errors.isEmpty());
            assertEquals(oldTime, old.getCpu().getLogicalTime());
            Process process = model.getLoader().getKernel().getRunning();
            model.getLoader().getCpu().run(20);
            assertEquals(42, process.getExitCode());
        }
    }

    @Test
    @DisplayName("check compiles without replacing or loading the current machine")
    void checkDoesNotReplaceMachine() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "old");
        editor.setSource("section .text\nstart: nop\n");
        List<ProgramBuildException> errors = new ArrayList<>();
        AtomicInteger built = new AtomicInteger();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, editor, errors::add, built::incrementAndGet);

            assertEquals(null, manager.check());

            assertSame(old, model.getLoader());
            assertTrue(editor.isBuildRequired());
            assertEquals(0, built.get());
            assertTrue(errors.isEmpty());
        }
    }

    @Test
    @DisplayName("a build error keeps the old loader and reports its position")
    void failedBuildKeepsOldMachine() throws Exception {
        Loader old = TestMachines.sampleLoader();
        old.getCpu().step();
        long oldTime = old.getCpu().getLogicalTime();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "old");
        List<ProgramBuildException> errors = new ArrayList<>();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, editor, errors::add, () -> { });
            editor.setSource("section .text\nstart:\n    mov eax, missing\n");

            assertEquals(3, manager.check().getLine());
            assertFalse(manager.prepare());

            assertSame(old, model.getLoader());
            assertTrue(editor.isBuildRequired());
            assertEquals(oldTime, old.getCpu().getLogicalTime());
            assertEquals(1, errors.size());
            assertEquals(3, errors.get(0).getLine());
            assertEquals(1, errors.get(0).getColumn());

            controller.step();
            controller.awaitIdle();
            assertEquals(oldTime + 1, old.getCpu().getLogicalTime());
        }
    }

    @Test
    @DisplayName("an OS component document is never loaded as a user program")
    void nonProgramDocumentIsNotLoaded() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        editor.requestBuild();
        AtomicBoolean program = new AtomicBoolean(false);
        List<ProgramBuildException> errors = new ArrayList<>();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, program::get, errors::add,
                    () -> { });

            assertFalse(manager.prepare());

            assertSame(old, model.getLoader());
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).getDetail().contains("Modul installieren"),
                    "the hint names the Install-module action, not a later phase");
        }
    }

    @Test
    @DisplayName("the supplier builds the currently selected project document")
    void supplierFollowsSelectedDocument() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel first = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "old");
        ProgramEditorModel second = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER,
                "section .text\nstart:\n"
                        + "    mov eax, 1\n    mov ebx, 42\n    int 0x80\n");
        second.requestBuild();
        AtomicReference<ProgramEditorModel> selected =
                new AtomicReference<>(first);
        AtomicInteger built = new AtomicInteger();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, selected::get, error -> { },
                    built::incrementAndGet);

            selected.set(second);
            assertEquals(null, manager.check());
            assertTrue(manager.prepare());

            assertNotSame(old, model.getLoader());
            assertFalse(second.isBuildRequired());
            assertEquals(1, built.get());
        }
    }

    @Test
    @DisplayName("check accepts a valid scheduler module that has no main function")
    void checkAcceptsSchedulerModuleWithoutMain() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC, String.join("\n",
                        "__kernel int sched_pick(int current, int* ready, int n) {",
                        "    return current;",
                        "}"));
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false,
                    () -> ProjectModel.Kind.SCHEDULER, error -> { }, () -> { });

            // The generic program check rejects the module because it has
            // no main function; the routed module check must accept it.
            assertThrows(ProgramBuildException.class, () -> ProgramBuilder
                    .check(editor.getLanguage(), editor.getSource()));
            assertNull(manager.check());
            assertSame(old, model.getLoader());
        }
    }

    @Test
    @DisplayName("check accepts a valid page-replacement module without main")
    void checkAcceptsVictimModuleWithoutMain() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC, String.join("\n",
                        "__kernel int page_victim(int n, int* page, int* loaded_at,",
                        "        int* last_access, int* accessed) {",
                        "    return 0;",
                        "}"));
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false,
                    () -> ProjectModel.Kind.PAGE_REPLACEMENT,
                    error -> { }, () -> { });

            assertNull(manager.check());
            assertSame(old, model.getLoader());
        }
    }

    @Test
    @DisplayName("check accepts a valid assembler trap-handler module")
    void checkAcceptsTrapModule() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text", "org 0xE0000000",
                        "interrupt_14:", "    push eax", "    pop eax",
                        "    add esp, 4", "    iret"));
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false,
                    () -> ProjectModel.Kind.TRAP_HANDLER,
                    error -> { }, () -> { });

            assertNull(manager.check());
            assertSame(old, model.getLoader());
        }
    }

    @Test
    @DisplayName("check reports a missing sched_pick function as a positioned error")
    void checkReportsMissingSchedulerFunction() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC,
                "int other(int x) { return x; }");
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false,
                    () -> ProjectModel.Kind.SCHEDULER, error -> { }, () -> { });

            ProgramBuildException error = manager.check();

            assertNotNull(error);
            assertTrue(error.getDetail().contains("sched_pick"));
            assertTrue(error.getLine() >= 1);
            assertTrue(error.getColumn() >= 1);
            assertSame(old, model.getLoader());
        }
    }

    @Test
    @DisplayName("check reports a missing page_victim function as a positioned error")
    void checkReportsMissingVictimFunction() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC,
                "int other(int x) { return x; }");
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false,
                    () -> ProjectModel.Kind.PAGE_REPLACEMENT,
                    error -> { }, () -> { });

            ProgramBuildException error = manager.check();

            assertNotNull(error);
            assertTrue(error.getDetail().contains("page_victim"));
            assertTrue(error.getLine() >= 1);
        }
    }

    @Test
    @DisplayName("check reports missing interrupt labels as a positioned error")
    void checkReportsMissingTrapLabels() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER,
                "section .text\nstart:\n    nop\n");
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false,
                    () -> ProjectModel.Kind.TRAP_HANDLER,
                    error -> { }, () -> { });

            ProgramBuildException error = manager.check();

            assertNotNull(error);
            assertTrue(error.getDetail().contains("interrupt_"));
            assertTrue(error.getLine() >= 1);
        }
    }

    @Test
    @DisplayName("check keeps the generic program build for program documents")
    void checkRoutesProgramDocumentsToProgramBuilder() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER,
                "section .text\nstart:\n    mov eax, missing\n");
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> true,
                    () -> ProjectModel.Kind.PROGRAM, error -> { }, () -> { });

            ProgramBuildException error = manager.check();

            assertNotNull(error);
            assertEquals(3, error.getLine());
            assertEquals(1, error.getColumn());
        }
    }

    @Test
    @DisplayName("check rejects unsupported module languages with a localized document-wide error")
    void checkRejectsUnsupportedModuleLanguages() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER,
                "section .text\nstart: nop\n");
        AtomicReference<ProjectModel.Kind> kind = new AtomicReference<>(
                ProjectModel.Kind.SCHEDULER);
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false, kind::get,
                    error -> { }, () -> { });

            for (Locale locale : List.of(Locale.GERMAN, Locale.ENGLISH)) {
                model.setLocale(locale);
                for (ProjectModel.Kind moduleKind : List.of(
                        ProjectModel.Kind.SCHEDULER,
                        ProjectModel.Kind.PAGE_REPLACEMENT)) {
                    kind.set(moduleKind);
                    ProgramBuildException error = manager.check();

                    assertNotNull(error);
                    assertEquals(0, error.getLine());
                    assertEquals(0, error.getColumn());
                    assertEquals(model.getMessages().get("editor.module.syscOnly"),
                            error.getDetail());
                    assertFalse(error.getDetail().contains("GUI-"),
                            "internal task IDs must not leak into the UI");
                }
            }
            assertSame(old, model.getLoader());
        }
    }

    @Test
    @DisplayName("module validation errors follow the runtime interface locale")
    void moduleValidationErrorsFollowRuntimeLocale() throws Exception {
        Loader old = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, old);
        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC, "");
        AtomicReference<ProjectModel.Kind> kind = new AtomicReference<>(
                ProjectModel.Kind.SCHEDULER);
        try (MachineController controller = new MachineController(old)) {
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, () -> editor, () -> false, kind::get,
                    error -> { }, () -> { });

            for (Locale locale : List.of(Locale.GERMAN, Locale.ENGLISH)) {
                model.setLocale(locale);
                Messages messages = model.getMessages();

                kind.set(ProjectModel.Kind.SCHEDULER);
                editor.setLanguage(ProgramEditorModel.Language.SYSC);
                editor.setSource("int other(int x) { return x; }");
                assertCheckError(manager, messages,
                        "editor.module.validation.missingFunction",
                        SchedulerModuleInstaller.PICK_FUNCTION);

                kind.set(ProjectModel.Kind.PAGE_REPLACEMENT);
                assertCheckError(manager, messages,
                        "editor.module.validation.missingFunction",
                        VictimModuleInstaller.VICTIM_FUNCTION);

                kind.set(ProjectModel.Kind.TRAP_HANDLER);
                assertCheckError(manager, messages,
                        "editor.module.validation.trap.noSyscHandler");

                editor.setLanguage(ProgramEditorModel.Language.ASSEMBLER);
                editor.setSource("section .text\norg 0xE0000000\n"
                        + "interrupt_32:\n    iret\n"
                        + "interrupt_0x20:\n    iret\n");
                assertCheckError(manager, messages,
                        "editor.module.validation.trap.duplicateVector", 32);

                editor.setSource("section .text\nstart: nop\n");
                assertCheckError(manager, messages,
                        "editor.module.validation.trap.noAssemblerHandler");

                editor.setSource("section .text\norg 0xE0000000\n"
                        + "interrupt_256:\n    iret\n");
                assertCheckError(manager, messages,
                        "editor.module.validation.trap.vectorOutOfRange", 256);

                editor.setSource("section .text\norg 0xE0000000\n"
                        + "interrupt_999999999999:\n    iret\n");
                assertCheckError(manager, messages,
                        "editor.module.validation.trap.invalidVector",
                        "interrupt_999999999999");
            }
        }
    }

    private static void assertCheckError(EditorBuildManager manager,
            Messages messages, String key, Object... args) {
        ProgramBuildException error = manager.check();
        assertNotNull(error);
        assertEquals(messages.get(key, args), error.getDetail());
    }

    private static void bindController(AppModel model,
            MachineController controller) {
        model.addPropertyChangeListener(event -> {
            if (AppModel.PROP_SESSION.equals(event.getPropertyName())) {
                controller.setLoader(model.getLoader());
            }
        });
    }
}
