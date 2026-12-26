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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.mmu.Mmu;

/**
 * Tests for {@link AppModel}, the headless view model of the main
 * window: language and theme switching fire change events, a new
 * session replaces the machine, and a session round-trips machine,
 * language and theme. A small 1 MiB machine keeps the tests light.
 */
class AppModelTest {

    private static AppModel model(Locale locale, Theme theme) {
        return new AppModel(locale, theme, new Loader(1024 * 1024));
    }

    private static List<String> recordEvents(AppModel model) {
        List<String> events = new ArrayList<>();
        model.addPropertyChangeListener(
                event -> events.add(event.getPropertyName()));
        return events;
    }

    @Test
    @DisplayName("a fresh model has a machine, language and theme")
    void freshModel() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        assertNotNull(model.getLoader());
        assertEquals(Locale.GERMAN, model.getLocale());
        assertEquals(Theme.WORKBENCH, model.getTheme());
        assertNotNull(model.getMessages());
    }

    @Test
    @DisplayName("a null theme selects the Workbench default")
    void nullThemeSelectsWorkbench() {
        AppModel model = model(Locale.GERMAN, null);
        assertEquals(Theme.WORKBENCH, model.getTheme());
        model.setTheme(Theme.PHOSPHOR);
        model.setTheme(null);
        assertEquals(Theme.WORKBENCH, model.getTheme());
    }

    @Test
    @DisplayName("setLocale switches language and fires one event")
    void setLocaleFires() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        List<String> events = recordEvents(model);
        model.setLocale(Locale.ENGLISH);
        assertEquals(Locale.ENGLISH, model.getLocale());
        assertEquals(List.of(AppModel.PROP_LOCALE), events);
    }

    @Test
    @DisplayName("setLocale to the same normalised language fires nothing")
    void setLocaleSameFiresNothing() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        List<String> events = recordEvents(model);
        model.setLocale(Locale.forLanguageTag("de-AT"));
        assertTrue(events.isEmpty(), "no event expected");
        assertEquals(Locale.GERMAN, model.getLocale());
    }

    @Test
    @DisplayName("setTheme switches theme and fires one event")
    void setThemeFires() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        List<String> events = recordEvents(model);
        model.setTheme(Theme.PHOSPHOR);
        assertEquals(Theme.PHOSPHOR, model.getTheme());
        assertEquals(List.of(AppModel.PROP_THEME), events);
    }

    @Test
    @DisplayName("setTheme to the same theme fires nothing")
    void setThemeSameFiresNothing() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        List<String> events = recordEvents(model);
        model.setTheme(Theme.WORKBENCH);
        assertTrue(events.isEmpty(), "no event expected");
    }

    @Test
    @DisplayName("newSession replaces the machine and fires one event")
    void newSessionReplacesMachine() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        Loader before = model.getLoader();
        List<String> events = recordEvents(model);
        model.newSession();
        assertNotSame(before, model.getLoader());
        assertEquals(List.of(AppModel.PROP_SESSION), events);
    }

    @Test
    @DisplayName("a session round-trips machine, language and theme")
    void sessionRoundTrip() {
        AppModel model = model(Locale.GERMAN, Theme.PHOSPHOR);
        byte[] session = model.saveSession();
        model.setLocale(Locale.ENGLISH);
        model.setTheme(Theme.WORKBENCH);
        model.loadSession(session);
        assertEquals(Locale.GERMAN, model.getLocale());
        assertEquals(Theme.PHOSPHOR, model.getTheme());
        assertNotNull(model.getLoader());
    }

    @Test
    @DisplayName("loadSession fires theme, locale and session events")
    void loadSessionFiresEvents() {
        AppModel model = model(Locale.GERMAN, Theme.PHOSPHOR);
        byte[] session = model.saveSession();
        model.setLocale(Locale.ENGLISH);
        model.setTheme(Theme.WORKBENCH);
        List<String> events = recordEvents(model);
        model.loadSession(session);
        assertTrue(events.contains(AppModel.PROP_LOCALE), "locale event");
        assertTrue(events.contains(AppModel.PROP_THEME), "theme event");
        assertTrue(events.contains(AppModel.PROP_SESSION), "session event");
    }

    @Test
    @DisplayName("malformed session data is refused and the model stays usable")
    void malformedSessionRefused() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        assertThrows(IllegalArgumentException.class,
                () -> model.loadSession(new byte[] {9, 9, 9, 9}));
        assertNotNull(model.getLoader(), "model must stay usable");
    }

    @Test
    @DisplayName("reset restores the machine but keeps view and breakpoint settings")
    void resetRestoresInitialMachine() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        Loader initial = model.getLoader();
        for (int i = 0; i < 5; i++) {
            model.getLoader().getCpu().step();
        }
        assertEquals(25, new MemoryReader(model.getLoader())
                .readWord(TestMachines.TOTAL_VA));
        model.setLocale(Locale.ENGLISH);
        model.setTheme(Theme.PHOSPHOR);
        model.getLoader().getCpu().addBreakpoint(Loader.TEXT_VA + 16);
        List<String> events = recordEvents(model);

        model.resetMachine();

        assertNotSame(initial, model.getLoader());
        assertEquals(Loader.TEXT_VA, model.getLoader().getRegisters().getEip());
        assertEquals(0, model.getLoader().getCpu().getLogicalTime());
        assertEquals(0, new MemoryReader(model.getLoader())
                .readWord(TestMachines.TOTAL_VA));
        assertEquals(Locale.ENGLISH, model.getLocale());
        assertEquals(Theme.PHOSPHOR, model.getTheme());
        assertEquals(List.of(Loader.TEXT_VA + 16),
                model.getLoader().getCpu().getBreakpoints(),
                "reset preserves the user's breakpoints");
        assertEquals(List.of(AppModel.PROP_SESSION), events);
    }

    @Test
    @DisplayName("memory configuration rebuilds with FIFO and reset preserves it")
    void memoryConfigurationSurvivesReset() throws Exception {
        Loader loader = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(AppModel.SAMPLE_SOURCE));
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        model.getLoader().getCpu().addBreakpoint(Loader.TEXT_VA + 16);
        List<String> events = recordEvents(model);

        model.configureMemory(3, ReplacementStrategy.FIFO);

        assertEquals(3, model.getFramePoolFrames());
        assertEquals(3, model.getLoader().getFramePool().getCapacity());
        assertEquals(ReplacementStrategy.FIFO, model.getReplacementStrategy());
        assertEquals(List.of(Loader.TEXT_VA + 16),
                model.getLoader().getCpu().getBreakpoints());
        assertEquals(List.of(AppModel.PROP_SESSION), events);

        model.getLoader().getCpu().step();
        model.resetMachine();
        assertEquals(0, model.getLoader().getCpu().getLogicalTime());
        assertEquals(3, model.getLoader().getFramePool().getCapacity());
        assertEquals(ReplacementStrategy.FIFO,
                model.getLoader().getPageFaultHandler().getReplacementStrategy());
        assertEquals(List.of(Loader.TEXT_VA + 16),
                model.getLoader().getCpu().getBreakpoints());

        model.setReplacementStrategy(ReplacementStrategy.FIFO);
        assertEquals(ReplacementStrategy.FIFO,
                model.getLoader().getPageFaultHandler().getReplacementStrategy());
        model.newSession();
        assertEquals(0, model.getFramePoolFrames());
        assertEquals(ReplacementStrategy.FIFO, model.getReplacementStrategy());
    }

    @Test
    @DisplayName("module records participate in dirty tracking and document safety")
    void moduleRecordsParticipateInProjectSafety() {
        AppModel model = model(Locale.ENGLISH, Theme.WORKBENCH);
        ProjectModel.Document document = model.getProjectModel().addDocument(
                "Module", ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "source");
        model.markSaved();
        assertFalse(model.isDirty());

        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, document.getName(),
                ProgramEditorModel.Language.SYSC, "source", 1, Set.of(),
                document.getId()));
        assertTrue(model.isDirty());
        model.markSaved();
        model.renameDocument(document, "Renamed");
        assertEquals("Renamed",
                model.getActiveModules().get(0).getDocumentName());
        assertFalse(model.canDeleteDocument(document));
        assertThrows(IllegalStateException.class,
                () -> model.deleteDocument(document));

        model.moduleReset(ProjectModel.Kind.SCHEDULER);
        assertTrue(model.canDeleteDocument(document));
        model.deleteDocument(document);
        assertEquals(1, model.getProjectModel().getDocuments().size());
    }

    @Test
    @DisplayName("scheduler description names the installed document and keeps a fallback")
    void schedulerDescriptionUsesInstalledDocumentName() {
        AppModel model = model(Locale.GERMAN, Theme.WORKBENCH);
        assertEquals("Java Round Robin",
                model.getSchedulerDescription("RoundRobinScheduler"));
        assertEquals("GuestScheduler",
                model.getSchedulerDescription("GuestScheduler"));

        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, "09-round-robin-scheduler",
                ProgramEditorModel.Language.SYSC, "source", 1, Set.of()));

        assertEquals("09-round-robin-scheduler",
                model.getSchedulerDescription("GuestScheduler"));
        assertEquals("Java Round Robin",
                model.getSchedulerDescription("RoundRobinScheduler"));
        model.moduleReset(ProjectModel.Kind.SCHEDULER);
        assertEquals("GuestScheduler",
                model.getSchedulerDescription("GuestScheduler"));
    }

    @Test
    @DisplayName("reset replaces snapshot breakpoints with the current set")
    void resetReplacesSnapshotBreakpoints() {
        Loader initial = TestMachines.sampleLoader();
        initial.getCpu().addBreakpoint(Loader.TEXT_VA);
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH, initial);
        model.getLoader().getCpu().removeBreakpoint(Loader.TEXT_VA);
        model.getLoader().getCpu().addBreakpoint(Loader.TEXT_VA + 16);

        model.resetMachine();

        assertEquals(List.of(Loader.TEXT_VA + 16),
                model.getLoader().getCpu().getBreakpoints());
    }
}
