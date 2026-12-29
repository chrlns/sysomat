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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.mmu.Mmu;

/** Regression tests for preserving installed modules across program builds. */
class ModuleRebuildTest {

    private static final Messages ENGLISH = Messages.forLocale(Locale.ENGLISH);
    private static final String SCHEDULER_SOURCE =
            "__kernel int sched_pick(int current, int* ready, int n) {\n"
                    + "    return current;\n}\n";
    private static final String VICTIM_SOURCE =
            "__kernel int page_victim(int n, int* page, int* loaded_at, "
                    + "int* last_access, int* accessed) {\n"
                    + "    return 0;\n}\n";
    private static final String TRAP_SOURCE = "section .text\n"
            + "org 0xE0000000\n"
            + "interrupt_32:\n"
            + "    iret\n";
    private static final String PROGRAM_SOURCE = "section .text\nstart:\n"
            + "    mov eax, 1\n"
            + "    mov ebx, 42\n"
            + "    int 0x80\n";

    @Test
    @DisplayName("program rebuild reinstalls all modules and reset keeps them")
    void programRebuildReinstallsModulesAndReset() throws Exception {
        Loader old = pooledLoader();
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, old);
        installModules(model);
        ProjectModel.Document schedulerDocument = document(model,
                ProjectModel.Kind.SCHEDULER);
        // A later edit of the editable module document must not replace the
        // source that was actually installed.
        schedulerDocument.getModel().setSource("int main() { return 99; }");

        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "old");
        editor.setSource(PROGRAM_SOURCE);
        List<ProgramBuildException> errors = new ArrayList<>();
        AtomicInteger built = new AtomicInteger();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, editor, errors::add, built::incrementAndGet);

            assertTrue(manager.prepare());

            assertNotSame(old, model.getLoader());
            assertTrue(errors.isEmpty());
            assertFalse(editor.isBuildRequired());
            assertEquals(1, built.get());
            assertModuleState(model);

            Loader rebuilt = model.getLoader();
            rebuilt.getCpu().step();
            model.resetMachine();

            assertNotSame(rebuilt, model.getLoader());
            assertEquals(0, model.getLoader().getCpu().getLogicalTime());
            assertModuleState(model);
        }
    }

    @Test
    @DisplayName("a failed module rebuild leaves the old machine and baseline intact")
    void failedModuleRebuildKeepsOldMachineAndBaseline() throws Exception {
        Loader old = pooledLoader();
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, old);
        installModules(model);
        model.saveSession();
        old.getCpu().step();
        long oldTime = old.getCpu().getLogicalTime();

        ModuleSession.Entry scheduler = entry(model,
                ProjectModel.Kind.SCHEDULER);
        String invalidSource = "int main() { return 99; }";
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, scheduler.getDocumentName(),
                ProgramEditorModel.Language.SYSC, invalidSource,
                scheduler.getModuleId(), scheduler.getFunctionAddress(),
                Set.of(), scheduler.getDocumentId()));

        ProgramEditorModel editor = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "old");
        editor.setSource(PROGRAM_SOURCE);
        List<ProgramBuildException> errors = new ArrayList<>();
        AtomicInteger built = new AtomicInteger();
        try (MachineController controller = new MachineController(old)) {
            bindController(model, controller);
            EditorBuildManager manager = new EditorBuildManager(model,
                    controller, editor, errors::add, built::incrementAndGet);

            assertFalse(manager.prepare());

            assertSame(old, model.getLoader());
            assertEquals(oldTime, old.getCpu().getLogicalTime());
            assertTrue(editor.isBuildRequired());
            assertEquals(0, built.get());
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).getDetail().contains("Scheduler"));
            assertEquals(invalidSource,
                    entry(model, ProjectModel.Kind.SCHEDULER).getSource());
            assertEquals(3, model.getActiveModules().size());

            model.resetMachine();
            assertModuleState(model);
        }
    }

    @Test
    @DisplayName("frame-pool rebuild reinstalls all modules and reset keeps them")
    void framePoolRebuildReinstallsModulesAndReset() throws Exception {
        Loader old = pooledLoader();
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, old);
        installModules(model);
        document(model, ProjectModel.Kind.SCHEDULER).getModel()
                .setSource("int main() { return 99; }");

        model.configureMemory(3, ReplacementStrategy.FIFO);

        assertNotSame(old, model.getLoader());
        assertEquals(3, model.getLoader().getFramePool().getCapacity());
        assertModuleState(model);

        Loader rebuilt = model.getLoader();
        rebuilt.getCpu().step();
        model.resetMachine();

        assertNotSame(rebuilt, model.getLoader());
        assertEquals(3, model.getLoader().getFramePool().getCapacity());
        assertModuleState(model);
    }

    @Test
    @DisplayName("a failed module rebuild during memory configuration keeps the old machine")
    void failedFramePoolModuleRebuildKeepsOldMachineAndBaseline()
            throws Exception {
        Loader old = pooledLoader();
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, old);
        installModules(model);
        model.saveSession();
        old.getCpu().step();
        long oldTime = old.getCpu().getLogicalTime();

        ModuleSession.Entry scheduler = entry(model,
                ProjectModel.Kind.SCHEDULER);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, scheduler.getDocumentName(),
                ProgramEditorModel.Language.SYSC, "int main() { return 99; }",
                scheduler.getModuleId(), scheduler.getFunctionAddress(),
                Set.of(), scheduler.getDocumentId()));

        for (Locale locale : List.of(Locale.ENGLISH, Locale.GERMAN)) {
            model.setLocale(locale);
            IllegalStateException failure = assertThrows(
                    IllegalStateException.class,
                    () -> model.configureMemory(3, ReplacementStrategy.FIFO));
            assertTrue(failure.getMessage().contains("Scheduler"));
            assertTrue(failure.getMessage().contains(
                    locale == Locale.GERMAN ? "Maschine" : "machine"));
        }

        assertSame(old, model.getLoader());
        assertEquals(oldTime, old.getCpu().getLogicalTime());
        assertEquals(2, old.getFramePool().getCapacity());
        assertEquals(3, model.getActiveModules().size());

        model.resetMachine();
        assertModuleState(model);
    }

    private static Loader pooledLoader() throws Exception {
        Loader loader = new Loader(4 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(AppModel.SAMPLE_SOURCE));
        return loader;
    }

    private static void installModules(AppModel model) throws Exception {
        Loader loader = model.getLoader();
        ProjectModel project = model.getProjectModel();

        ProjectModel.Document schedulerDocument = project.addDocument(
                "Scheduler", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, SCHEDULER_SOURCE);
        Program schedulerModule = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, SCHEDULER_SOURCE, ENGLISH);
        LoadedKernelModule scheduler = SchedulerModuleInstaller.install(loader,
                schedulerModule);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, schedulerDocument.getName(),
                ProgramEditorModel.Language.SYSC, SCHEDULER_SOURCE,
                scheduler.getId(), scheduler.getSymbolAddress(
                        SchedulerModuleInstaller.PICK_FUNCTION), Set.of(),
                schedulerDocument.getId()));

        ProjectModel.Document victimDocument = project.addDocument("Victim",
                ProjectModel.Kind.PAGE_REPLACEMENT,
                ProgramEditorModel.Language.SYSC, VICTIM_SOURCE);
        Program victimModule = VictimModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, VICTIM_SOURCE, ENGLISH);
        LoadedKernelModule victim = VictimModuleInstaller.install(loader,
                victimModule, ENGLISH);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.PAGE_REPLACEMENT, victimDocument.getName(),
                ProgramEditorModel.Language.SYSC, VICTIM_SOURCE,
                victim.getId(), victim.getSymbolAddress(
                        VictimModuleInstaller.VICTIM_FUNCTION), Set.of(),
                victimDocument.getId()));

        ProjectModel.Document trapDocument = project.addDocument("Traps",
                ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.ASSEMBLER, TRAP_SOURCE);
        TrapModuleInstaller.BuiltModule trapModule =
                TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER, TRAP_SOURCE,
                        ENGLISH);
        LoadedKernelModule trap = model.getTrapModuleInstaller().install(loader,
                trapModule);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.TRAP_HANDLER, trapDocument.getName(),
                ProgramEditorModel.Language.ASSEMBLER, TRAP_SOURCE,
                trap.getId(), -1, trapModule.getVectors(),
                trapDocument.getId()));
    }

    private static void assertModuleState(AppModel model) {
        assertEquals(3, model.getActiveModules().size());
        assertEquals(3, model.getLoader().getKernelModules().size());
        assertTrue(model.getLoader().getKernel().getScheduler()
                instanceof GuestScheduler);
        assertTrue(model.getLoader().getPageFaultHandler().getVictimSelector()
                instanceof GuestVictimSelector);

        ModuleSession.Entry scheduler = entry(model,
                ProjectModel.Kind.SCHEDULER);
        ModuleSession.Entry victim = entry(model,
                ProjectModel.Kind.PAGE_REPLACEMENT);
        ModuleSession.Entry trap = entry(model,
                ProjectModel.Kind.TRAP_HANDLER);
        assertEquals(SCHEDULER_SOURCE, scheduler.getSource());
        assertEquals(VICTIM_SOURCE, victim.getSource());
        assertEquals(TRAP_SOURCE, trap.getSource());
        assertEquals(Set.of(32), trap.getVectors());

        LoadedKernelModule schedulerModule = model.getLoader()
                .getKernelModule(scheduler.getModuleId());
        LoadedKernelModule victimModule = model.getLoader()
                .getKernelModule(victim.getModuleId());
        LoadedKernelModule trapModule = model.getLoader()
                .getKernelModule(trap.getModuleId());
        assertNotNull(schedulerModule);
        assertNotNull(victimModule);
        assertNotNull(trapModule);
        assertEquals(schedulerModule.getSymbolAddress(
                SchedulerModuleInstaller.PICK_FUNCTION),
                ((GuestScheduler) model.getLoader().getKernel().getScheduler())
                        .getFunctionAddress());
        assertEquals(victimModule.getSymbolAddress(
                VictimModuleInstaller.VICTIM_FUNCTION),
                ((GuestVictimSelector) model.getLoader().getPageFaultHandler()
                        .getVictimSelector()).getFunctionAddress());
        int flags = model.getLoader().getIdtFrame() + 32 * 8 + 4;
        assertTrue((model.getLoader().getMemory().readWord(flags) & 1) != 0);

        for (ProjectModel.Kind kind : List.of(ProjectModel.Kind.SCHEDULER,
                ProjectModel.Kind.PAGE_REPLACEMENT,
                ProjectModel.Kind.TRAP_HANDLER)) {
            assertTrue(model.isModuleInstalled(document(model, kind)));
        }
    }

    private static ModuleSession.Entry entry(AppModel model,
            ProjectModel.Kind kind) {
        return model.getActiveModules().stream()
                .filter(candidate -> candidate.getKind() == kind)
                .findFirst().orElseThrow();
    }

    private static ProjectModel.Document document(AppModel model,
            ProjectModel.Kind kind) {
        return model.getProjectModel().getDocuments().stream()
                .filter(candidate -> candidate.getKind() == kind)
                .findFirst().orElseThrow();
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
