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
package pub.source.sysomat.lang.sysc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.cpu.CpuState;
import org.junit.jupiter.api.Test;

/**
 * Tests for task T6.5: kernel modules with {@code __kernel} and
 * {@code __interrupt(n)} functions, their mapping as guest code and
 * the IDT entries that let a SysC handler replace a Java handler. The
 * acceptance criterion: a SysC timer handler replaces the Java handler
 * and returns correctly.
 */
class SyscKernelModuleTest {

    private static final int RAM = 4 * 1024 * 1024;
    /** Small reload so the timer fires many times during the runs. */
    private static final int RELOAD = 500;

    private final Assembler assembler = new Assembler();

    private static Program assembleModule(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return new Assembler().assemble(SyscCodeGenerator.generate(unit, false));
    }

    /** Boots the machine with the user program and enables the timer. */
    private Loader boot(String userSource) throws Exception {
        Program program = assembler.assemble(generateUser(userSource));
        Loader loader = new Loader(RAM);
        loader.load(program);
        loader.getTimer().setReload(RELOAD);
        loader.getTimer().setEnabled(true);
        return loader;
    }

    private static String generateUser(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return SyscCodeGenerator.generate(unit);
    }

    /** Steps the machine until the process ends; returns its exit code. */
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
        return first.getExitCode();
    }

    // --- code generation ---

    /**
     * Golden listing of a kernel module: {@code .text} at the kernel
     * module address, the {@code __interrupt} handler saves its scratch
     * registers and returns with {@code iret}, the {@code __kernel}
     * function is an ordinary function, and there is no {@code _start}.
     */
    @Test
    void goldenModuleListing() throws Exception {
        String source = String.join("\n",
                "int ticks;",
                "__interrupt(32) void onTimer() {",
                "  ticks = ticks + 1;",
                "}",
                "__kernel int helper(int x) {",
                "  return x * 2;",
                "}");
        String expected = String.join("\n",
                "section .text",
                "org 0xe0000000",
                "onTimer:",
                "    push eax    ; sysc 2",
                "    push ecx    ; sysc 2",
                "    push edx    ; sysc 2",
                "    push ebp    ; sysc 2",
                "    mov ebp, esp    ; sysc 2",
                "    mov eax, [ticks]    ; sysc 3",
                "    push eax    ; sysc 3",
                "    mov eax, 1    ; sysc 3",
                "    mov ecx, eax    ; sysc 3",
                "    pop eax    ; sysc 3",
                "    add eax, ecx    ; sysc 3",
                "    mov [ticks], eax    ; sysc 3",
                "    mov esp, ebp    ; sysc 2",
                "    pop ebp    ; sysc 2",
                "    pop edx    ; sysc 2",
                "    pop ecx    ; sysc 2",
                "    pop eax    ; sysc 2",
                "    iret    ; sysc 2",
                "helper:",
                "    push ebp    ; sysc 5",
                "    mov ebp, esp    ; sysc 5",
                "    mov eax, [ebp+8]    ; sysc 6",
                "    push eax    ; sysc 6",
                "    mov eax, 2    ; sysc 6",
                "    mov ecx, eax    ; sysc 6",
                "    pop eax    ; sysc 6",
                "    imul eax, ecx    ; sysc 6",
                "    mov esp, ebp    ; sysc 6",
                "    pop ebp    ; sysc 6",
                "    ret    ; sysc 6",
                "    mov esp, ebp    ; sysc 5",
                "    pop ebp    ; sysc 5",
                "    ret    ; sysc 5",
                "section .data",
                "ticks:",
                "    dd 0",
                "");
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        assertEquals(expected, SyscCodeGenerator.generate(unit, false));
    }

    /**
     * 80386 convention (issue #6): an {@code __interrupt} handler for
     * an error-code vector (8, 13, 14) discards the error code with
     * {@code add esp, 4} before {@code iret}; other vectors return
     * through the frame directly.
     */
    @Test
    void errorCodeHandlerDiscardsErrorCodeBeforeIret() throws Exception {
        String source = String.join("\n",
                "__interrupt(14) void onFault() { }",
                "__interrupt(32) void onTimer() { }");
        String expected = String.join("\n",
                "section .text",
                "org 0xe0000000",
                "onFault:",
                "    push eax    ; sysc 1",
                "    push ecx    ; sysc 1",
                "    push edx    ; sysc 1",
                "    push ebp    ; sysc 1",
                "    mov ebp, esp    ; sysc 1",
                "    mov esp, ebp    ; sysc 1",
                "    pop ebp    ; sysc 1",
                "    pop edx    ; sysc 1",
                "    pop ecx    ; sysc 1",
                "    pop eax    ; sysc 1",
                "    add esp, 4    ; sysc 1",
                "    iret    ; sysc 1",
                "onTimer:",
                "    push eax    ; sysc 2",
                "    push ecx    ; sysc 2",
                "    push edx    ; sysc 2",
                "    push ebp    ; sysc 2",
                "    mov ebp, esp    ; sysc 2",
                "    mov esp, ebp    ; sysc 2",
                "    pop ebp    ; sysc 2",
                "    pop edx    ; sysc 2",
                "    pop ecx    ; sysc 2",
                "    pop eax    ; sysc 2",
                "    iret    ; sysc 2",
                "");
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        assertEquals(expected, SyscCodeGenerator.generate(unit, false));
    }

    @Test
    void kernelFunctionsRejectedInUserMode() throws Exception {
        SyscUnit interrupt = new SyscParser(String.join("\n",
                "int main() { return 0; }",
                "__interrupt(32) void onTimer() { }")).parseUnit();
        SyscAnalyzer.analyze(interrupt);
        assertThrows(SyscException.class,
                () -> SyscCodeGenerator.generate(interrupt));
        SyscUnit kernel = new SyscParser(String.join("\n",
                "int main() { return 0; }",
                "__kernel int helper(int x) { return x; }")).parseUnit();
        SyscAnalyzer.analyze(kernel);
        assertThrows(SyscException.class,
                () -> SyscCodeGenerator.generate(kernel));
    }

    // --- machine integration ---

    /**
     * The acceptance criterion: a SysC timer handler replaces the Java
     * handler and returns correctly. The user program computes a
     * checksum across many timer interrupts; a handler that clobbered
     * the interrupted registers or returned through a broken trap
     * frame would corrupt the sum or crash the machine. The module's
     * tick counter proves the guest handler, not the Java one, ran.
     */
    @Test
    void timerHandlerReplacesJavaHandlerAndReturnsCorrectly() throws Exception {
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
        String module = String.join("\n",
                "int ticks;",
                "__interrupt(32) void onTimer() {",
                "  ticks = ticks + 1;",
                "}");
        Loader loader = boot(user);
        Program moduleProgram = assembleModule(module);
        LoadedKernelModule installedModule = loader.loadKernelModule(moduleProgram);
        SyscUnit moduleUnit = new SyscParser(module).parseUnit();
        SyscAnalyzer.analyze(moduleUnit);
        SyscKernelModules.installInterruptHandlers(loader, moduleUnit,
                installedModule);

        Process first = loader.getKernel().getRunning();
        // sum = 3 * (999 * 1000 / 2) = 1498500; 1498500 / 7 = 214071.
        assertEquals(214071, runToEnd(loader, first));
        int ticks = readModuleWord(loader, moduleProgram, "ticks");
        assertTrue(ticks >= 5, "expected timer ticks, got " + ticks);
    }

    /** Reads a module global through the machine's current mappings. */
    private static int readModuleWord(Loader loader, Program program,
            String symbol) throws Exception {
        int virtual = program.getSymbols().get(symbol);
        int physical = loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
        return loader.getMemory().readWord(physical);
    }

    /**
     * A guest handler reaches the devices: it writes one character to
     * the console port through an {@code asm} block, which only works
     * in ring 0 and with a correct trap frame.
     */
    @Test
    void handlerWritesConsoleViaAsmBlock() throws Exception {
        String user = String.join("\n",
                "int main() {",
                "  int i = 0;",
                "  while (i < 2000) {",
                "    i = i + 1;",
                "  }",
                "  return 0;",
                "}");
        String module = String.join("\n",
                "int ticks;",
                "__interrupt(32) void onTimer() {",
                "  ticks = ticks + 1;",
                "  if (ticks == 1) {",
                "    asm {",
                "      mov eax, 84",
                "      out 0x60, eax",
                "    }",
                "  }",
                "}");
        Loader loader = boot(user);
        Program moduleProgram = assembleModule(module);
        LoadedKernelModule installedModule = loader.loadKernelModule(moduleProgram);
        SyscUnit moduleUnit = new SyscParser(module).parseUnit();
        SyscAnalyzer.analyze(moduleUnit);
        SyscKernelModules.installInterruptHandlers(loader, moduleUnit,
                installedModule);

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first));
        assertEquals("T", loader.getConsole().getOutputText());
    }

    // --- loader guards ---

    @Test
    void syscallHandlerUsesDpl3() throws Exception {
        Loader loader = boot("int main() { return 0; }");
        String module = "__interrupt(128) void onSyscall() { }";
        Program program = assembleModule(module);
        LoadedKernelModule installedModule = loader.loadKernelModule(program);
        SyscUnit unit = new SyscParser(module).parseUnit();
        SyscAnalyzer.analyze(unit);

        SyscKernelModules.installInterruptHandlers(loader, unit, installedModule);

        int entry = loader.getIdtFrame() + 128 * 8;
        assertEquals(7, loader.getMemory().readWord(entry + 4),
                "present plus DPL 3 allows ring-3 int 0x80");
    }

    @Test
    void missingLaterHandlerLeavesAllPreviousGatesUntouched() throws Exception {
        Loader loader = boot("int main() { return 0; }");
        Program program = assembleModule(
                "__interrupt(32) void onTimer() { }");
        LoadedKernelModule installed = loader.loadKernelModule(program);
        SyscUnit unit = new SyscParser(String.join("\n",
                "__interrupt(32) void onTimer() { }",
                "__interrupt(128) void missingHandler() { }")).parseUnit();
        SyscAnalyzer.analyze(unit);

        assertThrows(SyscException.class, () ->
                SyscKernelModules.installInterruptHandlers(loader, unit, installed));

        assertEquals(0, loader.getMemory().readWord(loader.getIdtFrame() + 32 * 8 + 4));
        assertEquals(0, loader.getMemory().readWord(loader.getIdtFrame() + 128 * 8 + 4));
        loader.unloadKernelModule(installed);
    }

    @Test
    void kernelModuleGuards() throws Exception {
        Loader loader = boot("int main() { return 0; }");
        assertThrows(IllegalArgumentException.class,
                () -> loader.loadKernelModule(null));
        // A module at user addresses must not map into the machine.
        Program userAddressed = assembler.assemble(String.join("\n",
                "section .text",
                "f:",
                "    ret"));
        assertThrows(IllegalArgumentException.class,
                () -> loader.loadKernelModule(userAddressed));
        assertThrows(IllegalArgumentException.class,
                () -> loader.setIdtHandler(256, 0xE0000000, 0));
        assertThrows(IllegalArgumentException.class,
                () -> loader.setIdtHandler(0, 0xE0000000, 4));
        Loader fresh = new Loader(RAM);
        assertThrows(IllegalStateException.class,
                () -> fresh.setIdtHandler(0, 0xE0000000, 0));
    }
}