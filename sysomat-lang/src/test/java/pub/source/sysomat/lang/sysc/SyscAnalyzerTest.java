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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tests for the semantic analysis of task T6.2: one test per error
 * type with line and column, plus positive tests for the allowed
 * constructs (char/int interop, pointer comparison, array decay,
 * shadowing, recursion and forward references).
 */
class SyscAnalyzerTest {

    private static void check(String source) throws SyscException {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
    }

    private static void assertError(String source, int line, int column,
            String messagePart) {
        SyscException error = assertThrows(SyscException.class, () -> check(source));
        assertTrue(error.getMessage().contains(messagePart),
                "expected '" + messagePart + "' in: " + error.getMessage());
        assertEquals(line, error.getLine(), error.getMessage());
        assertEquals(column, error.getColumn(), error.getMessage());
    }

    // --- positive tests ---

    @Test
    void acceptsValidProgram() throws SyscException {
        check("int counter;\n"
                + "char* greeting = \"hi\";\n"
                + "int table[10];\n"
                + "int sum(int a, int b) { return a + b; }\n"
                + "int main() {\n"
                + "  int total = 0;\n"
                + "  char c = 'x';\n"
                + "  int* p = &counter;\n"
                + "  total = sum(*p, c);\n"
                + "  for (int i = 0; i < 10; i = i + 1) { table[i] = i; }\n"
                + "  while (total > 0) { total = total - 1; }\n"
                + "  if (total == 0) { return sum(1, 2); }\n"
                + "  return 0;\n"
                + "}");
    }

    @Test
    void acceptsCharIntInterop() throws SyscException {
        check("int f() { char c = 65; int i = c; c = c + 1; i = i + c; return i; }");
    }

    @Test
    void acceptsPointerComparison() throws SyscException {
        check("int f(int* a, int* b) { if (a < b) { return 1; } return a == b; }");
    }

    @Test
    void acceptsArrayDecayToPointerParameter() throws SyscException {
        check("int g(int* p) { return *p; }\n"
                + "int f() { int a[3]; a[0] = 7; return g(a); }");
    }

    @Test
    void acceptsShadowingAndRecursionAndForwardReferences() throws SyscException {
        check("int counter;\n"
                + "int later() { return helper(1); }\n"
                + "int helper(int n) { if (n <= 1) { return 1; } return n * helper(n - 1); }\n"
                + "int f() { int counter = 5; return counter + later(); }");
    }

    @Test
    void acceptsPointerArithmetic() throws SyscException {
        check("int f(int* p) { int* q = p + 1; int d = p - q; return *q + d; }");
    }

    @Test
    void acceptsNonConstantArrayIndex() throws SyscException {
        check("int f(int i) { int a[3]; return a[i]; }");
    }

    @Test
    void acceptsAddressOfElementAndDeref() throws SyscException {
        check("int f() { int a[3]; int* p = &a[1]; a[1] = 2; *p = 3; return *p; }");
    }

    // --- visibility errors ---

    @Test
    void rejectsRegisterNamedGlobal() {
        assertError("int eax;", 1, 1, "collides with a CPU register name");
        assertError("int ebx;", 1, 1, "collides with a CPU register name");
        assertError("int ecx;", 1, 1, "collides with a CPU register name");
        assertError("int edx;", 1, 1, "collides with a CPU register name");
        assertError("int ebp;", 1, 1, "collides with a CPU register name");
        assertError("int esp;", 1, 1, "collides with a CPU register name");
        assertError("int al;", 1, 1, "collides with a CPU register name");
        assertError("int cr0;", 1, 1, "collides with a CPU register name");
        assertError("int cr2;", 1, 1, "collides with a CPU register name");
        assertError("int cr3;", 1, 1, "collides with a CPU register name");
        assertError("int ksp;", 1, 1, "collides with a CPU register name");
    }

    @Test
    void rejectsRegisterNamedFunction() {
        assertError("int eax() { return 0; }", 1, 1,
                "collides with a CPU register name");
    }

    @Test
    void rejectsRegisterNamedLocal() {
        assertError("int f() { int eax; return 0; }", 1, 11,
                "collides with a CPU register name");
    }

    @Test
    void rejectsRegisterNamedParameter() {
        assertError("int f(int eax) { return eax; }", 1, 1,
                "collides with a CPU register name");
    }

    @Test
    void rejectsUndeclaredVariable() {
        assertError("int f() { return y; }", 1, 18, "undeclared variable 'y'");
    }

    @Test
    void rejectsFunctionUsedAsVariable() {
        assertError("int g() { return 1; }\nint f() { return g; }", 2, 18,
                "'g' is a function, not a variable");
    }

    @Test
    void rejectsCallOfNonFunction() {
        assertError("int x;\nint f() { x(); return 0; }", 2, 11,
                "'x' is not a function");
    }

    @Test
    void rejectsUndeclaredFunction() {
        assertError("int f() { return g(); }", 1, 18, "undeclared function 'g'");
    }

    @Test
    void rejectsDuplicateGlobal() {
        assertError("int x;\nint x;", 2, 1, "global 'x' is already declared");
    }

    @Test
    void rejectsDuplicateFunction() {
        assertError("int f() { return 0; }\nint f() { return 1; }", 2, 1,
                "function 'f' is already declared");
    }

    @Test
    void rejectsGlobalFunctionNameCollision() {
        assertError("int x;\nvoid x() { }", 2, 1,
                "'x' is already declared as a global variable");
    }

    @Test
    void rejectsDuplicateLocalInSameScope() {
        assertError("int f() { int x; int x; return 0; }", 1, 18,
                "already declared in this scope");
    }

    @Test
    void rejectsDuplicateParameter() {
        assertError("int f(int a, int a) { return a; }", 1, 1,
                "duplicate parameter 'a'");
    }

    // --- type errors ---

    @Test
    void rejectsAssignmentTypeMismatch() {
        assertError("int f() { char c = 0; c = \"s\"; return 0; }", 1, 27,
                "cannot assign char* to char");
    }

    @Test
    void rejectsArithmeticOnPointerAndString() {
        assertError("int f() { return 1 * \"s\"; }", 1, 22,
                "multiplicative operator needs a numeric expression");
    }

    @Test
    void rejectsComparisonOfIncompatibleTypes() {
        assertError("int f() { int x; char* s; return x == s; }", 1, 34,
                "cannot compare int with char*");
    }

    @Test
    void rejectsComparisonOfDifferentPointers() {
        assertError("int f(char* a, int* b) { return a == b; }", 1, 33,
                "cannot compare char* with int*");
    }

    @Test
    void rejectsVoidFunctionAsValue() {
        assertError("void g() { }\nint f() { return g(); }", 2, 18,
                "void expression cannot be returned as a value");
    }

    @Test
    void rejectsVoidAssignment() {
        assertError("void g() { }\nint f() { int x; x = g(); return 0; }", 2, 22,
                "void expression cannot be assigned");
    }

    @Test
    void rejectsDerefOfNonPointer() {
        assertError("int f() { int x; return *x; }", 1, 26,
                "cannot dereference a int expression");
    }

    @Test
    void rejectsIndexOfNonArray() {
        assertError("int f() { int x; return x[0]; }", 1, 25,
                "cannot index a int expression");
    }

    @Test
    void rejectsVoidVariable() {
        assertError("void x;", 1, 1, "variable cannot be void");
    }

    @Test
    void rejectsVoidParameter() {
        assertError("int f(void a) { return 0; }", 1, 1,
                "parameter 'a' cannot be void");
    }

    // --- lvalue and address errors ---

    @Test
    void rejectsAssignmentToConstant() {
        assertError("int f() { int x; 5 = x; return 0; }", 1, 18,
                "invalid assignment target");
    }

    @Test
    void rejectsAssignmentToArray() {
        assertError("int f() { int a[3]; a = 0; return 0; }", 1, 21,
                "cannot assign to the array 'a'");
    }

    @Test
    void rejectsAddressOfConstant() {
        assertError("int f() { return &1; }", 1, 19,
                "cannot take the address of this expression");
    }

    @Test
    void rejectsAddressOfArray() {
        assertError("int f() { int a[3]; return &a; }", 1, 29,
                "cannot take the address of an array");
    }

    // --- array bounds ---

    @Test
    void rejectsConstantIndexOutOfBounds() {
        assertError("int f() { int a[3]; return a[5]; }", 1, 30,
                "index 5 is out of bounds for int[3]");
    }

    @Test
    void rejectsConstantIndexOutOfBoundsOnAssignment() {
        assertError("int f() { int a[3]; a[9] = 1; return 0; }", 1, 23,
                "index 9 is out of bounds for int[3]");
    }

    @Test
    void rejectsNegativeConstantIndex() {
        assertError("int f() { int a[3]; return a[-1]; }", 1, 30,
                "index -1 is out of bounds for int[3]");
    }

    @Test
    void rejectsNegativeConstantIndexOnAssignment() {
        assertError("int f() { int a[3]; a[-1] = 1; return 0; }", 1, 23,
                "index -1 is out of bounds for int[3]");
    }

    @Test
    void rejectsConstantBinaryExpressionIndexOutOfBounds() {
        assertError("int f() { int a[3]; return a[0-1]; }", 1, 30,
                "index -1 is out of bounds for int[3]");
    }

    @Test
    void rejectsConstantBinaryExpressionIndexOutOfBoundsOnAssignment() {
        assertError("int f() { int a[3]; a[0-1] = 1; return 0; }", 1, 23,
                "index -1 is out of bounds for int[3]");
    }

    @Test
    void acceptsNegativeZeroIndex() throws SyscException {
        check("int f() { int a[3]; return a[-0]; }");
    }

    @Test
    void acceptsConstantBinaryExpressionIndexInBounds() throws SyscException {
        check("int f() { int a[3]; return a[1+1]; }");
        check("int f() { int a[3]; a[2*1] = 1; return 0; }");
    }

    // --- return rules ---

    @Test
    void rejectsValueInVoidFunction() {
        assertError("void g() { return 1; }", 1, 19,
                "void function must not return a value");
    }

    @Test
    void rejectsMissingValueInNonVoidFunction() {
        assertError("int f() { return; }", 1, 11,
                "non-void function must return a value");
    }

    @Test
    void rejectsNonVoidFunctionWithoutReturn() {
        assertError("int f() { int x; x = 1; }", 1, 1,
                "non-void function 'f' has no return statement with a value");
    }

    @Test
    void rejectsReturnTypeMismatch() {
        assertError("char* g() { return 0; }", 1, 20,
                "cannot return int as char*");
    }

    // --- call errors ---

    @Test
    void rejectsArgumentCountMismatch() {
        assertError("int g(int a) { return a; }\nint f() { return g(1, 2); }", 2, 18,
                "expects 1 argument(s), got 2");
    }

    @Test
    void rejectsArgumentTypeMismatch() {
        assertError("int g(char* s) { return 0; }\nint f() { return g(5); }", 2, 20,
                "argument 1 of 'g' expects char*, got int");
    }

    // --- constant initializers ---

    @Test
    void rejectsNonConstantGlobalInitializer() {
        assertError("int x = 1 + 2;", 1, 9,
                "global initializer must be a constant expression");
    }

    @Test
    void rejectsGlobalInitializerTypeMismatch() {
        assertError("char* s = 5;", 1, 11,
                "cannot initialize 's' of type char* with int");
    }

    @Test
    void rejectsStringForIntGlobal() {
        assertError("int x = \"s\";", 1, 9,
                "cannot initialize 'x' of type int with char*");
    }

    @Test
    void rejectsCharConstantOutOfRange() {
        assertError("char c = 300;", 1, 10, "constant 300 is out of range for char");
    }

    @Test
    void rejectsNegativeCharConstant() {
        assertError("char c = -1;", 1, 10, "constant -1 is out of range for char");
    }

    @Test
    void rejectsCharVariableOutOfRange() {
        assertError("int f() { char c; c = 256; return 0; }", 1, 23,
                "constant 256 is out of range for char");
    }

    // --- attributes ---

    @Test
    void rejectsInterruptHandlerWithParameters() {
        assertError("__interrupt(1) int f(int a) { return a; }", 1, 1,
                "__interrupt handler must be void with no parameters");
    }

    @Test
    void rejectsDuplicateInterruptVector() {
        assertError("__interrupt(1) void a() { }\n__interrupt(1) void b() { }", 2, 1,
                "interrupt vector 1 is already used");
    }

    @Test
    void acceptsKernelFunction() {
        assertDoesNotThrow(() -> check("__kernel int f() { return 1; }"));
    }

    @Test
    void rejectsForInitVariableAfterLoop() {
        // C semantics (issue #110): a variable declared in the for-init
        // is scoped to the loop and must not be visible afterwards.
        assertError("int main() {\n"
                + "  for (int i = 0; i < 3; i = i + 1) { }\n"
                + "  return i;\n"
                + "}", 3, 10, "undeclared variable 'i'");
    }

    @Test
    void acceptsForInitVariableInsideLoop() {
        assertDoesNotThrow(() -> check("int main() {\n"
                + "  int sum = 0;\n"
                + "  for (int i = 0; i < 3; i = i + 1) {\n"
                + "    sum = sum + i;\n"
                + "  }\n"
                + "  return sum;\n"
                + "}"));
    }
}
