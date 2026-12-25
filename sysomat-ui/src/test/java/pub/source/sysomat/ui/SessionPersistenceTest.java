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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.MachineSnapshot;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;

/** Round-trip tests for the GUI-6 project and OS-module session data. */
class SessionPersistenceTest {

    private static final Messages ENGLISH = Messages.forLocale(Locale.ENGLISH);

    private static AppModel model(Loader loader) {
        return new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
    }

    @Test
    void projectDocumentsAndSelectionSurviveNewAndLoad() {
        AppModel model = model(TestMachines.sampleLoader());
        ProjectModel project = model.getProjectModel();
        ProjectModel.Document initial = project.getSelected();
        initial.getModel().setSource("section .text\nstart:\n    nop\n");
        ProjectModel.Document second = project.addDocument("Second",
                ProjectModel.Kind.PROGRAM,
                ProgramEditorModel.Language.SYSC, "int main() { return 0; }");
        project.select(second);

        byte[] saved = model.saveSession();
        model.newSession();
        model.loadSession(saved);

        assertEquals(2, project.getDocuments().size());
        assertEquals("Second", project.getSelected().getName());
        assertEquals(ProgramEditorModel.Language.SYSC,
                project.getSelected().getModel().getLanguage());
        assertEquals("int main() { return 0; }",
                project.getSelected().getModel().getSource());
        assertTrue(project.getSelected().getModel().isBuildRequired());
        assertTrue(project.getDocuments().get(0).getModel().isBuildRequired(),
                "the edited source remains marked for build");
    }

    @Test
    void schedulerModuleIsReattachedAndSurvivesReset() throws Exception {
        String firstSource = "__kernel int sched_pick(int current, int* ready, int n) {\n"
                + "    return current;\n}\n";
        String replacementSource = "__kernel int sched_pick(int current, int* ready, int n) {\n"
                + "    return ready[0];\n}\n";
        AppModel model = model(TestMachines.sampleLoader());
        ProjectModel project = model.getProjectModel();
        Program firstModule = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, firstSource, ENGLISH);
        SchedulerModuleInstaller.install(model.getLoader(), firstModule);
        Program replacement = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, replacementSource, ENGLISH);
        LoadedKernelModule installed = SchedulerModuleInstaller.install(
                model.getLoader(), replacement);
        int installedAddress = installed.getSymbolAddress(
                SchedulerModuleInstaller.PICK_FUNCTION);
        ProjectModel.Document document = project.addDocument(
                "Scheduler", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, replacementSource);
        ProjectModel.Document duplicate = project.addDocument(
                "Scheduler", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, replacementSource);
        project.select(document);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, document.getName(),
                ProgramEditorModel.Language.SYSC, replacementSource,
                installed.getId(), installedAddress, Set.of()));

        int scratchFrame = model.getLoader().getUpcallScratchFrame();
        byte[] saved = model.saveSession();
        model.newSession();
        model.loadSession(saved);
        assertEquals(scratchFrame, model.getLoader().getUpcallScratchFrame());
        assertTrue(model.getLoader().getKernel().getScheduler()
                instanceof GuestScheduler);
        assertEquals(installedAddress,
                ((GuestScheduler) model.getLoader().getKernel().getScheduler())
                        .getFunctionAddress());
        assertEquals(installed.getId(),
                model.getActiveModules().get(0).getModuleId());
        ProjectModel.Document restoredDocument = project.getDocuments().stream()
                .filter(candidate -> candidate.getId() == document.getId())
                .findFirst().orElseThrow();
        ProjectModel.Document restoredDuplicate = project.getDocuments().stream()
                .filter(candidate -> candidate.getId() == duplicate.getId())
                .findFirst().orElseThrow();
        assertEquals(restoredDocument.getId(),
                model.getActiveModules().get(0).getDocumentId());
        assertTrue(model.isModuleInstalled(restoredDocument),
                "the restored document keeps its installation marker");
        assertFalse(model.isModuleInstalled(restoredDuplicate),
                "an equal name and source must not share the marker");
        assertEquals("Scheduler",
                model.getSchedulerDescription("GuestScheduler"));

        model.resetMachine();
        assertTrue(model.getLoader().getKernel().getScheduler()
                instanceof GuestScheduler);
        assertEquals(installed.getId(),
                model.getActiveModules().get(0).getModuleId());
        assertTrue(model.isModuleInstalled(restoredDocument));
        assertFalse(model.isModuleInstalled(restoredDuplicate));

        // The restored session must find the handle as well as the raw address.
        SchedulerModuleInstaller.reset(model.getLoader());
        assertTrue(model.getLoader().getKernelModules().isEmpty());
        for (int frame : installed.getFrameAddresses()) {
            assertTrue(model.getLoader().isFrameFree(frame));
        }
    }

    @Test
    void mismatchedDocumentIdsStayUnmarked() throws Exception {
        String source = "__kernel int sched_pick(int current, int* ready, int n) {\n"
                + "    return current;\n}\n";
        AppModel base = model(TestMachines.sampleLoader());
        ProjectModel project = base.getProjectModel();
        ProjectModel.Document valid = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, source);
        ProjectModel.Document readOnly = project.addReadOnlyDocument(
                "Scheduler", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.ASSEMBLER, "information");
        ProjectModel.Document wrongKind = project.addDocument("Scheduler",
                ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.SYSC, source);
        ProjectModel.Document wrongName = project.addDocument("Other",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, source);
        Program module = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, source, ENGLISH);
        LoadedKernelModule installed = SchedulerModuleInstaller.install(
                base.getLoader(), module);
        ModuleSession.Entry entry = new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, valid.getName(),
                ProgramEditorModel.Language.SYSC, source, installed.getId(),
                installed.getSymbolAddress(SchedulerModuleInstaller.PICK_FUNCTION),
                Set.of());
        byte[] snapshot = MachineSnapshot.saveForSession(base.getLoader());
        List<Long> invalidIds = List.of(Long.MAX_VALUE, readOnly.getId(),
                wrongKind.getId(), wrongName.getId());

        for (long invalidId : invalidIds) {
            byte[] saved = SessionStore.saveProject(base.getLocale(),
                    base.getTheme(), snapshot, project,
                    List.of(entry.withDocumentId(invalidId)));
            AppModel restored = model(TestMachines.sampleLoader());
            restored.loadSession(saved);

            assertEquals(-1,
                    restored.getActiveModules().get(0).getDocumentId(),
                    "invalid target ID " + invalidId);
            assertEquals(installed.getId(),
                    restored.getActiveModules().get(0).getModuleId());
            assertTrue(restored.getProjectModel().getDocuments().stream()
                    .noneMatch(restored::isModuleInstalled),
                    "invalid target ID must not mark a document: " + invalidId);

            AppModel reloaded = model(TestMachines.sampleLoader());
            reloaded.loadSession(restored.saveSession());
            assertEquals(-1,
                    reloaded.getActiveModules().get(0).getDocumentId(),
                    "a repeated save must not guess a document by name");
            assertTrue(reloaded.getProjectModel().getDocuments().stream()
                    .noneMatch(reloaded::isModuleInstalled),
                    "a repeated save must preserve the unmarked state");
        }
    }

    @Test
    void currentSessionRejectsMismatchedModuleId() throws Exception {
        String source = "__kernel int sched_pick(int current, int* ready, int n) {\n"
                + "    return current;\n}\n";
        AppModel model = model(TestMachines.sampleLoader());
        Program module = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, source, ENGLISH);
        LoadedKernelModule installed = SchedulerModuleInstaller.install(
                model.getLoader(), module);
        ModuleSession.Entry entry = new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, "Scheduler",
                ProgramEditorModel.Language.SYSC, source, installed.getId() + 1,
                installed.getSymbolAddress(SchedulerModuleInstaller.PICK_FUNCTION),
                Set.of());

        assertThrows(IllegalArgumentException.class, () -> ModuleSession.restore(
                model.getLoader(), entry, model.getTrapModuleInstaller()));
    }

    @Test
    void schedulerUpcallsContinueAfterLoad() throws Exception {
        String moduleSource = "__kernel int sched_pick(int current, int* ready, int n) {\n"
                + "    int best = -1;\n    int i = 0;\n"
                + "    while (i < n) {\n"
                + "        if (best < 0 || ready[i] > best) { best = ready[i]; }\n"
                + "        i = i + 1;\n    }\n    return best;\n}\n";
        Program module = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, moduleSource, ENGLISH);
        Loader control = schedulerMachine(module, '1', '2');
        EventLog controlLog = new EventLog();
        controlLog.attach(control.getCpu());
        control.getKernel().setEventLog(controlLog);
        runToEnd(control, control.getKernel().getRunning());

        Loader saved = schedulerMachine(module, '1', '2');
        AppModel model = model(saved);
        ProjectModel.Document document = model.getProjectModel().addDocument(
                "Scheduler", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, moduleSource);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, document.getName(),
                ProgramEditorModel.Language.SYSC, moduleSource,
                module.getSymbols().get(SchedulerModuleInstaller.PICK_FUNCTION),
                Set.of()));
        byte[] data = model.saveSession();
        model.newSession();
        model.loadSession(data);
        Loader restored = model.getLoader();
        EventLog restoredLog = new EventLog();
        restoredLog.attach(restored.getCpu());
        restored.getKernel().setEventLog(restoredLog);
        runToEnd(restored, restored.getKernel().getTable().getByPid(1));

        assertEquals(control.getConsole().getOutputText(),
                restored.getConsole().getOutputText());
        assertTrue(fallbacks(controlLog).isEmpty());
        assertTrue(fallbacks(restoredLog).isEmpty(),
                "the restored guest scheduler must not fall back");
    }

    private static Loader schedulerMachine(Program module, char first,
            char second) throws Exception {
        Loader loader = new Loader(4 * 1024 * 1024);
        loader.load(userProgram(first));
        loader.createProcess(userProgram(second));
        SchedulerModuleInstaller.install(loader, module);
        return loader;
    }

    private static Program userProgram(char output) throws Exception {
        return new Assembler().assemble(String.join("\n",
                "section .text", "start:",
                "    mov eax, 3", "    int 0x80",
                "    mov eax, 2", "    mov ebx, message",
                "    mov ecx, 1", "    int 0x80",
                "    mov eax, 1", "    xor ebx, ebx", "    int 0x80",
                "section .data", "message:", "    db " + (int) output));
    }

    private static void runToEnd(Loader loader, Process first) {
        for (int i = 0; i < 200_000; i++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    private static List<String> fallbacks(EventLog log) {
        List<String> result = new java.util.ArrayList<>();
        for (String text : log.getTexts()) {
            if (text.contains("upcall fallback:")) {
                result.add(text);
            }
        }
        return result;
    }

    @Test
    void trapModuleIsReattachedAndCanBeResetAfterLoad() throws Exception {
        String firstSource = "section .text\norg 0xE0000000\n"
                + "interrupt_32:\n    iret\n";
        String replacementSource = firstSource
                + "section .data\nvalue:\n    dd 1\n";
        AppModel model = model(TestMachines.sampleLoader());
        TrapModuleInstaller.BuiltModule first = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.ASSEMBLER, firstSource, ENGLISH);
        model.getTrapModuleInstaller().install(model.getLoader(), first);
        TrapModuleInstaller.BuiltModule replacement = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.ASSEMBLER, replacementSource, ENGLISH);
        LoadedKernelModule installed = model.getTrapModuleInstaller().install(
                model.getLoader(), replacement);
        ProjectModel.Document document = model.getProjectModel().addDocument(
                "Traps", ProjectModel.Kind.TRAP_HANDLER,
                ProgramEditorModel.Language.ASSEMBLER, replacementSource);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.TRAP_HANDLER, document.getName(),
                ProgramEditorModel.Language.ASSEMBLER, replacementSource,
                installed.getId(), -1, replacement.getVectors()));

        byte[] saved = model.saveSession();
        model.newSession();
        model.loadSession(saved);
        int vector = 32;
        int flagsAddress = model.getLoader().getIdtFrame() + vector * 8 + 4;
        assertTrue(model.getLoader().getMemory().readWord(flagsAddress) != 0);
        assertEquals(installed.getId(),
                model.getActiveModules().get(0).getModuleId());

        model.getTrapModuleInstaller().reset(model.getLoader());
        assertEquals(0,
                model.getLoader().getMemory().readWord(flagsAddress));
        assertTrue(model.getLoader().getKernelModules().isEmpty());
        for (int frame : installed.getFrameAddresses()) {
            assertTrue(model.getLoader().isFrameFree(frame));
        }
    }

    @Test
    void projectStringsUseUtf8Lengths() {
        ProjectModel project = new ProjectModel("Program");
        String source = "ä".repeat(70_000);
        ProjectModel.Document document = project.addDocument("Grüße 😀",
                ProjectModel.Kind.PROGRAM,
                ProgramEditorModel.Language.ASSEMBLER, source);
        project.select(document);

        byte[] data = SessionStore.saveProject(Locale.GERMAN, Theme.PHOSPHOR,
                MachineSnapshot.saveForSession(TestMachines.sampleLoader()),
                project, List.of());
        SessionStore.SessionData restored = SessionStore.load(data);

        assertEquals("Grüße 😀", restored.getDocuments().get(1).getName());
        assertEquals(source,
                restored.getDocuments().get(1).getModel().getSource());
    }

    @Test
    void pooledVictimModuleAndConfigurationSurviveLoad() throws Exception {
        Loader loader = new Loader(4 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(AppModel.SAMPLE_SOURCE));
        String source = "__kernel int page_victim(int n, int* page, "
                + "int* loaded_at, int* last_access, int* accessed) {\n"
                + "    return 0;\n}\n";
        AppModel model = model(loader);
        ProjectModel.Document document = model.getProjectModel().addDocument(
                "Victim", ProjectModel.Kind.PAGE_REPLACEMENT,
                ProgramEditorModel.Language.SYSC, source);
        Program module = VictimModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, source, ENGLISH);
        LoadedKernelModule installed = VictimModuleInstaller.install(
                loader, module, ENGLISH);
        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.PAGE_REPLACEMENT, document.getName(),
                ProgramEditorModel.Language.SYSC, source, installed.getId(),
                installed.getSymbolAddress(VictimModuleInstaller.VICTIM_FUNCTION),
                Set.of()));
        for (int i = 0; i < 12; i++) {
            loader.getCpu().step();
        }
        long faultCount = loader.getPageFaultHandler().getPageFaultCount();
        assertTrue(faultCount > 0, "the test must exercise page-fault state");
        List<Integer> freeFrames = loader.getFramePool().getFreeFrames();

        byte[] saved = model.saveSession();
        model.newSession();
        model.loadSession(saved);

        assertEquals(2, model.getLoader().getFramePool().getCapacity());
        assertTrue(model.getLoader().getPageFaultHandler().getVictimSelector()
                instanceof GuestVictimSelector);
        assertEquals(installed.getId(),
                model.getActiveModules().get(0).getModuleId());
        assertEquals(faultCount,
                model.getLoader().getPageFaultHandler().getPageFaultCount());
        assertEquals(freeFrames, model.getLoader().getFramePool().getFreeFrames());
        assertTrue(model.canConfigureMemory());
        model.resetMachine();
        assertEquals(2, model.getLoader().getFramePool().getCapacity());
        assertTrue(model.getLoader().getPageFaultHandler().getVictimSelector()
                instanceof GuestVictimSelector);
    }
}
