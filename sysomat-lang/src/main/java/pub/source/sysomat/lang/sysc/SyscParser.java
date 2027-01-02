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

import pub.source.sysomat.lang.sysc.SyscExpression.Assign;
import pub.source.sysomat.lang.sysc.SyscExpression.Binary;
import pub.source.sysomat.lang.sysc.SyscExpression.BinaryOp;
import pub.source.sysomat.lang.sysc.SyscExpression.Call;
import pub.source.sysomat.lang.sysc.SyscExpression.CharLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.FieldAccess;
import pub.source.sysomat.lang.sysc.SyscExpression.Index;
import pub.source.sysomat.lang.sysc.SyscExpression.NumberLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.StringLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.Unary;
import pub.source.sysomat.lang.sysc.SyscExpression.UnaryOp;
import pub.source.sysomat.lang.sysc.SyscExpression.Variable;
import pub.source.sysomat.lang.sysc.SyscStatement.AsmBlock;
import pub.source.sysomat.lang.sysc.SyscStatement.Block;
import pub.source.sysomat.lang.sysc.SyscStatement.ExpressionStatement;
import pub.source.sysomat.lang.sysc.SyscStatement.For;
import pub.source.sysomat.lang.sysc.SyscStatement.If;
import pub.source.sysomat.lang.sysc.SyscStatement.LocalDeclaration;
import pub.source.sysomat.lang.sysc.SyscStatement.Return;
import pub.source.sysomat.lang.sysc.SyscStatement.While;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The recursive-descent parser of the SysC stage 1 language
 * ({@code docs/sysc-grammar.ebnf}, task T6.1). It builds the AST
 * ({@link SyscUnit}); type and scope rules belong to the semantic
 * analysis (task T6.2), the parser only enforces the grammar and the
 * syntactic value ranges. Every syntax error is a {@link SyscException}
 * with line and column.
 *
 * <p>{@code asm} blocks are captured as raw assembler lines: the
 * parser reads the block text from the source between the braces and
 * skips the tokens inside, so the lines reach the code generator
 * verbatim.</p>
 */
public final class SyscParser {

    private static final Set<String> TYPE_KEYWORDS = Set.of("int", "char", "u32", "void");

    /** Keywords may not be used as names. */
    private static final Set<String> RESERVED = Set.of(
            "int", "char", "u32", "void", "struct", "if", "else", "while", "for",
            "return", "asm", "__kernel", "__interrupt", "__shared");

    private final String source;
    private final List<SyscToken> tokens;
    private final int[] lineStarts;
    private final Map<String, SyscStruct> structDefinitions = new LinkedHashMap<>();
    private int pos;
    /** Maximum expression nesting depth (issue #152: prevents StackOverflowError). */
    private static final int MAX_PARSE_DEPTH = 1000;
    /** Current expression nesting depth for recursion guard. */
    private int parseDepth;

    /**
     * Creates a parser for the given source. The source is tokenized
     * immediately, so lexical errors surface in this constructor.
     *
     * @param source the complete SysC source text, needed verbatim for
     *               {@code asm} blocks
     * @throws SyscException on a lexical error, with line and column
     */
    public SyscParser(String source) throws SyscException {
        this.source = source;
        this.tokens = SyscLexer.tokenize(source);
        this.lineStarts = computeLineStarts(source);
    }

    /**
     * Parses a complete compilation unit.
     *
     * @return the parsed unit
     * @throws SyscException on the first syntax error, with position
     */
    public SyscUnit parseUnit() throws SyscException {
        List<SyscGlobal> globals = new ArrayList<>();
        List<SyscFunction> functions = new ArrayList<>();
        List<SyscStruct> structs = new ArrayList<>();
        while (peek().getKind() != SyscToken.Kind.EOF) {
            if (isStructDefinitionAhead()) {
                SyscStruct struct = parseStructDefinition();
                structs.add(struct);
                continue;
            }
            SyscGlobal global = tryParseGlobal();
            if (global != null) {
                globals.add(global);
            } else {
                functions.add(parseFunction());
            }
        }
        return new SyscUnit(globals, functions, structs);
    }

    // ------------------------------------------------------------------
    // Struct declarations
    // ------------------------------------------------------------------

    private boolean isStructDefinitionAhead() {
        return peek().getKind() == SyscToken.Kind.IDENT
                && peek().getText().equals("struct")
                && tokenAt(pos + 1).getKind() == SyscToken.Kind.IDENT
                && tokenAt(pos + 2).getKind() == SyscToken.Kind.LBRACE;
    }

    private SyscStruct parseStructDefinition() throws SyscException {
        SyscToken start = next(); // struct
        SyscToken tag = expectIdentifier("a struct name");
        if (structDefinitions.containsKey(tag.getText())) {
            throw error("struct '" + tag.getText() + "' is already declared", tag);
        }
        expect(SyscToken.Kind.LBRACE, "'{' after the struct name");
        List<SyscStruct.Field> fields = new ArrayList<>();
        while (peek().getKind() != SyscToken.Kind.RBRACE) {
            if (peek().getKind() == SyscToken.Kind.EOF) {
                throw error("unterminated struct declaration, '}' expected");
            }
            SyscToken fieldStart = peek();
            SyscType fieldType = parseType();
            SyscToken fieldName = expectIdentifier("a struct field name");
            if (check(SyscToken.Kind.LBRACKET)) {
                throw error("array fields are not supported in this struct subset",
                        fieldStart);
            }
            fields.add(new SyscStruct.Field(fieldType, fieldName.getText(),
                    fieldStart.getLine(), fieldStart.getColumn()));
            expect(SyscToken.Kind.SEMI, "';' after the struct field");
        }
        expect(SyscToken.Kind.RBRACE, "'}' after the struct fields");
        expect(SyscToken.Kind.SEMI, "';' after the struct declaration");
        try {
            SyscStruct struct = new SyscStruct(tag.getText(), fields,
                    start.getLine(), start.getColumn());
            structDefinitions.put(tag.getText(), struct);
            return struct;
        } catch (IllegalArgumentException exception) {
            throw error(exception.getMessage(), start);
        }
    }

    // ------------------------------------------------------------------
    // Global declarations and functions
    // ------------------------------------------------------------------

    /**
     * Parses one global declaration; returns {@code null} when the
     * input is a function (functions are parsed separately).
     */
    private SyscGlobal tryParseGlobal() throws SyscException {
        int start = pos;
        boolean shared = peek().getKind() == SyscToken.Kind.IDENT
                && peek().getText().equals("__shared");
        if (shared) {
            next();
        }
        boolean[] attributes = parseAttributes();
        if (attributes[0] || attributes[1]) {
            if (shared) {
                throw error("__shared requires a global variable declaration",
                        tokenAt(start));
            }
            // Attributes are only allowed on functions.
            pos = start;
            return null;
        }
        SyscType type = peekType();
        if (type == null) {
            throw error("expected a global declaration or a function");
        }
        if (isFunctionAhead()) {
            if (shared) {
                throw error("__shared requires a global variable declaration",
                        tokenAt(start));
            }
            pos = start;
            return null;
        }
        return parseGlobalDeclaration(shared);
    }

    /** Whether the input from the current position starts a function. */
    private boolean isFunctionAhead() {
        SyscToken typeToken = peek();
        if (typeToken.getKind() != SyscToken.Kind.IDENT) {
            return false;
        }
        int i;
        if (typeToken.getText().equals("struct")) {
            if (tokenAt(pos + 1).getKind() != SyscToken.Kind.IDENT) {
                return false;
            }
            i = pos + 2;
        } else if (TYPE_KEYWORDS.contains(typeToken.getText())) {
            i = pos + 1;
        } else {
            return false;
        }
        if (tokenAt(i).getKind() == SyscToken.Kind.STAR) {
            i++;
        }
        return tokenAt(i).getKind() == SyscToken.Kind.IDENT
                && tokenAt(i + 1).getKind() == SyscToken.Kind.LPAREN;
    }

    private SyscGlobal parseGlobalDeclaration(boolean shared) throws SyscException {
        SyscToken typeToken = peek();
        SyscType type = parseType();
        SyscToken name = expectIdentifier("a variable name");
        SyscType declared = type;
        if (check(SyscToken.Kind.LBRACKET)) {
            SyscToken size = expect(SyscToken.Kind.NUMBER, "an array size");
            int value = parseArraySize(size);
            expect(SyscToken.Kind.RBRACKET, "']' after the array size");
            declared = type.arrayOf(value);
        }
        SyscExpression initializer = null;
        if (check(SyscToken.Kind.ASSIGN)) {
            initializer = parseExpression();
        }
        expect(SyscToken.Kind.SEMI, "';' after the global declaration");
        return new SyscGlobal(declared, name.getText(), initializer, shared,
                typeToken.getLine(), typeToken.getColumn());
    }

    private SyscFunction parseFunction() throws SyscException {
        SyscToken start = peek();
        boolean[] attributes = parseAttributes();
        SyscType returnType = parseType();
        SyscToken name = expectIdentifier("a function name");
        expect(SyscToken.Kind.LPAREN, "'(' after the function name");
        List<SyscFunction.Parameter> parameters = new ArrayList<>();
        if (peek().getKind() != SyscToken.Kind.RPAREN) {
            while (true) {
                SyscType paramType = parseType();
                SyscToken paramName = expectIdentifier("a parameter name");
                parameters.add(new SyscFunction.Parameter(paramType, paramName.getText()));
                if (!check(SyscToken.Kind.COMMA)) {
                    break;
                }
            }
        }
        expect(SyscToken.Kind.RPAREN, "')' after the parameter list");
        Block body = parseBlock();
        return new SyscFunction(returnType, name.getText(), parameters, body,
                attributes[0], attributes[1] ? attributeVector : -1, start.getLine(),
                start.getColumn());
    }

    private int attributeVector = -1;

    /**
     * Parses leading attributes. The result holds {@code [isKernel,
     * hasInterrupt]}; the interrupt vector is stored in
     * {@link #attributeVector}.
     */
    private boolean[] parseAttributes() throws SyscException {
        boolean kernel = false;
        attributeVector = -1;
        while (peek().getKind() == SyscToken.Kind.IDENT
                && (peek().getText().equals("__kernel")
                        || peek().getText().equals("__interrupt"))) {
            if (peek().getText().equals("__kernel")) {
                if (kernel) {
                    throw error("duplicate attribute __kernel");
                }
                kernel = true;
                next();
            } else {
                if (attributeVector >= 0) {
                    throw error("duplicate attribute __interrupt");
                }
                next();
                expect(SyscToken.Kind.LPAREN, "'(' after __interrupt");
                SyscToken vector = expect(SyscToken.Kind.NUMBER, "an interrupt vector");
                long value = Long.parseLong(vector.getText());
                if (value > 255) {
                    throw error("interrupt vector must be at most 255", vector);
                }
                attributeVector = (int) value;
                expect(SyscToken.Kind.RPAREN, "')' after the interrupt vector");
            }
        }
        return new boolean[] {kernel, attributeVector >= 0};
    }

    // ------------------------------------------------------------------
    // Types
    // ------------------------------------------------------------------

    /**
     * Peeks a type at the current position without consuming; returns
     * {@code null} when the input does not start with a type.
     */
    private SyscType peekType() {
        SyscToken t = peek();
        if (t.getKind() != SyscToken.Kind.IDENT) {
            return null;
        }
        int baseEnd;
        SyscType base;
        if (TYPE_KEYWORDS.contains(t.getText())) {
            base = baseType(t.getText());
            baseEnd = pos + 1;
        } else if (t.getText().equals("struct")
                && tokenAt(pos + 1).getKind() == SyscToken.Kind.IDENT) {
            SyscStruct definition = structDefinitions.get(tokenAt(pos + 1).getText());
            if (definition == null) {
                return null;
            }
            base = SyscType.ofStruct(definition);
            baseEnd = pos + 2;
        } else {
            return null;
        }
        SyscType type = base;
        int i = baseEnd;
        while (tokenAt(i).getKind() == SyscToken.Kind.STAR) {
            type = SyscType.pointerTo(type);
            i++;
        }
        return type;
    }

    private SyscType parseType() throws SyscException {
        SyscToken typeToken = peek();
        SyscType type = peekType();
        if (type == null) {
            throw error("expected type 'int', 'char', 'u32', 'void' or a declared struct");
        }
        next();
        if (typeToken.getText().equals("struct")) {
            // The struct tag is part of the type, not the variable name.
            next();
        }
        while (peek().getKind() == SyscToken.Kind.STAR) {
            // peekType already folded the '*' characters into the type.
            next();
        }
        return type;
    }

    private static SyscType baseType(String text) {
        switch (text) {
            case "void":
                return SyscType.of(SyscType.Kind.VOID);
            case "char":
                return SyscType.of(SyscType.Kind.CHAR);
            case "u32":
                return SyscType.of(SyscType.Kind.U32);
            case "int":
            default:
                return SyscType.of(SyscType.Kind.INT);
        }
    }

    // ------------------------------------------------------------------
    // Statements
    // ------------------------------------------------------------------

    private Block parseBlock() throws SyscException {
        SyscToken start = peek();
        expect(SyscToken.Kind.LBRACE, "'{'");
        List<SyscStatement> statements = new ArrayList<>();
        while (peek().getKind() != SyscToken.Kind.RBRACE) {
            if (peek().getKind() == SyscToken.Kind.EOF) {
                throw error("unterminated block, '}' expected");
            }
            SyscStatement statement = parseStatement();
            if (statement != null) {
                statements.add(statement);
            }
        }
        expect(SyscToken.Kind.RBRACE, "'}'");
        Block block = new Block(statements);
        block.setLine(start.getLine());
        block.setColumn(start.getColumn());
        return block;
    }

    /**
     * Parses one statement; returns {@code null} for an empty
     * statement, which statement lists drop.
     */
    private SyscStatement parseStatement() throws SyscException {
        SyscToken start = peek();
        switch (start.getKind()) {
            case LBRACE:
                return parseBlock();
            case SEMI:
                next();
                return null;
            case IDENT:
                if (start.getText().equals("if")) {
                    return parseIf();
                }
                if (start.getText().equals("while")) {
                    return parseWhile();
                }
                if (start.getText().equals("for")) {
                    return parseFor();
                }
                if (start.getText().equals("return")) {
                    return parseReturn();
                }
                if (start.getText().equals("asm")) {
                    return parseAsmBlock();
                }
                if (isLocalDeclarationAhead()) {
                    return parseLocalDeclaration();
                }
                break;
            default:
                break;
        }
        SyscExpression expression = parseExpression();
        expect(SyscToken.Kind.SEMI, "';' after the expression");
        ExpressionStatement statement = new ExpressionStatement(expression);
        statement.setLine(start.getLine());
        statement.setColumn(start.getColumn());
        return statement;
    }

    /** Whether a local declaration starts at the current position. */
    private boolean isLocalDeclarationAhead() {
        SyscToken t = peek();
        if (t.getKind() != SyscToken.Kind.IDENT) {
            return false;
        }
        int i;
        if (t.getText().equals("struct")) {
            if (tokenAt(pos + 1).getKind() != SyscToken.Kind.IDENT) {
                return false;
            }
            i = pos + 2;
        } else if (t.getText().equals("int") || t.getText().equals("char")
                || t.getText().equals("u32") || t.getText().equals("void")) {
            i = pos + 1;
        } else {
            return false;
        }
        while (tokenAt(i).getKind() == SyscToken.Kind.STAR) {
            i++;
        }
        return tokenAt(i).getKind() == SyscToken.Kind.IDENT;
    }

    private SyscStatement parseLocalDeclaration() throws SyscException {
        SyscToken start = peek();
        SyscType type = parseType();
        SyscToken name = expectIdentifier("a variable name");
        SyscType declared = type;
        if (check(SyscToken.Kind.LBRACKET)) {
            SyscToken size = expect(SyscToken.Kind.NUMBER, "an array size");
            int value = parseArraySize(size);
            expect(SyscToken.Kind.RBRACKET, "']' after the array size");
            declared = type.arrayOf(value);
        }
        SyscExpression initializer = null;
        if (check(SyscToken.Kind.ASSIGN)) {
            initializer = parseExpression();
        }
        expect(SyscToken.Kind.SEMI, "';' after the declaration");
        LocalDeclaration statement = new LocalDeclaration(declared, name.getText(),
                initializer);
        statement.setLine(start.getLine());
        statement.setColumn(start.getColumn());
        return statement;
    }

    /** Parses an array bound without narrowing an unsigned token to int. */
    private int parseArraySize(SyscToken size) throws SyscException {
        long value = Long.parseLong(size.getText());
        if (value == 0) {
            throw error("array size must be positive", size);
        }
        if (value > Integer.MAX_VALUE) {
            throw error("array size exceeds the supported 32-bit range", size);
        }
        return (int) value;
    }

    private SyscStatement parseIf() throws SyscException {
        SyscToken start = peek();
        next(); // if
        expect(SyscToken.Kind.LPAREN, "'(' after if");
        SyscExpression condition = parseExpression();
        expect(SyscToken.Kind.RPAREN, "')' after the condition");
        SyscStatement thenBranch = bodyOf(parseStatement());
        SyscStatement elseBranch = null;
        if (peek().getKind() == SyscToken.Kind.IDENT
                && peek().getText().equals("else")) {
            next();
            elseBranch = bodyOf(parseStatement());
        }
        If statement = new If(condition, thenBranch, elseBranch);
        statement.setLine(start.getLine());
        statement.setColumn(start.getColumn());
        return statement;
    }

    private SyscStatement parseWhile() throws SyscException {
        SyscToken start = peek();
        next(); // while
        expect(SyscToken.Kind.LPAREN, "'(' after while");
        SyscExpression condition = parseExpression();
        expect(SyscToken.Kind.RPAREN, "')' after the condition");
        While statement = new While(condition, bodyOf(parseStatement()));
        statement.setLine(start.getLine());
        statement.setColumn(start.getColumn());
        return statement;
    }

    private SyscStatement parseFor() throws SyscException {
        SyscToken start = peek();
        next(); // for
        expect(SyscToken.Kind.LPAREN, "'(' after for");
        SyscStatement init = null;
        if (!check(SyscToken.Kind.SEMI)) {
            // parseStatement consumes the terminating ';' itself.
            init = parseStatement();
            if (init == null) {
                throw error("expected an initializer or ';'");
            }
        }
        SyscExpression condition = null;
        if (!check(SyscToken.Kind.SEMI)) {
            condition = parseExpression();
            expect(SyscToken.Kind.SEMI, "';' after the for condition");
        }
        SyscExpression step = null;
        if (peek().getKind() != SyscToken.Kind.RPAREN) {
            step = parseExpression();
        }
        expect(SyscToken.Kind.RPAREN, "')' after the for clauses");
        For statement = new For(init, condition, step, bodyOf(parseStatement()));
        statement.setLine(start.getLine());
        statement.setColumn(start.getColumn());
        return statement;
    }

    private SyscStatement parseReturn() throws SyscException {
        SyscToken start = peek();
        next(); // return
        SyscExpression value = null;
        if (peek().getKind() != SyscToken.Kind.SEMI) {
            value = parseExpression();
        }
        expect(SyscToken.Kind.SEMI, "';' after the return statement");
        Return statement = new Return(value);
        statement.setLine(start.getLine());
        statement.setColumn(start.getColumn());
        return statement;
    }

    /** Wraps a null statement (an empty statement) in an empty block. */
    private static SyscStatement bodyOf(SyscStatement statement) {
        if (statement != null) {
            return statement;
        }
        Block empty = new Block(List.of());
        return empty;
    }

    // ------------------------------------------------------------------
    // asm blocks
    // ------------------------------------------------------------------

    /**
     * Parses {@code asm { ... }}. The lines between the braces are
     * taken verbatim from the source; the tokens inside are skipped.
     */
    private AsmBlock parseAsmBlock() throws SyscException {
        SyscToken start = peek();
        next(); // asm
        SyscToken brace = expect(SyscToken.Kind.LBRACE, "'{' after asm");
        int openOffset = offsetOf(brace);
        int closeOffset = findAsmEnd(openOffset);
        if (closeOffset < 0) {
            throw error("unterminated asm block, '}' expected", brace);
        }
        List<String> lines = new ArrayList<>();
        String blockText = source.substring(openOffset + 1, closeOffset);
        for (String rawLine : blockText.split("\n", -1)) {
            String line = rawLine.endsWith("\r") ? rawLine.substring(0, rawLine.length() - 1)
                    : rawLine;
            if (!line.trim().isEmpty()) {
                lines.add(line);
            }
        }
        // Skip all tokens that lie inside the block.
        while (pos < tokens.size()) {
            SyscToken t = peek();
            if (t.getKind() == SyscToken.Kind.EOF || offsetOf(t) > closeOffset) {
                break;
            }
            next();
        }
        AsmBlock block = new AsmBlock(lines);
        block.setLine(start.getLine());
        block.setColumn(start.getColumn());
        return block;
    }

    /**
     * Finds the offset of the {@code }} that closes an asm block whose
     * opening brace is at {@code openOffset}, counting brace depth only
     * outside assembler line comments and quoted text.
     *
     * @return the offset of the closing brace, or {@code -1} when the
     *         block is unterminated
     */
    private int findAsmEnd(int openOffset) {
        int depth = 0;
        boolean inComment = false;
        char quote = 0;
        for (int i = openOffset; i < source.length(); i++) {
            char c = source.charAt(i);
            if (inComment) {
                if (c == '\n') {
                    inComment = false;
                }
                continue;
            }
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == ';') {
                inComment = true;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // Expressions
    // ------------------------------------------------------------------

    private SyscExpression parseExpression() throws SyscException {
        if (++parseDepth > MAX_PARSE_DEPTH) {
            parseDepth--;
            SyscToken t = peek();
            throw error("expression nesting too deep (maximum "
                    + MAX_PARSE_DEPTH + ")", t);
        }
        try {
            return parseAssignment();
        } finally {
            parseDepth--;
        }
    }

    private SyscExpression parseAssignment() throws SyscException {
        SyscToken start = peek();
        SyscExpression left = parseLogicOr();
        if (check(SyscToken.Kind.ASSIGN)) {
            SyscExpression value = parseAssignment();
            Assign assign = new Assign(left, value);
            assign.setLine(start.getLine());
            assign.setColumn(start.getColumn());
            return assign;
        }
        return left;
    }

    private SyscExpression parseLogicOr() throws SyscException {
        SyscExpression left = parseLogicAnd();
        while (check(SyscToken.Kind.OR_OR)) {
            left = binary(BinaryOp.LOGIC_OR, left, parseLogicAnd());
        }
        return left;
    }

    private SyscExpression parseLogicAnd() throws SyscException {
        SyscExpression left = parseBitOr();
        while (check(SyscToken.Kind.AND_AND)) {
            left = binary(BinaryOp.LOGIC_AND, left, parseBitOr());
        }
        return left;
    }

    private SyscExpression parseBitOr() throws SyscException {
        SyscExpression left = parseBitXor();
        while (check(SyscToken.Kind.PIPE)) {
            left = binary(BinaryOp.BIT_OR, left, parseBitXor());
        }
        return left;
    }

    private SyscExpression parseBitXor() throws SyscException {
        SyscExpression left = parseBitAnd();
        while (check(SyscToken.Kind.CARET)) {
            left = binary(BinaryOp.BIT_XOR, left, parseBitAnd());
        }
        return left;
    }

    private SyscExpression parseBitAnd() throws SyscException {
        SyscExpression left = parseEquality();
        while (check(SyscToken.Kind.AMP)) {
            left = binary(BinaryOp.BIT_AND, left, parseEquality());
        }
        return left;
    }

    private SyscExpression parseEquality() throws SyscException {
        SyscExpression left = parseRelational();
        while (true) {
            if (check(SyscToken.Kind.EQUAL)) {
                left = binary(BinaryOp.EQ, left, parseRelational());
            } else if (check(SyscToken.Kind.NOT_EQUAL)) {
                left = binary(BinaryOp.NE, left, parseRelational());
            } else {
                return left;
            }
        }
    }

    private SyscExpression parseRelational() throws SyscException {
        SyscExpression left = parseAdditive();
        while (true) {
            SyscToken.Kind kind = peek().getKind();
            BinaryOp op;
            if (kind == SyscToken.Kind.LESS) {
                op = BinaryOp.LT;
            } else if (kind == SyscToken.Kind.GREATER) {
                op = BinaryOp.GT;
            } else if (kind == SyscToken.Kind.LESS_EQUAL) {
                op = BinaryOp.LE;
            } else if (kind == SyscToken.Kind.GREATER_EQUAL) {
                op = BinaryOp.GE;
            } else {
                return left;
            }
            next();
            left = binary(op, left, parseAdditive());
        }
    }

    private SyscExpression parseAdditive() throws SyscException {
        SyscExpression left = parseMultiplicative();
        while (true) {
            if (check(SyscToken.Kind.PLUS)) {
                left = binary(BinaryOp.ADD, left, parseMultiplicative());
            } else if (check(SyscToken.Kind.MINUS)) {
                left = binary(BinaryOp.SUB, left, parseMultiplicative());
            } else {
                return left;
            }
        }
    }

    private SyscExpression parseMultiplicative() throws SyscException {
        SyscExpression left = parseUnary();
        while (true) {
            if (check(SyscToken.Kind.STAR)) {
                left = binary(BinaryOp.MUL, left, parseUnary());
            } else if (check(SyscToken.Kind.SLASH)) {
                left = binary(BinaryOp.DIV, left, parseUnary());
            } else if (check(SyscToken.Kind.PERCENT)) {
                left = binary(BinaryOp.MOD, left, parseUnary());
            } else {
                return left;
            }
        }
    }

    private SyscExpression parseUnary() throws SyscException {
        if (++parseDepth > MAX_PARSE_DEPTH) {
            parseDepth--;
            SyscToken t = peek();
            throw error("expression nesting too deep (maximum "
                    + MAX_PARSE_DEPTH + ")", t);
        }
        try {
            SyscToken start = peek();
            UnaryOp op;
            if (check(SyscToken.Kind.BANG)) {
                op = UnaryOp.NOT;
            } else if (check(SyscToken.Kind.MINUS)) {
                op = UnaryOp.NEG;
            } else if (check(SyscToken.Kind.TILDE)) {
                op = UnaryOp.COMPLEMENT;
            } else if (check(SyscToken.Kind.STAR)) {
                op = UnaryOp.DEREF;
            } else if (check(SyscToken.Kind.AMP)) {
                op = UnaryOp.ADDRESS;
            } else {
                return parsePostfix();
            }
            Unary unary = new Unary(op, parseUnary());
            unary.setLine(start.getLine());
            unary.setColumn(start.getColumn());
            return unary;
        } finally {
            parseDepth--;
        }
    }

    private SyscExpression parsePostfix() throws SyscException {
        SyscExpression primary = parsePrimary();
        while (true) {
            if (check(SyscToken.Kind.LBRACKET)) {
                SyscToken bracket = tokens.get(pos - 1);
                SyscExpression index = parseExpression();
                expect(SyscToken.Kind.RBRACKET, "']' after the index");
                Index indexed = new Index(primary, index);
                indexed.setLine(bracket.getLine());
                indexed.setColumn(bracket.getColumn());
                primary = indexed;
            } else if (check(SyscToken.Kind.DOT)) {
                SyscToken dot = tokens.get(pos - 1);
                SyscToken field = expectIdentifier("a struct field name after '.'");
                FieldAccess access = new FieldAccess(primary, field.getText());
                access.setLine(dot.getLine());
                access.setColumn(dot.getColumn());
                primary = access;
            } else {
                return primary;
            }
        }
    }

    private SyscExpression parsePrimary() throws SyscException {
        SyscToken start = peek();
        switch (start.getKind()) {
            case NUMBER:
                next();
                return withLine(new NumberLiteral(Long.parseLong(start.getText())), start);
            case CHAR_LITERAL:
                next();
                return withLine(new CharLiteral(start.getText().charAt(1)), start);
            case STRING_LITERAL:
                next();
                return withLine(new StringLiteral(start.getText()), start);
            case IDENT:
                next();
                if (check(SyscToken.Kind.LPAREN)) {
                    List<SyscExpression> arguments = new ArrayList<>();
                    if (peek().getKind() != SyscToken.Kind.RPAREN) {
                        while (true) {
                            arguments.add(parseExpression());
                            if (!check(SyscToken.Kind.COMMA)) {
                                break;
                            }
                        }
                    }
                    expect(SyscToken.Kind.RPAREN, "')' after the argument list");
                    return withLine(new Call(start.getText(), arguments), start);
                }
                return withLine(new Variable(start.getText()), start);
            case LPAREN:
                next();
                SyscExpression inner = parseExpression();
                expect(SyscToken.Kind.RPAREN, "')' after the parenthesized expression");
                return inner;
            default:
                throw error("expected an expression");
        }
    }

    // ------------------------------------------------------------------
    // Token helpers
    // ------------------------------------------------------------------

    private SyscToken peek() {
        return tokens.get(pos);
    }

    private SyscToken tokenAt(int i) {
        return i < tokens.size() ? tokens.get(i) : tokens.get(tokens.size() - 1);
    }

    private SyscToken next() {
        return tokens.get(pos++);
    }

    /** Consumes the token when it has the given kind. */
    private boolean check(SyscToken.Kind kind) {
        if (peek().getKind() == kind) {
            next();
            return true;
        }
        return false;
    }

    private SyscToken expect(SyscToken.Kind kind, String what) throws SyscException {
        if (peek().getKind() != kind) {
            throw error(what + " expected");
        }
        return next();
    }

    /**
     * Expects an identifier that is not a keyword; keywords such as
     * {@code if} would otherwise create ambiguities.
     */
    private SyscToken expectIdentifier(String what) throws SyscException {
        SyscToken token = peek();
        if (token.getKind() != SyscToken.Kind.IDENT || RESERVED.contains(token.getText())) {
            throw error(what + " expected");
        }
        return next();
    }

    private static SyscExpression withLine(SyscExpression expression, SyscToken token) {
        expression.setLine(token.getLine());
        expression.setColumn(token.getColumn());
        return expression;
    }

    private static Binary binary(BinaryOp op, SyscExpression left, SyscExpression right) {
        Binary node = new Binary(op, left, right);
        node.setLine(left.getLine());
        node.setColumn(left.getColumn());
        return node;
    }

    private SyscException error(String message) {
        return error(message, peek());
    }

    private static SyscException error(String message, SyscToken token) {
        return new SyscException(message, token.getLine(), token.getColumn());
    }

    // ------------------------------------------------------------------
    // Source position helpers for asm blocks
    // ------------------------------------------------------------------

    private static int[] computeLineStarts(String source) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\n') {
                starts.add(i + 1);
            }
        }
        int[] result = new int[starts.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = starts.get(i);
        }
        return result;
    }

    private int offsetOf(SyscToken token) {
        return lineStarts[token.getLine() - 1] + token.getColumn() - 1;
    }
}