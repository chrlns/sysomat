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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;

/**
 * Tests for GUI-6a: the UI installs a SysC page-replacement kernel
 * module into the running machine. A valid module steers the victim
 * selection (the guest FIFO choice matches the Java FIFO), an invalid
 * guest result falls back visibly through the kernel's event log,
 * reset restores the Java strategy, and the build rejects sources
 * without {@code page_victim} and languages other than SysC.
 */
class VictimModuleInstallerTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int POOL_BYTES = 2 * Mmu.PAGE_SIZE;
    private static final Messages ENGLISH = Messages.forLocale(Locale.ENGLISH);

    // --- helpers (mirroring the core's SyscUpcallTest patterns) ---

    private static String generateUser(String source) throws Exception {
        return pub.source.sysomat.lang.sysc.SyscCodeGenerator.generate(
                analyze(source));
    }

    private static pub.source.sysomat.lang.sysc.SyscUnit analyze(
            String source) throws Exception {
        pub.source.sysomat.lang.sysc.SyscUnit unit =
                new pub.source.sysomat.lang.sysc.SyscParser(source)
                        .parseUnit();
        pub.source.sysomat.lang.sysc.SyscAnalyzer.analyze(unit);
        return unit;
    }

    private static pub.source.sysomat.lang.Program assemble(
            String source) throws Exception {
        return new pub.source.sysomat.lang.Assembler().assemble(source);
    }

    /**
     * A program whose data spans three pages (one 3072-int array); it
     * writes one value per page and prints "O" only when the first
     * page survives an eviction and reload.
     */
    private static String threePageProgram() {
        return String.join("\n",
                "int table[3072];",
                "int main() {",
                "  table[0] = 11;",
                "  table[1024] = 22;",
                "  table[2048] = 33;",
                "  if (table[0] == 11) {",
                "    asm {",
                "      mov eax, 79",
                "      mov [0xF0001000], eax",
                "    }",
                "  } else {",
                "    asm {",
                "      mov eax, 88",
                "      mov [0xF0001000], eax",
                "    }",
                "  }",
                "  return 0;",
                "}");
    }

    /** A loader with a two-frame page pool, forcing evictions. */
    private static pub.source.sysomat.lang.Loader newPoolLoader() {
        return new pub.source.sysomat.lang.Loader(RAM, 1024,
                pub.source.sysomat.kernel.BootInfo.DEFAULT_MAX_PROCESSES,
                POOL_BYTES);
    }

    /** Steps until the machine stops; asserts a clean end. */
    private static void runToEnd(
            pub.source.sysomat.lang.Loader loader, Process first,
            int maxSteps) {
        for (int i = 0; i < maxSteps; i++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        assertEquals(ProcessState.TERMINATED, first.getState(),
                "faultVector " + first.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    /** Reads a module global through the machine's current mappings. */
    private static int readModuleWord(
            pub.source.sysomat.lang.Loader loader,
            pub.source.sysomat.lang.Program program, String symbol)
            throws Exception {
        int virtual = program.getSymbols().get(symbol);
        int physical = loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
        return loader.getMemory().readWord(physical);
    }

    /**
     * The kernel's fallback reports in order; the assertions look at
     * the report content, not the log formatting.
     */
    private static List<String> fallbacks(EventLog log) {
        List<String> result = new ArrayList<>();
        for (String text : log.getTexts()) {
            int at = text.indexOf("upcall fallback:");
            if (at >= 0) {
                result.add(text.substring(at));
            }
        }
        return result;
    }

    /** A guest module that counts its calls and returns an index. */
    private static String victimModule(String body) {
        return String.join("\n",
                "int calls;",
                "__kernel int page_victim(int n, int* page,"
                        + " int* loaded_at, int* last_access,"
                        + " int* accessed) {",
                "  calls = calls + 1;",
                body,
                "}");
    }

    private static final String FIFO_BODY = String.join("\n",
            "  int best = 0;",
            "  int i = 1;",
            "  while (i < n) {",
            "    if (loaded_at[i] < loaded_at[best]) {",
            "      best = i;",
            "    }",
            "    i = i + 1;",
            "  }",
            "  return best;");

    // --- acceptance: the installed module steers the victim choice ---

    @Test
    void aValidModuleSteersTheVictimSelection() throws Exception {
        // Run one: the Java FIFO order alone.
        pub.source.sysomat.lang.Loader java = newPoolLoader();
        java.load(assemble(generateUser(threePageProgram())));
        runToEnd(java, java.getKernel().getRunning(), 200000);
        String javaConsole = java.getConsole().getOutputText();
        long javaServed = java.getPageFaultHandler().getServedFaultCount();
        long javaEvictions = java.getPageFaultHandler().getEvictionCount();

        // Run two: the guest picks the oldest-loaded candidate through
        // the UI installer, the same choice the FIFO order makes.
        pub.source.sysomat.lang.Program module = VictimModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        victimModule(FIFO_BODY), ENGLISH);
        pub.source.sysomat.lang.Loader guest = newPoolLoader();
        guest.load(assemble(generateUser(threePageProgram())));
        EventLog log = new EventLog();
        log.attach(guest.getCpu());
        guest.getKernel().setEventLog(log);
        VictimModuleInstaller.install(guest, module, ENGLISH);
        assertInstanceOf(GuestVictimSelector.class,
                guest.getPageFaultHandler().getVictimSelector(),
                "installing wires the guest victim selector");

        runToEnd(guest, guest.getKernel().getRunning(), 200000);

        assertEquals("O", javaConsole,
                "the Java run survived the eviction and reload");
        assertEquals("O", guest.getConsole().getOutputText(),
                "the guest run survived the same eviction and reload");
        assertEquals(4, javaServed);
        assertEquals(2, javaEvictions);
        assertEquals(javaServed,
                guest.getPageFaultHandler().getServedFaultCount(),
                "the guest produced the same page faults");
        assertEquals(javaEvictions,
                guest.getPageFaultHandler().getEvictionCount(),
                "the guest produced the same evictions");
        assertEquals(2,
                readModuleWord(guest, module, "calls"),
                "the guest chose both victims");
        assertTrue(fallbacks(log).isEmpty(), "no selection needed a fallback");
    }

    // --- acceptance: an invalid decision falls back visibly ---

    @Test
    void anInvalidGuestResultFallsBackThroughTheEventLog()
            throws Exception {
        pub.source.sysomat.lang.Program module = VictimModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        victimModule("  return 99;"), ENGLISH);
        pub.source.sysomat.lang.Loader loader = newPoolLoader();
        loader.load(assemble(generateUser(threePageProgram())));
        EventLog log = new EventLog();
        log.attach(loader.getCpu());
        loader.getKernel().setEventLog(log);
        VictimModuleInstaller.install(loader, module, ENGLISH);

        Process first = loader.getKernel().getRunning();
        runToEnd(loader, first, 200000);

        assertEquals("O", loader.getConsole().getOutputText(),
                "the Java fallback kept the program alive");
        List<String> reports = fallbacks(log);
        assertTrue(reports.size() >= 1, "at least one selection reported");
        for (String report : reports) {
            assertEquals("upcall fallback: invalid page_victim result: 99",
                    report);
        }
    }

    // --- acceptance: reset restores the Java strategy ---

    @Test
    void resetRestoresTheJavaStrategy() throws Exception {
        pub.source.sysomat.lang.Program module = VictimModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        victimModule(FIFO_BODY), ENGLISH);
        pub.source.sysomat.lang.Loader loader = newPoolLoader();
        loader.load(assemble(generateUser(threePageProgram())));
        VictimModuleInstaller.install(loader, module, ENGLISH);
        assertInstanceOf(GuestVictimSelector.class,
                loader.getPageFaultHandler().getVictimSelector());

        VictimModuleInstaller.reset(loader);
        assertNull(loader.getPageFaultHandler().getVictimSelector(),
                "reset removes the guest victim selector");

        // The Java strategy still serves the program afterwards.
        runToEnd(loader, loader.getKernel().getRunning(), 200000);
        assertEquals("O", loader.getConsole().getOutputText());

        // Reset is idempotent and safe without a module.
        VictimModuleInstaller.reset(loader);
    }

    @Test
    void reloadDiscardsStaleVictimBookkeeping() throws Exception {
        pub.source.sysomat.lang.Program user =
                assemble(generateUser(threePageProgram()));
        pub.source.sysomat.lang.Program module = VictimModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        victimModule(FIFO_BODY), ENGLISH);
        pub.source.sysomat.lang.Loader loader = newPoolLoader();
        loader.load(user);
        VictimModuleInstaller.install(loader, module, ENGLISH);
        loader.load(user);
        int allocatorNext = loader.getAllocatorNext();
        byte[] ram = loader.getMemory().dump();

        VictimModuleInstaller.reset(loader);

        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertArrayEquals(ram, loader.getMemory().dump());
        assertTrue(loader.getKernelModules().isEmpty());
        assertNull(loader.getPageFaultHandler().getVictimSelector());
        VictimModuleInstaller.install(loader, module, ENGLISH);
        assertEquals(1, loader.getKernelModules().size());
        VictimModuleInstaller.reset(loader);
        assertTrue(loader.getKernelModules().isEmpty());
    }

    // --- no-pool machines (GUI-6a bug fix) ---

    @Test
    void installOnAMachineWithoutFramePoolFailsWithAFriendlyError()
            throws ProgramBuildException {
        // A fresh GUI session creates its machine without a frame pool;
        // the default Loader has no page-fault handler (regression:
        // install used to throw a NullPointerException).
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM, 1024,
                        pub.source.sysomat.kernel.BootInfo
                                .DEFAULT_MAX_PROCESSES);
        assertNull(loader.getPageFaultHandler(),
                "the no-pool loader has no page-fault handler");
        pub.source.sysomat.lang.Program module =
                VictimModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC,
                        victimModule(FIFO_BODY), ENGLISH);
        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> VictimModuleInstaller.install(loader, module, ENGLISH),
                "installing without a frame pool fails early");
        assertEquals(ENGLISH.get("editor.module.validation.noFramePool"),
                failure.getMessage());
        Messages german = Messages.forLocale(Locale.GERMAN);
        IllegalStateException germanFailure = assertThrows(
                IllegalStateException.class,
                () -> VictimModuleInstaller.install(loader, module, german));
        assertEquals(german.get("editor.module.validation.noFramePool"),
                germanFailure.getMessage());
        // The machine stays untouched: no module was mapped.
        assertNull(loader.getPageFaultHandler(),
                "the machine keeps its handler-free state");
        // Reset stays safe on a pool-less machine.
        VictimModuleInstaller.reset(loader);
    }

    // --- build guards ---

    @Test
    void aModuleWithoutPageVictimFailsTheBuild() {
        assertThrows(ProgramBuildException.class,
                () -> VictimModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC,
                        "int other(int x) { return x; }", ENGLISH),
                "a page-replacement module must define page_victim");
    }

    @Test
    void onlySyscModulesAreInstallable() {
        assertThrows(IllegalArgumentException.class,
                () -> VictimModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER,
                        "section .text\nnop\n", ENGLISH),
                "GUI-6a installs SysC modules only");
    }
}