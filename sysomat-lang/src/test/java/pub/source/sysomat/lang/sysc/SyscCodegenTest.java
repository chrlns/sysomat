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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.Segment;
import pub.source.sysomat.machine.cpu.CpuState;
import org.junit.jupiter.api.Test;

/**
 * Tests for the code generator of task T6.3: a golden listing of the
 * generated assembler (expressions, variables, control flow, the
 * {@code _start} entry), the proof that the {@code Assembler} of
 * T4.1 processes the commented output, and end-to-end runs whose
 * exit codes verify the generated instructions.
 */
class SyscCodegenTest {

    private static final int RAM = 4 * 1024 * 1024;

    private final Assembler assembler = new Assembler();

    private static String generate(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return SyscCodeGenerator.generate(unit);
    }

    /** Runs the generated program and returns the exit code. */
    private int runForExitCode(String source) throws Exception {
        Program program = assembler.assemble(generate(source));
        Loader loader = new Loader(RAM);
        loader.load(program);
        Process first = loader.getKernel().getRunning();
        for (int i = 0; i < 20000; i++) {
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

    @Test
    void executesProgramWithBracesInAsmComments() throws Exception {
        assertEquals(42, runForExitCode(String.join("\n",
                "int main() {",
                "  asm {",
                "    nop ; }",
                "    nop ; {",
                "  }",
                "  return 42;",
                "}")));
    }

    // --- golden listing ---

    @Test
    void goldenCodeForSimpleProgram() throws Exception {
        String source = String.join("\n",
                "int counter;",
                "int main() {",
                "  int i = 0;",
                "  int sum = 0;",
                "  counter = 3;",
                "  while (i < counter) {",
                "    sum = sum + i;",
                "    i = i + 1;",
                "  }",
                "  if (sum == 3) {",
                "    return 42;",
                "  }",
                "  return 7;",
                "}");
        String expected = String.join("\n",
                "section .text",
                "_start:",
                "    call main",
                "    mov ebx, eax    ; exit code from main",
                "    mov eax, 1      ; syscall exit",
                "    int 0x80",
                "    hlt",
                "main:",
                "    push ebp    ; sysc 2",
                "    mov ebp, esp    ; sysc 2",
                "    sub esp, 8    ; sysc 2",
                "    mov eax, 0    ; sysc 3",
                "    mov [ebp-4], eax    ; sysc 3",
                "    mov eax, 0    ; sysc 4",
                "    mov [ebp-8], eax    ; sysc 4",
                "    mov eax, 3    ; sysc 5",
                "    mov [counter], eax    ; sysc 5",
                "    .L1:    ; sysc 6",
                "    mov eax, [ebp-4]    ; sysc 6",
                "    push eax    ; sysc 6",
                "    mov eax, [counter]    ; sysc 6",
                "    mov ecx, eax    ; sysc 6",
                "    pop eax    ; sysc 6",
                "    cmp eax, ecx    ; sysc 6",
                "    mov eax, 0    ; sysc 6",
                "    jge .L3    ; sysc 6",
                "    mov eax, 1    ; sysc 6",
                "    .L3:    ; sysc 6",
                "    test eax, eax    ; sysc 6",
                "    jz .L2    ; sysc 6",
                "    mov eax, [ebp-8]    ; sysc 7",
                "    push eax    ; sysc 7",
                "    mov eax, [ebp-4]    ; sysc 7",
                "    mov ecx, eax    ; sysc 7",
                "    pop eax    ; sysc 7",
                "    add eax, ecx    ; sysc 7",
                "    mov [ebp-8], eax    ; sysc 7",
                "    mov eax, [ebp-4]    ; sysc 8",
                "    push eax    ; sysc 8",
                "    mov eax, 1    ; sysc 8",
                "    mov ecx, eax    ; sysc 8",
                "    pop eax    ; sysc 8",
                "    add eax, ecx    ; sysc 8",
                "    mov [ebp-4], eax    ; sysc 8",
                "    jmp .L1    ; sysc 6",
                "    .L2:    ; sysc 6",
                "    mov eax, [ebp-8]    ; sysc 10",
                "    push eax    ; sysc 10",
                "    mov eax, 3    ; sysc 10",
                "    mov ecx, eax    ; sysc 10",
                "    pop eax    ; sysc 10",
                "    cmp eax, ecx    ; sysc 10",
                "    mov eax, 0    ; sysc 10",
                "    jne .L4    ; sysc 10",
                "    mov eax, 1    ; sysc 10",
                "    .L4:    ; sysc 10",
                "    test eax, eax    ; sysc 10",
                "    jz .L5    ; sysc 10",
                "    mov eax, 42    ; sysc 11",
                "    mov esp, ebp    ; sysc 11",
                "    pop ebp    ; sysc 11",
                "    ret    ; sysc 11",
                "    .L5:    ; sysc 10",
                "    mov eax, 7    ; sysc 13",
                "    mov esp, ebp    ; sysc 13",
                "    pop ebp    ; sysc 13",
                "    ret    ; sysc 13",
                "    mov esp, ebp    ; sysc 2",
                "    pop ebp    ; sysc 2",
                "    ret    ; sysc 2",
                "section .data",
                "counter:",
                "    dd 0",
                "");
        assertEquals(expected, generate(source));
    }

    @Test
    void everyInstructionCarriesItsSourceLine() throws Exception {
        String source = String.join("\n",
                "int main() {",
                "  int x = 1;",
                "  x = x + 41;",
                "  return x;",
                "}");
        String generated = generate(source);
        assertTrue(generated.contains("mov eax, 1    ; sysc 2"), generated);
        assertTrue(generated.contains("add eax, ecx    ; sysc 3"), generated);
        assertTrue(generated.contains("mov eax, 41    ; sysc 3"), generated);
    }

    // --- the assembler of T4.1 processes the output ---

    @Test
    void assemblerProcessesGeneratedCode() throws Exception {
        String[] sources = {
            String.join("\n",
                    "int main() {",
                    "  int x = 7;",
                    "  int y = 3;",
                    "  if (x * y == 21 && x / y == 2) { return 1; }",
                    "  if (x % y == 1) { return 2; }",
                    "  return 9;",
                    "}"),
            String.join("\n",
                    "int counter;",
                    "char flag;",
                    "int main() {",
                    "  int i = 0;",
                    "  int sum = 0;",
                    "  counter = 3;",
                    "  flag = 'x';",
                    "  while (i < counter) {",
                    "    sum = sum + i;",
                    "    i = i + 1;",
                    "  }",
                    "  for (int k = 0; k < 2; k = k + 1) {",
                    "    sum = sum + 10;",
                    "  }",
                    "  if (sum == 3 + 20 && flag == 'x' && counter == 3) {",
                    "    return 42;",
                    "  }",
                    "  return 7;",
                    "}"),
            String.join("\n",
                    "int main() {",
                    "  int a = 1;",
                    "  int b = 0;",
                    "  if (a && !b) { return 5; }",
                    "  if (a || b) { return 6; }",
                    "  if (!(a && b)) { return 7; }",
                    "  return 9;",
                    "}"),
        };
        for (String source : sources) {
            Program program = assembler.assemble(generate(source));
            Segment text = program.getSegment(".text");
            assertNotNull(text, "generated code has a .text segment");
            assertTrue(text.getData().length > 0);
        }
    }

    // --- end-to-end runs ---

    @Test
    void startCallsMainAndExitsWithItsResult() throws Exception {
        String source = String.join("\n",
                "int main() {",
                "  return 42;",
                "}");
        assertEquals(42, runForExitCode(source));
    }

    @Test
    void arithmeticAndDivisionRun() throws Exception {
        String source = String.join("\n",
                "int main() {",
                "  int x = 7;",
                "  int y = 3;",
                "  if (x * y != 21 || x / y != 2) { return 9; }",
                "  if (x % y != 1) { return 8; }",
                "  if (-5 / 2 != -2 || -5 % 2 != -1) { return 7; }",
                "  if (x + y != 10 || x - y != 4) { return 6; }",
                "  return 3;",
                "}");
        assertEquals(3, runForExitCode(source));
    }

    @Test
    void logicAndComparisonRun() throws Exception {
        String source = String.join("\n",
                "int main() {",
                "  int a = 1;",
                "  int b = 0;",
                "  if (a && !b) { return 5; }",
                "  if (a || b) { return 6; }",
                "  if (!(a && b)) { return 7; }",
                "  return 9;",
                "}");
        assertEquals(5, runForExitCode(source));
    }

    @Test
    void loopsGlobalsAndCharsRun() throws Exception {
        String source = String.join("\n",
                "int counter;",
                "char flag;",
                "int main() {",
                "  int i = 0;",
                "  int sum = 0;",
                "  counter = 3;",
                "  flag = 'x';",
                "  while (i < counter) {",
                "    sum = sum + i;",
                "    i = i + 1;",
                "  }",
                "  for (int k = 0; k < 2; k = k + 1) {",
                "    sum = sum + 10;",
                "  }",
                "  if (sum == 3 + 20 && flag == 'x' && counter == 3) {",
                "    return 42;",
                "  }",
                "  return 7;",
                "}");
        assertEquals(42, runForExitCode(source));
    }

    @Test
    void missingMainIsRejected() throws Exception {
        SyscException error = assertThrows(SyscException.class,
                () -> generate("int f() { return 1; }"));
        assertTrue(error.getMessage().contains("no main function"),
                error.getMessage());
    }

    @Test
    void mainWithParametersIsRejected() throws Exception {
        SyscException error = assertThrows(SyscException.class,
                () -> generate("int main(int x) { return x; }"));
        assertTrue(error.getMessage().contains("main must not have parameters"),
                error.getMessage());
    }

    @Test
    void pointerDifferenceUsesIdivNotSar() throws Exception {
        // Issue #109: pointer subtraction must use idiv (truncate toward
        // zero), not sar (floor toward -inf), for element sizes 2 and 4.
        String source = "int main() {\n"
                + "  int x;\n"
                + "  int* p = &x;\n"
                + "  int* q = &x;\n"
                + "  int diff = q - p;\n"
                + "  return diff;\n"
                + "}";
        String asm = generate(source);
        assertTrue(asm.contains("idiv"), "pointer difference must use idiv: " + asm);
        assertTrue(!asm.contains("sar eax, 2"), "pointer difference must not use sar: " + asm);
        assertTrue(!asm.contains("sar eax, 1"), "pointer difference must not use sar: " + asm);
    }

    // --- Issue #195: &&/|| short-circuit with side-effecting operands ---

    @Test
    void logicAndShortCircuitsWhenLeftIsFalse() throws Exception {
        // Issue #195: && must skip the RHS when the LHS is false.
        // f() increments the global counter; if it is called, the test fails.
        String source = String.join("\n",
                "int counter;",
                "int f() { counter = counter + 1; return 1; }",
                "int main() {",
                "  int x = 0;",
                "  if (x && f()) { return 9; }",
                "  return counter;",
                "}");
        assertEquals(0, runForExitCode(source),
                "f() must not be called when LHS of && is false");
    }

    @Test
    void logicOrShortCircuitsWhenLeftIsTrue() throws Exception {
        // Issue #195: || must skip the RHS when the LHS is true.
        String source = String.join("\n",
                "int counter;",
                "int f() { counter = counter + 1; return 0; }",
                "int main() {",
                "  int x = 1;",
                "  if (x || f()) { return counter; }",
                "  return 9;",
                "}");
        assertEquals(0, runForExitCode(source),
                "f() must not be called when LHS of || is true");
    }

    @Test
    void logicAndEvaluatesRightOnceWhenLeftIsTrue() throws Exception {
        // Issue #195: && must evaluate the RHS exactly once when LHS is true.
        String source = String.join("\n",
                "int counter;",
                "int f() { counter = counter + 1; return 1; }",
                "int main() {",
                "  int x = 1;",
                "  if (x && f()) { return counter; }",
                "  return 9;",
                "}");
        assertEquals(1, runForExitCode(source),
                "f() must be called exactly once when LHS of && is true");
    }

    @Test
    void logicOrEvaluatesRightOnceWhenLeftIsFalse() throws Exception {
        // Issue #195: || must evaluate the RHS exactly once when LHS is false.
        String source = String.join("\n",
                "int counter;",
                "int f() { counter = counter + 1; return 1; }",
                "int main() {",
                "  int x = 0;",
                "  if (x || f()) { return counter; }",
                "  return 9;",
                "}");
        assertEquals(1, runForExitCode(source),
                "f() must be called exactly once when LHS of || is false");
    }

    @Test
    void logicAndDoesNotDoubleEvaluateOperands() throws Exception {
        // Issue #146/#195: each operand of && is evaluated at most once.
        // The LHS has a side effect; it must be evaluated exactly once.
        String source = String.join("\n",
                "int counter;",
                "int g() { counter = counter + 1; return 1; }",
                "int main() {",
                "  if (g() && 1) { return counter; }",
                "  return 9;",
                "}");
        assertEquals(1, runForExitCode(source),
                "LHS of && must be evaluated exactly once, not twice");
    }

    @Test
    void logicOrDoesNotDoubleEvaluateOperands() throws Exception {
        // Issue #146/#195: each operand of || is evaluated at most once.
        String source = String.join("\n",
                "int counter;",
                "int g() { counter = counter + 1; return 0; }",
                "int main() {",
                "  if (g() || 1) { return counter; }",
                "  return 9;",
                "}");
        assertEquals(1, runForExitCode(source),
                "LHS of || must be evaluated exactly once, not twice");
    }

    @Test
    void generateWithoutAnalyzeThrows() throws Exception {
        SyscUnit unit = new SyscParser("int main() { return 0; }").parseUnit();
        assertThrows(SyscException.class, () -> SyscCodeGenerator.generate(unit));
        assertThrows(SyscException.class, () -> SyscCodeGenerator.generate(unit, false));
    }
}