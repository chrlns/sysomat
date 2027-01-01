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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.lang.sysc.SyscExpression.Assign;
import pub.source.sysomat.lang.sysc.SyscExpression.Binary;
import pub.source.sysomat.lang.sysc.SyscExpression.BinaryOp;
import pub.source.sysomat.lang.sysc.SyscExpression.Call;
import pub.source.sysomat.lang.sysc.SyscExpression.CharLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.Index;
import pub.source.sysomat.lang.sysc.SyscExpression.NumberLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.StringLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.Unary;
import pub.source.sysomat.lang.sysc.SyscExpression.UnaryOp;
import pub.source.sysomat.lang.sysc.SyscExpression.Variable;
import pub.source.sysomat.lang.sysc.SyscStatement.Block;
import pub.source.sysomat.lang.sysc.SyscStatement.ExpressionStatement;
import pub.source.sysomat.lang.sysc.SyscStatement.For;
import pub.source.sysomat.lang.sysc.SyscStatement.If;
import pub.source.sysomat.lang.sysc.SyscStatement.LocalDeclaration;
import pub.source.sysomat.lang.sysc.SyscStatement.Return;
import pub.source.sysomat.lang.sysc.SyscStatement.While;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the SysC parser of task T6.1: positive and negative tests
 * per grammar construct. Negative tests assert that the reported
 * {@link SyscException} carries line and column.
 */
class SyscParserTest {

    private static SyscUnit parse(String source) throws SyscException {
        return new SyscParser(source).parseUnit();
    }

    private static SyscFunction onlyFunction(String source) throws SyscException {
        SyscUnit unit = parse(source);
        assertEquals(1, unit.getFunctions().size(), "one function");
        return unit.getFunctions().get(0);
    }

    private static SyscGlobal onlyGlobal(String source) throws SyscException {
        SyscUnit unit = parse(source);
        assertEquals(1, unit.getGlobals().size(), "one global");
        return unit.getGlobals().get(0);
    }

    private static void assertError(String source, int line, int column,
            String messagePart) {
        SyscException error = assertThrows(SyscException.class, () -> parse(source));
        assertEquals(line, error.getLine(), "line of: " + error.getMessage());
        assertEquals(column, error.getColumn(), "column of: " + error.getMessage());
        assertTrue(error.getMessage().contains(messagePart), error.getMessage());
    }

    // --- compilation unit and globals ---

    @Test
    void parsesEmptyUnit() throws SyscException {
        SyscUnit unit = parse("");
        assertTrue(unit.getGlobals().isEmpty());
        assertTrue(unit.getFunctions().isEmpty());
    }

    @Test
    void parsesGlobalWithoutInitializer() throws SyscException {
        SyscGlobal global = onlyGlobal("int counter;");
        assertEquals(SyscType.Kind.INT, global.getType().getKind());
        assertEquals("counter", global.getName());
        assertNull(global.getInitializer());
        assertEquals(1, global.getLine());
    }

    @Test
    void parsesGlobalWithInitializer() throws SyscException {
        SyscGlobal global = onlyGlobal("int answer = 42;");
        NumberLiteral value = assertInstanceOf(NumberLiteral.class,
                global.getInitializer());
        assertEquals(42L, value.getValue());
    }

    @Test
    void parsesGlobalPointer() throws SyscException {
        SyscGlobal global = onlyGlobal("char* message;");
        assertEquals(SyscType.Kind.POINTER, global.getType().getKind());
        assertEquals(SyscType.Kind.CHAR, global.getType().getElementType().getKind());
    }

    @Test
    void parsesGlobalArray() throws SyscException {
        SyscGlobal global = onlyGlobal("int table[10];");
        assertTrue(global.getType().isArray());
        assertEquals(10, global.getType().getArraySize());
        assertEquals(SyscType.Kind.INT, global.getType().getKind());
    }

    @Test
    void parsesSeveralGlobalsAndFunctions() throws SyscException {
        SyscUnit unit = parse("int a;\nint f() { return 0; }\nchar b;");
        assertEquals(2, unit.getGlobals().size());
        assertEquals(1, unit.getFunctions().size());
        assertEquals("a", unit.getGlobals().get(0).getName());
        assertEquals("b", unit.getGlobals().get(1).getName());
    }

    // --- functions ---

    @Test
    void parsesSimpleFunction() throws SyscException {
        SyscFunction function = onlyFunction("int main() { return 0; }");
        assertEquals("main", function.getName());
        assertEquals(SyscType.Kind.INT, function.getReturnType().getKind());
        assertTrue(function.getParameters().isEmpty());
        assertFalse(function.isKernel());
        assertEquals(-1, function.getInterruptVector());
        Return ret = assertInstanceOf(Return.class,
                function.getBody().getStatements().get(0));
        assertEquals(0L, assertInstanceOf(NumberLiteral.class, ret.getValue())
                .getValue());
    }

    @Test
    void parsesVoidFunctionWithEmptyBody() throws SyscException {
        SyscFunction function = onlyFunction("void f() { }");
        assertEquals(SyscType.Kind.VOID, function.getReturnType().getKind());
        assertTrue(function.getBody().getStatements().isEmpty());
    }

    @Test
    void parsesFunctionWithParameters() throws SyscException {
        SyscFunction function = onlyFunction(
                "int add(int a, char* s) { return a; }");
        assertEquals(2, function.getParameters().size());
        assertEquals("a", function.getParameters().get(0).getName());
        assertEquals(SyscType.Kind.INT,
                function.getParameters().get(0).getType().getKind());
        assertEquals("s", function.getParameters().get(1).getName());
        assertEquals(SyscType.Kind.CHAR, function.getParameters().get(1)
                .getType().getElementType().getKind());
    }

    @Test
    void parsesKernelAttribute() throws SyscException {
        SyscFunction function = onlyFunction("__kernel int f() { return 1; }");
        assertTrue(function.isKernel());
        assertEquals(-1, function.getInterruptVector());
    }

    @Test
    void parsesInterruptAttribute() throws SyscException {
        SyscFunction function = onlyFunction("__interrupt(32) void tick() { }");
        assertFalse(function.isKernel());
        assertEquals(32, function.getInterruptVector());
    }

    @Test
    void parsesBothAttributes() throws SyscException {
        SyscFunction function = onlyFunction(
                "__kernel __interrupt(14) int handler() { return 0; }");
        assertTrue(function.isKernel());
        assertEquals(14, function.getInterruptVector());
    }

    // --- statements ---

    @Test
    void parsesIfWithElse() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { if (x) y = 1; else y = 2; return 0; }");
        List<SyscStatement> statements = function.getBody().getStatements();
        If iff = assertInstanceOf(If.class, statements.get(0));
        assertInstanceOf(Variable.class, iff.getCondition());
        assertInstanceOf(ExpressionStatement.class, iff.getThenBranch());
        assertInstanceOf(ExpressionStatement.class, iff.getElseBranch());
        assertInstanceOf(Return.class, statements.get(1));
    }

    @Test
    void parsesIfWithoutElse() throws SyscException {
        SyscFunction function = onlyFunction("int f() { if (x) y = 1; return 0; }");
        If iff = assertInstanceOf(If.class,
                function.getBody().getStatements().get(0));
        assertNull(iff.getElseBranch());
    }

    @Test
    void parsesWhile() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { while (n > 0) { n = n - 1; } return n; }");
        While loop = assertInstanceOf(While.class,
                function.getBody().getStatements().get(0));
        Binary condition = assertInstanceOf(Binary.class, loop.getCondition());
        assertEquals(BinaryOp.GT, condition.getOp());
        assertInstanceOf(Block.class, loop.getBody());
    }

    @Test
    void parsesForWithAllClauses() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { for (i = 0; i < 10; i = i + 1) s = s + i; return 0; }");
        For loop = assertInstanceOf(For.class,
                function.getBody().getStatements().get(0));
        assertInstanceOf(ExpressionStatement.class, loop.getInit());
        Assign init = assertInstanceOf(Assign.class,
                assertInstanceOf(ExpressionStatement.class, loop.getInit())
                        .getExpression());
        assertEquals("i", assertInstanceOf(Variable.class, init.getTarget())
                .getName());
        assertInstanceOf(Binary.class, loop.getCondition());
        assertInstanceOf(Assign.class, loop.getStep());
        assertInstanceOf(ExpressionStatement.class, loop.getBody());
    }

    @Test
    void parsesForWithDeclarationInitAndEmptyClauses() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { for (int i = 0; i < 3;) { i = i + 1; } return 0; }");
        For loop = assertInstanceOf(For.class,
                function.getBody().getStatements().get(0));
        assertInstanceOf(LocalDeclaration.class, loop.getInit());
        assertInstanceOf(Binary.class, loop.getCondition());
        assertNull(loop.getStep());
    }

    @Test
    void parsesForWithEmptyClauses() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { for (;;) { halt(); } return 0; }");
        For loop = assertInstanceOf(For.class,
                function.getBody().getStatements().get(0));
        assertNull(loop.getInit());
        assertNull(loop.getCondition());
        assertNull(loop.getStep());
    }

    @Test
    void parsesReturnWithoutValue() throws SyscException {
        SyscFunction function = onlyFunction("void f() { return; }");
        Return ret = assertInstanceOf(Return.class,
                function.getBody().getStatements().get(0));
        assertNull(ret.getValue());
    }

    @Test
    void parsesLocalDeclarations() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { int x = 5; char c; char* s; int a[4]; return x; }");
        List<SyscStatement> statements = function.getBody().getStatements();
        LocalDeclaration x = assertInstanceOf(LocalDeclaration.class,
                statements.get(0));
        assertEquals("x", x.getName());
        assertInstanceOf(NumberLiteral.class, x.getInitializer());
        LocalDeclaration c = assertInstanceOf(LocalDeclaration.class,
                statements.get(1));
        assertNull(c.getInitializer());
        LocalDeclaration s = assertInstanceOf(LocalDeclaration.class,
                statements.get(2));
        assertEquals(SyscType.Kind.POINTER, s.getType().getKind());
        LocalDeclaration a = assertInstanceOf(LocalDeclaration.class,
                statements.get(3));
        assertEquals(4, a.getType().getArraySize());
    }

    @Test
    void parsesNestedBlocksAndEmptyStatements() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { ; { int x; ; } return 0; }");
        List<SyscStatement> statements = function.getBody().getStatements();
        assertEquals(2, statements.size());
        Block inner = assertInstanceOf(Block.class, statements.get(0));
        assertEquals(1, inner.getStatements().size());
    }

    @Test
    void tracksStatementLines() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() {\n  x = 1;\n\n  return 2;\n}");
        List<SyscStatement> statements = function.getBody().getStatements();
        assertEquals(2, statements.get(0).getLine());
        assertEquals(4, statements.get(1).getLine());
    }

    // --- asm blocks ---

    @Test
    void parsesAsmBlockVerbatim() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() {\n"
                + "  asm {\n"
                + "    mov eax, 2\n"
                + "    mov ebx, msg\n"
                + "    int 0x80\n"
                + "  }\n"
                + "  return 0;\n"
                + "}");
        List<SyscStatement> statements = function.getBody().getStatements();
        SyscStatement.AsmBlock asm = assertInstanceOf(SyscStatement.AsmBlock.class,
                statements.get(0));
        assertEquals(List.of("    mov eax, 2", "    mov ebx, msg", "    int 0x80"),
                asm.getLines());
        assertEquals(2, asm.getLine());
        assertInstanceOf(Return.class, statements.get(1));
    }

    @Test
    void skipsBlankAsmLines() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() {\n  asm {\n    nop\n\n    hlt\n  }\n  return 0;\n}");
        SyscStatement.AsmBlock asm = assertInstanceOf(SyscStatement.AsmBlock.class,
                function.getBody().getStatements().get(0));
        assertEquals(List.of("    nop", "    hlt"), asm.getLines());
    }

    @Test
    void ignoresBracesInAsmComments() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() {\r\n"
                + "  asm {\r\n"
                + "    nop ; }\r\n"
                + "    nop ; {\r\n"
                + "  }\r\n"
                + "  return 0;\r\n"
                + "}");
        List<SyscStatement> statements = function.getBody().getStatements();
        SyscStatement.AsmBlock asm = assertInstanceOf(SyscStatement.AsmBlock.class,
                statements.get(0));
        assertEquals(List.of("    nop ; }", "    nop ; {"), asm.getLines());
        assertEquals(2, statements.size());
        assertInstanceOf(Return.class, statements.get(1));
        assertEquals(6, statements.get(1).getLine());
    }

    @Test
    void ignoresBracesInQuotedAsmText() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() {\n"
                + "  asm {\n"
                + "    db \"};{\"\n"
                + "    db '}'\n"
                + "    db '{'\n"
                + "  }\n"
                + "  return 0;\n"
                + "}");
        List<SyscStatement> statements = function.getBody().getStatements();
        SyscStatement.AsmBlock asm = assertInstanceOf(SyscStatement.AsmBlock.class,
                statements.get(0));
        assertEquals(List.of("    db \"};{\"", "    db '}'", "    db '{'"), asm.getLines());
        assertEquals(2, statements.size());
        assertInstanceOf(Return.class, statements.get(1));
    }

    @Test
    void keepsNestedAsmBracesInLastStatement() throws SyscException {
        SyscFunction function = onlyFunction(
                "void f() { asm { { nop } } }");
        List<SyscStatement> statements = function.getBody().getStatements();
        SyscStatement.AsmBlock asm = assertInstanceOf(SyscStatement.AsmBlock.class,
                statements.get(0));
        assertEquals(List.of(" { nop } "), asm.getLines());
        assertEquals(1, statements.size());
    }

    @Test
    void ignoresCommentBraceInUnterminatedAsmBlock() {
        assertError("int f() { asm { nop ; } return 0; }", 1, 15,
                "unterminated asm block");
    }

    // --- expressions ---

    @Test
    void parsesOperatorPrecedence() throws SyscException {
        SyscFunction function = onlyFunction("int f() { x = 1 + 2 * 3; return 0; }");
        Assign assign = assertInstanceOf(Assign.class,
                assertInstanceOf(ExpressionStatement.class,
                        function.getBody().getStatements().get(0))
                        .getExpression());
        Binary add = assertInstanceOf(Binary.class, assign.getValue());
        assertEquals(BinaryOp.ADD, add.getOp());
        assertEquals(1L, assertInstanceOf(NumberLiteral.class, add.getLeft())
                .getValue());
        Binary mul = assertInstanceOf(Binary.class, add.getRight());
        assertEquals(BinaryOp.MUL, mul.getOp());
    }

    @Test
    void parsesRelationalBelowAdditive() throws SyscException {
        SyscFunction function = onlyFunction("int f() { x = 1 + 2 < 3 + 4; return 0; }");
        Assign assign = assertInstanceOf(Assign.class,
                assertInstanceOf(ExpressionStatement.class,
                        function.getBody().getStatements().get(0))
                        .getExpression());
        Binary lt = assertInstanceOf(Binary.class, assign.getValue());
        assertEquals(BinaryOp.LT, lt.getOp());
        assertInstanceOf(Binary.class, lt.getLeft());
        assertInstanceOf(Binary.class, lt.getRight());
    }

    @Test
    void parsesAssignmentRightAssociative() throws SyscException {
        SyscFunction function = onlyFunction("int f() { a = b = c; return 0; }");
        Assign outer = assertInstanceOf(Assign.class,
                assertInstanceOf(ExpressionStatement.class,
                        function.getBody().getStatements().get(0))
                        .getExpression());
        assertEquals("a", assertInstanceOf(Variable.class, outer.getTarget())
                .getName());
        Assign inner = assertInstanceOf(Assign.class, outer.getValue());
        assertEquals("b", assertInstanceOf(Variable.class, inner.getTarget())
                .getName());
    }

    @Test
    void parsesUnaryOperators() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { a = !x; b = -y; c = ~z; d = *p; e = &v; return 0; }");
        List<SyscStatement> statements = function.getBody().getStatements();
        UnaryOp[] expected = {UnaryOp.NOT, UnaryOp.NEG, UnaryOp.COMPLEMENT,
            UnaryOp.DEREF, UnaryOp.ADDRESS};
        for (int i = 0; i < expected.length; i++) {
            Assign assign = assertInstanceOf(Assign.class,
                    assertInstanceOf(ExpressionStatement.class, statements.get(i))
                            .getExpression());
            Unary unary = assertInstanceOf(Unary.class, assign.getValue());
            assertEquals(expected[i], unary.getOp());
        }
    }

    @Test
    void parsesPostfixIndexChain() throws SyscException {
        SyscFunction function = onlyFunction("int f() { x = a[1][2]; return 0; }");
        Assign assign = assertInstanceOf(Assign.class,
                assertInstanceOf(ExpressionStatement.class,
                        function.getBody().getStatements().get(0))
                        .getExpression());
        Index outer = assertInstanceOf(Index.class, assign.getValue());
        Index inner = assertInstanceOf(Index.class, outer.getBase());
        assertEquals("a", assertInstanceOf(Variable.class, inner.getBase())
                .getName());
        assertEquals(1L, assertInstanceOf(NumberLiteral.class, inner.getIndex())
                .getValue());
        assertEquals(2L, assertInstanceOf(NumberLiteral.class, outer.getIndex())
                .getValue());
    }

    @Test
    void parsesCallsWithAndWithoutArguments() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { g(); h(1, x, \"s\"); return 0; }");
        List<SyscStatement> statements = function.getBody().getStatements();
        Call noArgs = assertInstanceOf(Call.class,
                assertInstanceOf(ExpressionStatement.class, statements.get(0))
                        .getExpression());
        assertEquals("g", noArgs.getName());
        assertTrue(noArgs.getArguments().isEmpty());
        Call withArgs = assertInstanceOf(Call.class,
                assertInstanceOf(ExpressionStatement.class, statements.get(1))
                        .getExpression());
        assertEquals("h", withArgs.getName());
        assertEquals(3, withArgs.getArguments().size());
        assertInstanceOf(StringLiteral.class, withArgs.getArguments().get(2));
    }

    @Test
    void parsesLiteralsAndParens() throws SyscException {
        SyscFunction function = onlyFunction(
                "int f() { c = 'x'; s = \"hi\"; x = (1 + 2) * 3; return 0; }");
        List<SyscStatement> statements = function.getBody().getStatements();
        CharLiteral charValue = assertInstanceOf(CharLiteral.class,
                assertInstanceOf(Assign.class,
                        assertInstanceOf(ExpressionStatement.class,
                                statements.get(0)).getExpression()).getValue());
        assertEquals('x', charValue.getValue());
        StringLiteral stringValue = assertInstanceOf(StringLiteral.class,
                assertInstanceOf(Assign.class,
                        assertInstanceOf(ExpressionStatement.class,
                                statements.get(1)).getExpression()).getValue());
        assertEquals("hi", stringValue.getValue());
        Assign mul = assertInstanceOf(Assign.class,
                assertInstanceOf(ExpressionStatement.class,
                        statements.get(2)).getExpression());
        Binary multiply = assertInstanceOf(Binary.class, mul.getValue());
        assertEquals(BinaryOp.MUL, multiply.getOp());
        assertInstanceOf(Binary.class, multiply.getLeft());
    }

    // --- negative tests per construct ---

    @Test
    void rejectsMissingSemicolonAfterExpression() {
        assertError("int f() { x = 1 }", 1, 17, "';' after the expression");
    }

    @Test
    void rejectsMissingSemicolonAcrossLines() {
        assertError("int f() {\n  x = 1\n  return 0;\n}", 3, 3,
                "';' after the expression");
    }

    @Test
    void rejectsMissingParenAfterIf() {
        assertError("int f() { if x y = 1; return 0; }", 1, 14, "'(' after if");
    }

    @Test
    void rejectsMissingClosingParen() {
        assertError("int f() { x = (1; return 0; }", 1, 17, "')' after the "
                + "parenthesized expression");
    }

    @Test
    void rejectsUnterminatedBlock() {
        assertError("int f() { return 0;", 1, 20, "'}'");
    }

    @Test
    void rejectsGlobalWithoutName() {
        assertError("int = 5;", 1, 5, "a variable name");
    }

    @Test
    void rejectsAttributeOnGlobal() {
        assertError("__kernel int x;", 1, 15, "'(' after the function name");
    }

    @Test
    void rejectsInterruptVectorAbove255() {
        assertError("__interrupt(300) int f() { return 0; }", 1, 13,
                "interrupt vector must be at most 255");
    }

    @Test
    void rejectsDuplicateKernelAttribute() {
        assertError("__kernel __kernel int f() { return 0; }", 1, 10,
                "duplicate attribute __kernel");
    }

    @Test
    void rejectsDuplicateInterruptAttribute() {
        assertError("__interrupt(1) __interrupt(2) int f() { return 0; }", 1, 16,
                "duplicate attribute __interrupt");
    }

    @Test
    void rejectsUnterminatedAsmBlock() {
        assertError("int f() { asm { mov eax, 1", 1, 15,
                "unterminated asm block");
    }

    @Test
    void rejectsGarbageAtTopLevel() {
        assertError("42", 1, 1, "expected a global declaration or a function");
    }

    @Test
    void rejectsTrailingGarbage() {
        assertError("int f() { return 0; } garbage", 1, 23,
                "expected a global declaration or a function");
    }

    @Test
    void rejectsMissingParameterComma() {
        assertError("int f(int a int b) { return 0; }", 1, 13,
                "')' after the parameter list");
    }

    @Test
    void rejectsExpressionStartWithOperator() {
        assertError("int f() { = 5; }", 1, 11, "expected an expression");
    }

    @Test
    void rejectsZeroSizedArray() {
        assertError("int a[0];", 1, 7, "array size must be positive");
    }

    @Test
    void rejectsForWithoutInitializerSemicolon() {
        assertError("int f() { for (i = 0 i < 3) x = 1; return 0; }", 1, 22,
                "';' after the expression");
    }

    @Test
    void rejectsKeywordAsVariableName() {
        assertError("int if;", 1, 5, "a variable name");
    }
}