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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;
import pub.source.sysomat.machine.cpu.CpuState;

/** Tests for GUI-6b trap-handler module installation and reset. */
class TrapModuleInstallerTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int RELOAD = 500;
    private static final Messages ENGLISH = Messages.forLocale(Locale.ENGLISH);

    private final Assembler assembler = new Assembler();

    private static SyscUnit analyze(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return unit;
    }

    private static String generateUser(String source) throws Exception {
        return SyscCodeGenerator.generate(analyze(source));
    }

    private Loader boot(String userSource) throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(assembler.assemble(generateUser(userSource)));
        loader.getTimer().setReload(RELOAD);
        loader.getTimer().setEnabled(true);
        return loader;
    }

    private static int runToEnd(Loader loader, Process first) {
        for (int i = 0; i < 100000; i++) {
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
        assertEquals(0, first.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        return first.getExitCode();
    }

    private static int idtAddress(Loader loader, int vector) {
        return loader.getMemory().readWord(loader.getIdtFrame() + vector * 8);
    }

    private static int idtFlags(Loader loader, int vector) {
        return loader.getMemory().readWord(
                loader.getIdtFrame() + vector * 8 + 4);
    }

    private static int readModuleWord(Loader loader, Program program,
            String symbol) throws Exception {
        int virtual = program.getSymbols().get(symbol);
        int physical = loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
        return loader.getMemory().readWord(physical);
    }

    private void assertSyscallHandler(ProgramEditorModel.Language language,
            String moduleSource) throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(assembler.assemble(String.join("\n",
                "section .text", "start:", "    mov eax, 3",
                "    int 0x80", "loop:", "    jmp loop")));
        TrapModuleInstaller installer = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule module = TrapModuleInstaller.buildModule(
                language, moduleSource, ENGLISH);
        installer.install(loader, module);

        for (int i = 0; i < 2000; i++) {
            loader.getCpu().step();
        }

        assertTrue(loader.getConsole().getOutputText().contains("T"),
                language + " guest syscall handler did not run");
    }

    @Test
    void syscallGateReachesGuestHandlersFromRing3() throws Exception {
        assertSyscallHandler(ProgramEditorModel.Language.SYSC, String.join("\n",
                "__interrupt(128) void onSyscall() {",
                "  asm {",
                "    mov eax, 84",
                "    out 0x60, eax",
                "  }",
                "}"));
        assertSyscallHandler(ProgramEditorModel.Language.ASSEMBLER,
                String.join("\n",
                        "section .text", "org 0xE0000000",
                        "interrupt_0x80:", "    push eax",
                        "    mov eax, 84", "    out 0x60, eax",
                        "    pop eax", "    iret"));
    }

    @Test
    void syscModuleInstallsMultipleHandlersAndResetClearsThem()
            throws Exception {
        TrapModuleInstaller installer = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule module = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, String.join("\n",
                        "int ticks;",
                        "__interrupt(32) void onTimer() { ticks = ticks + 1; }",
                        "__interrupt(128) void onSyscall() { }"), ENGLISH);
        Loader loader = boot("int main() { return 0; }");

        installer.install(loader, module);

        assertEquals(module.getProgram().getSymbols().get("onTimer"),
                idtAddress(loader, 32));
        assertEquals(1, idtFlags(loader, 32));
        assertEquals(7, idtFlags(loader, 128),
                "the syscall gate must allow ring 3");

        installer.reset(loader);
        assertEquals(0, idtAddress(loader, 32));
        assertEquals(0, idtFlags(loader, 32));
        assertEquals(0, idtAddress(loader, 128));
        assertEquals(0, idtFlags(loader, 128));
        installer.reset(loader);
    }

    @Test
    void assemblerModuleInstallsHandlersAndResetClearsThem()
            throws Exception {
        TrapModuleInstaller installer = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule module = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text",
                        "org 0xE0000000",
                        "interrupt_32:",
                        "    iret",
                        "INTERRUPT_0X80:",
                        "    iret"), ENGLISH);
        Loader loader = boot("int main() { return 0; }");

        installer.install(loader, module);

        assertEquals(module.getProgram().getSymbols().get("interrupt_32"),
                idtAddress(loader, 32));
        assertEquals(module.getProgram().getSymbols().get("INTERRUPT_0X80"),
                idtAddress(loader, 128));
        assertEquals(1, idtFlags(loader, 32));
        assertEquals(7, idtFlags(loader, 128));

        installer.reset(loader);
        assertEquals(0, idtFlags(loader, 32));
        assertEquals(0, idtFlags(loader, 128));
    }

    @Test
    void syscTimerHandlerReplacesJavaHandlerAndReturnsCorrectly()
            throws Exception {
        String user = String.join("\n",
                "int main() {",
                "  int i = 0;",
                "  int sum = 0;",
                "  while (i < 1000) {",
                "    sum = sum + i * 3;",
                "    i = i + 1;",
                "  }",
                "  return sum / 7;",
                "}");
        TrapModuleInstaller installer = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule module = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, String.join("\n",
                        "int ticks;",
                        "__interrupt(32) void onTimer() {",
                        "  ticks = ticks + 1;",
                        "}"), ENGLISH);
        Loader loader = boot(user);
        installer.install(loader, module);

        Process first = loader.getKernel().getRunning();
        assertEquals(214071, runToEnd(loader, first));
        assertTrue(readModuleWord(loader, module.getProgram(), "ticks") >= 5,
                "the guest timer handler must run");
    }

    @Test
    void assemblerTimerHandlerReplacesJavaHandlerAndReturnsCorrectly()
            throws Exception {
        String user = String.join("\n",
                "int main() {",
                "  int i = 0;",
                "  while (i < 2000) { i = i + 1; }",
                "  return 0;",
                "}");
        TrapModuleInstaller installer = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule module = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text",
                        "org 0xE0000000",
                        "interrupt_32:",
                        "    push eax",
                        "    mov eax, 84",
                        "    out 0x60, eax",
                        "    pop eax",
                        "    iret"), ENGLISH);
        Loader loader = boot(user);
        installer.install(loader, module);

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first));
        assertTrue(loader.getConsole().getOutputText().contains("T"),
                "the Assembler guest handler must write to the console");
    }

    private static TrapModuleInstaller.BuiltModule timerModule(int value)
            throws Exception {
        return TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text",
                        "org 0xE0000000",
                        "interrupt_32:",
                        "    push eax",
                        "    mov eax, [value]",
                        "    out 0x60, eax",
                        "    pop eax",
                        "    iret",
                        "section .data",
                        "value:",
                        "    dd " + value), ENGLISH);
    }

    @Test
    void reinstallExecutesNewCodeAndDataWithWarmTlbAndReclaimsFrames()
            throws Exception {
        String user = String.join("\n",
                "int main() {",
                "  int i = 0;",
                "  while (i < 2000) { i = i + 1; }",
                "  return 0;",
                "}");
        TrapModuleInstaller installer = new TrapModuleInstaller();
        Loader loader = boot(user);
        LoadedKernelModule first = installer.install(loader, timerModule(65));
        int oldHandler = idtAddress(loader, 32);
        int oldValue = first.getSymbolAddress("value");
        // Fill the TLB with both the old handler and its absolute data reference.
        loader.getMmu().translateAddress(oldHandler, 0,
                loader.getRegisters().getCr3(), false);
        loader.getMmu().translateAddress(oldValue, 0,
                loader.getRegisters().getCr3(), false);

        LoadedKernelModule second = installer.install(loader, timerModule(66));

        assertNotEquals(first.getBaseAddress(), second.getBaseAddress());
        assertEquals(second.getSymbolAddress("interrupt_32"), idtAddress(loader, 32));
        for (int frame : first.getFrameAddresses()) {
            assertTrue(loader.isFrameFree(frame),
                    "the retired module frame must be reusable");
        }

        Process firstProcess = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, firstProcess));
        assertTrue(loader.getConsole().getOutputText().contains("B"),
                "the replacement handler and its relocated data must execute");
        assertFalse(loader.getConsole().getOutputText().contains("A"),
                "the warm TLB must not resurrect the retired handler");

        installer.reset(loader);
        for (int frame : second.getFrameAddresses()) {
            assertTrue(loader.isFrameFree(frame));
        }
    }

    @Test
    void reinstallReplacesOldVectorsAndResetIsSelective() throws Exception {
        TrapModuleInstaller installer = new TrapModuleInstaller();
        TrapModuleInstaller.BuiltModule first = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, String.join("\n",
                        "__interrupt(32) void onTimer() { }",
                        "__interrupt(128) void onSyscall() { }"), ENGLISH);
        TrapModuleInstaller.BuiltModule second = TrapModuleInstaller.buildModule(
                ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                        "section .text",
                        "org 0xE0000000",
                        "interrupt_32:",
                        "    iret"), ENGLISH);
        Loader loader = boot("int main() { return 0; }");

        installer.install(loader, first);
        LoadedKernelModule secondInstalled = installer.install(loader, second);

        assertEquals(0, idtFlags(loader, 128),
                "a vector absent from the new module is cleared");
        assertEquals(secondInstalled.getSymbolAddress("interrupt_32"),
                idtAddress(loader, 32));
        installer.reset(loader);
        assertEquals(0, idtFlags(loader, 32));
    }

    @Test
    void reloadDiscardsStaleTrapBookkeeping() throws Exception {
        String user = "int main() { return 0; }";
        Loader loader = boot(user);
        TrapModuleInstaller installer = new TrapModuleInstaller();
        installer.install(loader, timerModule(65));
        loader.load(assembler.assemble(generateUser(user)));
        int sentinel = 0xE1234000;
        loader.setIdtHandler(32, sentinel, 0);
        int allocatorNext = loader.getAllocatorNext();
        byte[] ram = loader.getMemory().dump();

        installer.reset(loader);

        assertEquals(sentinel, idtAddress(loader, 32),
                "stale vectors must not clear gates of the new machine");
        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertArrayEquals(ram, loader.getMemory().dump());
        assertTrue(loader.getKernelModules().isEmpty());
        installer.install(loader, timerModule(66));
        assertEquals(1, loader.getKernelModules().size());
        installer.reset(loader);
        assertTrue(loader.getKernelModules().isEmpty());
    }

    @Test
    void assemblerIgnoresDataAndEquSymbols() throws Exception {
        String source = String.join("\n",
                "section .text",
                "org 0xE0000000",
                "start:",
                "    mov eax, interrupt_128",
                "interrupt_128 equ 5",
                "section .data",
                "interrupt_14:",
                "    dd 0");
        Program program = assembler.assemble(source);
        assertTrue(program.getSymbols().containsKey("interrupt_14"));
        assertTrue(program.getSymbols().containsKey("interrupt_128"));
        assertThrows(ProgramBuildException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER, source, ENGLISH));
    }

    @Test
    void emptyPageFaultStubsAreRejected() {
        assertThrows(ProgramBuildException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC,
                        "__interrupt(14) void onFault() { }", ENGLISH));
        assertThrows(ProgramBuildException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                                "section .text", "org 0xE0000000",
                                "interrupt_14:", "    iret"), ENGLISH));

        try {
            TrapModuleInstaller.BuiltModule valid = TrapModuleInstaller
                    .buildModule(ProgramEditorModel.Language.ASSEMBLER,
                            String.join("\n", "section .text",
                                    "org 0xE0000000", "interrupt_14:",
                                    "    push eax", "    pop eax",
                                    "    add esp, 4", "    iret"), ENGLISH);
            assertEquals(Set.of(14), valid.getVectors());
        } catch (ProgramBuildException e) {
            throw new AssertionError("a non-empty handler must remain valid", e);
        }
    }

    @Test
    void buildRejectsMissingOrInvalidHandlers() {
        assertThrows(ProgramBuildException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC,
                        "__kernel int helper() { return 1; }", ENGLISH));
        assertThrows(ProgramBuildException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                                "section .text", "org 0xE0000000",
                                "start:", "    ret"), ENGLISH));
        assertThrows(ProgramBuildException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.ASSEMBLER, String.join("\n",
                                "section .text", "org 0xE0000000",
                                "interrupt_256:", "    iret"), ENGLISH));
        assertThrows(IllegalArgumentException.class,
                () -> TrapModuleInstaller.buildModule(null, "source", ENGLISH));
        assertThrows(IllegalArgumentException.class,
                () -> TrapModuleInstaller.buildModule(
                        ProgramEditorModel.Language.SYSC, null, ENGLISH));
    }
}
