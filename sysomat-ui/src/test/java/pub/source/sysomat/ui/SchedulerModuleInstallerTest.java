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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.scheduler.RoundRobinScheduler;
import pub.source.sysomat.scheduler.Scheduler;

/**
 * Tests for GUI-5: the UI installs a SysC scheduler kernel module
 * into the running machine. A valid module steers the scheduling
 * order (the guest picks the highest ready PID instead of the Java
 * round-robin), an invalid guest result falls back visibly through
 * the kernel's event log, reset restores the Java strategy, and the
 * build rejects sources without {@code sched_pick} and languages
 * other than SysC.
 */
class SchedulerModuleInstallerTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final Messages ENGLISH = Messages.forLocale(Locale.ENGLISH);

    // --- helpers (mirroring the core's SyscUpcallTest patterns) ---

    /** A program that writes one character, yields once and exits. */
    private static String charProgram(char c) {
        return String.join("\n",
                "char ch;",
                "int main() {",
                "  ch = '" + c + "';",
                "  asm {",
                "    mov eax, 2",
                "    mov ebx, ch",
                "    mov ecx, 1",
                "    int 0x80",
                "    mov eax, 3",
                "    int 0x80",
                "  }",
                "  return 0;",
                "}");
    }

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

    private static boolean[] frameFreeStates(
            pub.source.sysomat.lang.Loader loader) {
        boolean[] states = new boolean[loader.getRamSize() / Mmu.PAGE_SIZE];
        for (int i = 0; i < states.length; i++) {
            states[i] = loader.isFrameFree(i * Mmu.PAGE_SIZE);
        }
        return states;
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

    // --- acceptance: the installed module steers the scheduling ---

    @Test
    void aValidModuleSteersTheSchedulingOrder() throws Exception {
        String moduleSource = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  int best = -1;",
                "  int i = 0;",
                "  while (i < n) {",
                "    if (best < 0 || ready[i] > best) {",
                "      best = ready[i];",
                "    }",
                "    i = i + 1;",
                "  }",
                "  return best;",
                "}");
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));
        loader.createProcess(assemble(generateUser(charProgram('3'))));

        pub.source.sysomat.lang.Program module = SchedulerModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        moduleSource, ENGLISH);
        EventLog log = new EventLog();
        log.attach(loader.getCpu());
        loader.getKernel().setEventLog(log);
        SchedulerModuleInstaller.install(loader, module);
        assertInstanceOf(GuestScheduler.class,
                loader.getKernel().getScheduler(),
                "installing swaps in the guest scheduler");

        Process first = loader.getKernel().getRunning();
        runToEnd(loader, first, 200000);

        assertEquals("132", loader.getConsole().getOutputText(),
                "the guest picked the highest ready PID every time");
        assertTrue(fallbacks(log).isEmpty(), "no pick needed a fallback");
    }

    // --- acceptance: an invalid decision falls back visibly ---

    @Test
    void anInvalidGuestResultFallsBackThroughTheEventLog()
            throws Exception {
        String moduleSource = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  return 99;",
                "}");
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));

        pub.source.sysomat.lang.Program module = SchedulerModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        moduleSource, ENGLISH);
        EventLog log = new EventLog();
        log.attach(loader.getCpu());
        loader.getKernel().setEventLog(log);
        SchedulerModuleInstaller.install(loader, module);

        Process first = loader.getKernel().getRunning();
        runToEnd(loader, first, 200000);

        assertEquals("12", loader.getConsole().getOutputText(),
                "the Java round-robin kept the processes running");
        List<String> reports = fallbacks(log);
        assertTrue(reports.size() >= 1, "at least one pick reported");
        for (String report : reports) {
            assertEquals("upcall fallback: invalid sched_pick result: 99",
                    report);
        }
    }

    @Test
    void schedulerAndTrapModulesCoexistAndBothExecute() throws Exception {
        String schedulerSource = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  int best = -1;",
                "  int i = 0;",
                "  while (i < n) {",
                "    if (best < 0 || ready[i] > best) { best = ready[i]; }",
                "    i = i + 1;",
                "  }",
                "  return best;",
                "}");
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));
        loader.createProcess(assemble(generateUser(charProgram('3'))));
        pub.source.sysomat.lang.Program schedulerModule =
                SchedulerModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC, schedulerSource, ENGLISH);
        LoadedKernelModule scheduler = SchedulerModuleInstaller.install(
                loader, schedulerModule);

        TrapModuleInstaller traps = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule trapModule = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, String.join("\n",
                        "int ticks;",
                        "__interrupt(32) void onTimer() {",
                        "  ticks = ticks + 1;",
                        "}"), ENGLISH);
        LoadedKernelModule trap = traps.install(loader, trapModule);

        assertNotEquals(scheduler.getBaseAddress(), trap.getBaseAddress());
        assertEquals(2, loader.getKernelModules().size());
        loader.getTimer().setReload(20);
        loader.getTimer().setEnabled(true);

        runToEnd(loader, loader.getKernel().getRunning(), 200000);

        assertEquals("132", loader.getConsole().getOutputText(),
                "the relocated guest scheduler still steers all processes");
        int ticks = readVirtualWord(loader, trap.getSymbolAddress("ticks"));
        assertTrue(ticks > 0, "the coexisting trap module must also execute");

        traps.reset(loader);
        SchedulerModuleInstaller.reset(loader);
        assertTrue(loader.getKernelModules().isEmpty());
        for (int frame : scheduler.getFrameAddresses()) {
            assertTrue(loader.isFrameFree(frame));
        }
        for (int frame : trap.getFrameAddresses()) {
            assertTrue(loader.isFrameFree(frame));
        }
    }

    private static int readVirtualWord(
            pub.source.sysomat.lang.Loader loader, int virtual) throws Exception {
        int physical = loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
        return loader.getMemory().readWord(physical);
    }

    // --- acceptance: reset restores the Java strategy ---

    @Test
    void resetRestoresTheJavaStrategy() throws Exception {
        String moduleSource = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  return ready[0];",
                "}");
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));
        pub.source.sysomat.lang.Program module = SchedulerModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        moduleSource, ENGLISH);
        SchedulerModuleInstaller.install(loader, module);

        GuestScheduler guest = assertInstanceOf(GuestScheduler.class,
                loader.getKernel().getScheduler());
        SchedulerModuleInstaller.reset(loader);
        assertInstanceOf(RoundRobinScheduler.class,
                loader.getKernel().getScheduler(),
                "reset removes the guest scheduler");
        assertSame(guest.getFallback(), loader.getKernel().getScheduler(),
                "reset restores exactly the wrapped Java strategy");

        // Reset is idempotent and safe without a module.
        SchedulerModuleInstaller.reset(loader);
    }

    @Test
    void failedActivationRestoresMachineAndAllocatorExactly() throws Exception {
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        pub.source.sysomat.lang.Program invalid = assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    ret"));
        int oldEip = loader.getRegisters().getEip();
        loader.getRegisters().setEip(
                pub.source.sysomat.lang.Loader.KERNEL_MODULE_VA);
        Scheduler scheduler = loader.getKernel().getScheduler();
        int allocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> tables = loader.getSharedTablesCopy();
        byte[] ram = loader.getMemory().dump();
        boolean[] freeStates = frameFreeStates(loader);

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> SchedulerModuleInstaller.install(loader, invalid));

        assertTrue(failure.getMessage().contains("unknown symbol"),
                "the activation failure must not be masked by rollback");
        assertSame(scheduler, loader.getKernel().getScheduler());
        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertEquals(tables, loader.getSharedTablesCopy());
        assertArrayEquals(ram, loader.getMemory().dump());
        assertArrayEquals(freeStates, frameFreeStates(loader));
        assertTrue(loader.getKernelModules().isEmpty());

        loader.getRegisters().setEip(oldEip);
        pub.source.sysomat.lang.Program valid = SchedulerModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        "__kernel int sched_pick(int current, int* ready, int n) {"
                                + " return current; }", ENGLISH);
        SchedulerModuleInstaller.install(loader, valid);
        assertEquals(1, loader.getKernelModules().size());
        SchedulerModuleInstaller.reset(loader);
        assertTrue(loader.getKernelModules().isEmpty());
    }

    @Test
    void reloadDiscardsStaleSchedulerBookkeeping() throws Exception {
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        pub.source.sysomat.lang.Program user =
                assemble(generateUser(charProgram('1')));
        pub.source.sysomat.lang.Program module = SchedulerModuleInstaller
                .buildModule(ProgramEditorModel.Language.SYSC,
                        "__kernel int sched_pick(int current, int* ready, int n) {"
                                + " return current; }", ENGLISH);
        loader.load(user);
        SchedulerModuleInstaller.install(loader, module);
        loader.load(user);
        int allocatorNext = loader.getAllocatorNext();
        byte[] ram = loader.getMemory().dump();

        SchedulerModuleInstaller.reset(loader);

        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertArrayEquals(ram, loader.getMemory().dump());
        assertTrue(loader.getKernelModules().isEmpty());
        SchedulerModuleInstaller.install(loader, module);
        assertEquals(1, loader.getKernelModules().size());
        SchedulerModuleInstaller.reset(loader);
        assertTrue(loader.getKernelModules().isEmpty());
    }

    // --- build guards ---

    @Test
    void aModuleWithoutSchedPickFailsTheBuild() {
        assertThrows(ProgramBuildException.class,
                () -> SchedulerModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC,
                        "int other(int x) { return x; }", ENGLISH),
                "a scheduler module must define sched_pick");
    }

    @Test
    void onlySyscModulesAreInstallable() {
        assertThrows(IllegalArgumentException.class,
                () -> SchedulerModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER,
                        "section .text\nnop\n", ENGLISH),
                "GUI-5 installs SysC modules only");
    }
}