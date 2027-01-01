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
package pub.source.sysomat.lang;

import pub.source.sysomat.machine.cpu.OpCodes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The two-pass assembler of task T4.1 (AGENTS.md section 5): source
 * text in the Teneon T386-SX assembly language in, a {@link Program} with
 * segments, symbol table and symbolic listing out.
 *
 * <p>Pass one assigns virtual addresses to labels and directives, pass
 * two encodes instructions and data and builds the listing. The layout
 * follows the machine layout of AGENTS.md section 4.4: {@code .text}
 * starts at {@value #DEFAULT_TEXT_VA}, {@code .data} at the next page
 * boundary after the text; {@code .shared} starts at the fixed
 * user-shared page; {@code org} moves the location counter of its section
 * to an absolute virtual address. Labels name virtual addresses, jump
 * displacements are computed against them.</p>
 *
 * <p>The language: labels {@code name:}, the directives {@code section
 * .text|.data|.shared}, {@code org}, {@code db}, {@code dw}, {@code dd} and
 * {@code name equ expression}, comments start at {@code ;}. Expressions
 * combine numbers (decimal or {@code 0x} hex), labels, constants and
 * the operators {@code + - * / ( )} and unary minus. Memory operands
 * are {@code [disp]}, {@code [base]}, {@code [base+disp]} and
 * {@code [base+index*scale+disp]} with scale 1, 2 or 4.</p>
 */
public final class Assembler {

    /** The virtual address where {@code .text} starts (AGENTS.md 4.4). */
    public static final int DEFAULT_TEXT_VA = 0x00400000;

    private static final int PAGE = 4096;
    private static final int INSTRUCTION_SIZE = 16;

    private static final int KIND_IDENT = 0;
    private static final int KIND_NUMBER = 1;
    private static final int KIND_PUNCT = 2;
    /** Maximum nesting depth for constant expressions (issue #152). */
    private static final int MAX_EXPR_DEPTH = 1000;

    // Operand kinds of the parser.
    private static final int OP_REG = 0;
    private static final int OP_MEM = 1;
    private static final int OP_IMM = 2;

    private static final Map<String, Integer> REGISTERS = new HashMap<>();

    static {
        REGISTERS.put("eax", 0);
        REGISTERS.put("ebx", 1);
        REGISTERS.put("ecx", 2);
        REGISTERS.put("edx", 3);
        REGISTERS.put("ebp", 4);
        REGISTERS.put("esp", 5);
        REGISTERS.put("al", 8);
        REGISTERS.put("bl", 9);
        REGISTERS.put("cl", 10);
        REGISTERS.put("dl", 11);
        REGISTERS.put("cr0", 12);
        REGISTERS.put("cr2", 13);
        REGISTERS.put("cr3", 14);
        REGISTERS.put("ksp", 15);
    }

    /**
     * Creates a new assembler. The assembler keeps no state between
     * calls, so a single instance can assemble any number of source
     * texts.
     */
    public Assembler() {
    }

    /**
     * Assembles one source text.
     *
     * @param source the whole source, lines separated by {@code \n} or
     *            {@code \r\n}
     * @return the assembled program
     * @throws AssemblerException on the first syntax or semantic error,
     *             with its source line
     */
    public Program assemble(String source) throws AssemblerException {
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        List<RawLine> raw = parseSource(source);
        Layout layout = new Layout();
        collectEquExpressions(raw, layout);
        assignTextAddresses(raw, layout);
        assignDataAddresses(raw, layout);
        assignSharedAddresses(raw, layout);
        return encode(raw, layout);
    }

    /** Registers every {@code name equ expression} line for the evaluator. */
    private void collectEquExpressions(List<RawLine> raw, Layout layout)
            throws AssemblerException {
        for (RawLine line : raw) {
            if ("equ".equals(line.keyword)) {
                if (layout.equExpressions.containsKey(line.equName)) {
                    throw new AssemblerException(line.number,
                            AssemblerException.Reason.DUPLICATE_SYMBOL,
                            "symbol '" + line.equName + "' is defined twice");
                }
                layout.equExpressions.put(line.equName, line.equExpression);
            }
        }
    }

    // ------------------------------------------------------------------
    // tokens and lines
    // ------------------------------------------------------------------

    private static final class Token {
        final int kind;
        final String text;
        final int value;
        final int line;

        Token(int kind, String text, int value, int line) {
            this.kind = kind;
            this.text = text;
            this.value = value;
            this.line = line;
        }

        boolean isIdent(String name) {
            return kind == KIND_IDENT && text.equalsIgnoreCase(name);
        }

        boolean isPunct(String p) {
            return kind == KIND_PUNCT && text.equals(p);
        }
    }

    private static final class RawLine {
        int number;
        String text;
        String label;
        String keyword;
        final List<List<Token>> operands = new ArrayList<>();
        String equName;
        List<Token> equExpression = new ArrayList<>();
    }

    private List<RawLine> parseSource(String source) throws AssemblerException {
        List<RawLine> result = new ArrayList<>();
        String[] lines = source.split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String withoutComment = stripComment(lines[i]);
            List<Token> tokens = tokenize(withoutComment, i + 1);
            if (tokens.isEmpty()) {
                continue;
            }
            RawLine line = new RawLine();
            line.number = i + 1;
            line.text = lines[i];
            int pos = 0;
            if (tokens.get(0).kind == KIND_IDENT && tokens.size() >= 2
                    && tokens.get(1).isPunct(":")) {
                line.label = tokens.get(0).text;
                pos = 2;
            }
            if (pos >= tokens.size()) {
                result.add(line);
                continue;
            }
            Token first = tokens.get(pos);
            if (first.kind != KIND_IDENT) {
                throw new AssemblerException(i + 1,
                        AssemblerException.Reason.UNEXPECTED_TOKEN,
                        "a line must start with a label or a mnemonic");
            }
            if (first.text.equalsIgnoreCase("equ")) {
                throw new AssemblerException(i + 1,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        "equ requires a name before it: 'name equ expression'");
            }
            if (pos + 1 < tokens.size() && tokens.get(pos + 1).kind == KIND_IDENT
                    && tokens.get(pos + 1).text.equalsIgnoreCase("equ")) {
                line.keyword = "equ";
                line.equName = first.text;
                line.equExpression =
                        new ArrayList<>(tokens.subList(pos + 2, tokens.size()));
                if (line.equExpression.isEmpty()) {
                    throw new AssemblerException(i + 1,
                            AssemblerException.Reason.INVALID_DIRECTIVE,
                            "equ needs an expression");
                }
                result.add(line);
                continue;
            }
            line.keyword = first.text.toLowerCase(Locale.ROOT);
            pos++;
            List<Token> current = new ArrayList<>();
            while (pos < tokens.size()) {
                Token token = tokens.get(pos);
                if (token.isPunct(",")) {
                    if (current.isEmpty()) {
                        throw new AssemblerException(token.line,
                                AssemblerException.Reason.INVALID_OPERANDS,
                                "empty operand (consecutive commas)");
                    }
                    line.operands.add(current);
                    current = new ArrayList<>();
                } else {
                    current.add(token);
                }
                pos++;
            }
            if (current.isEmpty() && !line.operands.isEmpty()) {
                // Trailing comma: "op a, b," leaves an empty group.
                throw new AssemblerException(line.number,
                        AssemblerException.Reason.INVALID_OPERANDS,
                        "trailing comma");
            }
            if (!current.isEmpty()) {
                line.operands.add(current);
            }
            result.add(line);
        }
        return result;
    }

    private static String stripComment(String line) {
        int index = line.indexOf(';');
        return index < 0 ? line : line.substring(0, index);
    }

    private List<Token> tokenize(String line, int lineNumber)
            throws AssemblerException {
        List<Token> tokens = new ArrayList<>();
        int pos = 0;
        while (pos < line.length()) {
            char c = line.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
            } else if (Character.isLetter(c) || c == '_' || c == '.') {
                int start = pos;
                while (pos < line.length()
                        && (Character.isLetterOrDigit(line.charAt(pos))
                        || line.charAt(pos) == '_' || line.charAt(pos) == '.')) {
                    pos++;
                }
                tokens.add(new Token(KIND_IDENT, line.substring(start, pos), 0, lineNumber));
            } else if (Character.isDigit(c)) {
                if (c == '0' && pos + 1 < line.length()
                        && (line.charAt(pos + 1) == 'x' || line.charAt(pos + 1) == 'X')) {
                    int start = pos;
                    pos += 2;
                    while (pos < line.length() && isHexDigit(line.charAt(pos))) {
                        pos++;
                    }
                    String digits = line.substring(start + 2, pos);
                    if (digits.isEmpty()) {
                        throw new AssemblerException(lineNumber,
                                AssemblerException.Reason.INVALID_EXPRESSION,
                                "hex number without digits");
                    }
                    if (digits.length() > 8) {
                        throw new AssemblerException(lineNumber,
                                AssemblerException.Reason.VALUE_OUT_OF_RANGE,
                                "hex literal exceeds 32 bits: " + digits.length()
                                        + " digits");
                    }
                    tokens.add(new Token(KIND_NUMBER, line.substring(start, pos),
                            (int) Long.parseLong(digits, 16), lineNumber));
                } else {
                    int start = pos;
                    while (pos < line.length() && Character.isDigit(line.charAt(pos))) {
                        pos++;
                    }
                    String digits = line.substring(start, pos);
                    int value;
                    try {
                        value = Integer.parseInt(digits);
                    } catch (NumberFormatException e) {
                        throw new AssemblerException(lineNumber,
                                AssemblerException.Reason.VALUE_OUT_OF_RANGE,
                                "decimal literal out of 32-bit range: " + digits);
                    }
                    tokens.add(new Token(KIND_NUMBER, digits, value, lineNumber));
                }
            } else if (",+-*/():[]".indexOf(c) >= 0) {
                tokens.add(new Token(KIND_PUNCT, String.valueOf(c), 0, lineNumber));
                pos++;
            } else {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.UNEXPECTED_TOKEN,
                        "unexpected character '" + c + "'");
            }
        }
        return tokens;
    }

    private static boolean isHexDigit(char c) {
        return Character.isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    // ------------------------------------------------------------------
    // pass one: addresses
    // ------------------------------------------------------------------

    private static final class Layout {
        /**
         * The location counters start unset; a negative value alone
         * cannot be the sentinel, because kernel addresses such as
         * 0xE0000000 are negative ints.
         */
        int textCounter;
        boolean textCounterSet;
        int dataCounter;
        boolean dataCounterSet;
        int sharedCounter;
        boolean sharedCounterSet;
        int dataBase = -1;
        boolean dataBaseOverflow;
        int textEnd = DEFAULT_TEXT_VA;
        final Map<String, Integer> symbols = new HashMap<>();
        final Map<String, List<Token>> equExpressions = new HashMap<>();
        final Set<String> evaluatedEqu = new HashSet<>();
        final Set<String> evaluatingEqu = new HashSet<>();
        final Set<String> labelSymbols = new HashSet<>();
        final Map<String, ExpressionKind> equKinds = new HashMap<>();
        final Set<String> evaluatingEquKinds = new HashSet<>();
    }

    private void assignTextAddresses(List<RawLine> raw, Layout layout)
            throws AssemblerException {
        String section = ".text";
        for (RawLine line : raw) {
            if (line.keyword == null) {
                if (line.label != null && section.equals(".text")) {
                    if (!layout.textCounterSet) {
                        layout.textCounter = DEFAULT_TEXT_VA;
                        layout.textCounterSet = true;
                    }
                    define(line.label, layout.textCounter, line.number, layout);
                }
                continue;
            }
            if (line.keyword.equals("section")) {
                section = sectionOf(line, line.number);
                continue;
            }
            if (!section.equals(".text")) {
                continue;
            }
            if (!layout.textCounterSet) {
                layout.textCounter = DEFAULT_TEXT_VA;
                layout.textCounterSet = true;
            }
            if (line.label != null) {
                define(line.label, layout.textCounter, line.number, layout);
            }
            advance(line, layout, section);
            if (Integer.compareUnsigned(layout.textCounter, layout.textEnd) > 0) {
                layout.textEnd = layout.textCounter;
            }
        }
        long dataBase = pageAlignUp(layout.textEnd);
        layout.dataBaseOverflow = dataBase > 0xFFFF_FFFFL;
        layout.dataBase = (int) dataBase;
    }

    private void assignDataAddresses(List<RawLine> raw, Layout layout)
            throws AssemblerException {
        String section = ".text";
        for (RawLine line : raw) {
            if (line.keyword == null) {
                if (line.label != null && section.equals(".data")) {
                    initializeDataCounter(layout, line.number);
                    define(line.label, layout.dataCounter, line.number, layout);
                }
                continue;
            }
            if (line.keyword.equals("section")) {
                section = sectionOf(line, line.number);
                continue;
            }
            if (!section.equals(".data")) {
                continue;
            }
            if (line.label != null || emitsData(line.keyword)) {
                initializeDataCounter(layout, line.number);
            }
            if (line.label != null) {
                define(line.label, layout.dataCounter, line.number, layout);
            }
            advance(line, layout, section);
        }
    }

    private void assignSharedAddresses(List<RawLine> raw, Layout layout)
            throws AssemblerException {
        String section = ".text";
        for (RawLine line : raw) {
            if (line.keyword == null) {
                if (line.label != null && section.equals(".shared")) {
                    initializeSharedCounter(layout);
                    define(line.label, layout.sharedCounter, line.number, layout);
                }
                continue;
            }
            if (line.keyword.equals("section")) {
                section = sectionOf(line, line.number);
                continue;
            }
            if (!section.equals(".shared")) {
                continue;
            }
            if (!line.keyword.equals("org") && !line.keyword.equals("equ")
                    && !line.keyword.equals("db") && !line.keyword.equals("dw")
                    && !line.keyword.equals("dd")) {
                throw new AssemblerException(line.number,
                        AssemblerException.Reason.INVALID_SECTION,
                        "instructions are not allowed in .shared");
            }
            if (line.label != null || emitsData(line.keyword)) {
                initializeSharedCounter(layout);
            }
            if (line.label != null) {
                define(line.label, layout.sharedCounter, line.number, layout);
            }
            advance(line, layout, section);
        }
    }

    private static void initializeSharedCounter(Layout layout) {
        if (!layout.sharedCounterSet) {
            layout.sharedCounter = SharedMemory.VIRTUAL_ADDRESS;
            layout.sharedCounterSet = true;
        }
    }

    /** Initializes the automatic data base only when an address needs it. */
    private static void initializeDataCounter(Layout layout, int lineNumber)
            throws AssemblerException {
        if (layout.dataCounterSet) {
            return;
        }
        if (layout.dataBaseOverflow) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.INVALID_DIRECTIVE,
                    "next page boundary exceeds the 32-bit address space");
        }
        layout.dataCounter = layout.dataBase;
        layout.dataCounterSet = true;
    }

    /** Mirrors the counter advance: org and equ need no automatic data base. */
    private static boolean emitsData(String keyword) {
        return !keyword.isEmpty() && !keyword.equals("org")
                && !keyword.equals("equ");
    }

    /**
     * Aligns an address up to a page boundary, treating the address as
     * unsigned 32-bit: kernel addresses such as 0xE0000000 parse to a
     * negative {@code int}, and signed division would round the wrong
     * way. The long result deliberately preserves 2^32 so lazy data-base
     * initialization can reject an unrepresentable boundary instead of
     * wrapping to 0.
     */
    private static long pageAlignUp(int address) {
        long end = Integer.toUnsignedLong(address);
        return (end + PAGE - 1) / PAGE * PAGE;
    }

    /** Moves the location counter of the current section past one line. */
    private void advance(RawLine line, Layout layout, String section)
            throws AssemblerException {
        if (line.keyword.equals("org")) {
            if (line.operands.size() != 1) {
                throw new AssemblerException(line.number,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        "org expects exactly one operand");
            }
            List<Token> operand = line.operands.get(0);
            // Every int bit pattern names an unsigned 32-bit address. This
            // also permits symbolic kernel addresses such as base+16.
            int value = evalTokens(operand, layout, true);
            if (section.equals(".text")) {
                layout.textCounter = value;
                layout.textCounterSet = true;
            } else if (section.equals(".data")) {
                layout.dataCounter = value;
                layout.dataCounterSet = true;
            } else {
                layout.sharedCounter = value;
                layout.sharedCounterSet = true;
            }
        } else if (line.keyword.equals("db") || line.keyword.equals("dw")
                || line.keyword.equals("dd")) {
            int per = line.keyword.equals("db") ? 1 : line.keyword.equals("dw") ? 2 : 4;
            int size = per * line.operands.size();
            if (section.equals(".text")) {
                layout.textCounter += size;
            } else if (section.equals(".data")) {
                layout.dataCounter += size;
            } else {
                layout.sharedCounter += size;
            }
        } else if (!line.keyword.equals("equ") && !line.keyword.isEmpty()) {
            if (section.equals(".text")) {
                layout.textCounter += INSTRUCTION_SIZE;
            } else if (section.equals(".data")) {
                layout.dataCounter += INSTRUCTION_SIZE;
            } else {
                layout.sharedCounter += INSTRUCTION_SIZE;
            }
        }
    }

    private String sectionOf(RawLine line, int lineNumber)
            throws AssemblerException {
        if (line.operands.size() != 1 || line.operands.get(0).size() != 1
                || line.operands.get(0).get(0).kind != KIND_IDENT) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.INVALID_SECTION,
                    "section expects .text, .data or .shared");
        }
        String name = line.operands.get(0).get(0).text;
        if (!name.equals(".text") && !name.equals(".data")
                && !name.equals(".shared")) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.INVALID_SECTION,
                    "unknown section '" + name + "'");
        }
        return name;
    }

    private void define(String name, int value, int lineNumber, Layout layout)
            throws AssemblerException {
        if (layout.symbols.containsKey(name) || layout.equExpressions.containsKey(name)) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.DUPLICATE_SYMBOL,
                    "symbol '" + name + "' is defined twice");
        }
        layout.symbols.put(name, value);
        layout.labelSymbols.add(name);
    }

    // ------------------------------------------------------------------
    // expressions
    // ------------------------------------------------------------------

    /** The relocation behavior of an expression under a uniform delta. */
    private enum ExpressionKind {
        /** Independent of virtual addresses; never relocated. */
        NUMERIC,
        /** Changes by exactly the delta; suitable for an ADD_32 field. */
        ADDRESS,
        /** Address-dependent, but not safely adjustable by one delta. */
        UNSUPPORTED
    }

    /**
     * Evaluates a token expression. In pass one ({@code partial}) only
     * symbols known so far resolve, which keeps {@code org} honest
     * without a full symbol table.
     */
    private int evalTokens(List<Token> tokens, Layout layout, boolean partial)
            throws AssemblerException {
        if (tokens.isEmpty()) {
            // No tokens to derive a line from; use line 0 as a
            // fallback. Callers should reject empty operand groups
            // earlier with a proper source line.
            throw new AssemblerException(0,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "empty expression");
        }
        int[] pos = {0};
        int value = evalExpr(tokens, pos, layout, partial, 0);
        if (pos[0] != tokens.size()) {
            throw new AssemblerException(tokens.get(0).line,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "trailing tokens in expression");
        }
        return value;
    }

    private int evalExpr(List<Token> tokens, int[] pos, Layout layout, boolean partial,
            int depth) throws AssemblerException {
        if (depth > MAX_EXPR_DEPTH) {
            int line = pos[0] < tokens.size() ? tokens.get(pos[0]).line : 0;
            throw new AssemblerException(line,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "expression nesting too deep (maximum " + MAX_EXPR_DEPTH + ")");
        }
        int value = evalTerm(tokens, pos, layout, partial, depth);
        while (pos[0] < tokens.size()
                && (tokens.get(pos[0]).isPunct("+") || tokens.get(pos[0]).isPunct("-"))) {
            boolean subtract = tokens.get(pos[0]).isPunct("-");
            pos[0]++;
            int term = evalTerm(tokens, pos, layout, partial, depth);
            value = subtract ? value - term : value + term;
        }
        return value;
    }

    private int evalTerm(List<Token> tokens, int[] pos, Layout layout, boolean partial,
            int depth) throws AssemblerException {
        int value = evalFactor(tokens, pos, layout, partial, depth);
        while (pos[0] < tokens.size()
                && (tokens.get(pos[0]).isPunct("*") || tokens.get(pos[0]).isPunct("/"))) {
            boolean divide = tokens.get(pos[0]).isPunct("/");
            pos[0]++;
            int factor = evalFactor(tokens, pos, layout, partial, depth);
            if (divide) {
                if (factor == 0) {
                    throw new AssemblerException(tokens.get(0).line,
                            AssemblerException.Reason.INVALID_EXPRESSION,
                            "division by zero");
                }
                value /= factor;
            } else {
                value *= factor;
            }
        }
        return value;
    }

    private int evalFactor(List<Token> tokens, int[] pos, Layout layout, boolean partial,
            int depth) throws AssemblerException {
        if (depth > MAX_EXPR_DEPTH) {
            int line = pos[0] < tokens.size() ? tokens.get(pos[0]).line : 0;
            throw new AssemblerException(line,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "expression nesting too deep (maximum " + MAX_EXPR_DEPTH + ")");
        }
        if (pos[0] >= tokens.size()) {
            throw new AssemblerException(tokens.get(tokens.size() - 1).line,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "expression ends unexpectedly");
        }
        Token token = tokens.get(pos[0]);
        if (token.isPunct("+")) {
            pos[0]++;
            return evalFactor(tokens, pos, layout, partial, depth + 1);
        }
        if (token.isPunct("-")) {
            pos[0]++;
            return -evalFactor(tokens, pos, layout, partial, depth + 1);
        }
        if (token.isPunct("(")) {
            pos[0]++;
            int value = evalExpr(tokens, pos, layout, partial, depth + 1);
            if (pos[0] >= tokens.size() || !tokens.get(pos[0]).isPunct(")")) {
                throw new AssemblerException(token.line,
                        AssemblerException.Reason.INVALID_EXPRESSION,
                        "missing closing parenthesis");
            }
            pos[0]++;
            return value;
        }
        if (token.kind == KIND_NUMBER) {
            pos[0]++;
            return token.value;
        }
        if (token.kind == KIND_IDENT) {
            pos[0]++;
            return resolveSymbol(token.text, token.line, layout, partial);
        }
        throw new AssemblerException(token.line,
                AssemblerException.Reason.INVALID_EXPRESSION,
                "unexpected token '" + token.text + "' in expression");
    }

    private int resolveSymbol(String name, int lineNumber, Layout layout, boolean partial)
            throws AssemblerException {
        Integer known = layout.symbols.get(name);
        if (known != null) {
            return known;
        }
        if (partial) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.UNKNOWN_SYMBOL,
                    "symbol '" + name + "' is not known at this point");
        }
        if (!layout.equExpressions.containsKey(name)) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.UNKNOWN_SYMBOL,
                    "unknown symbol '" + name + "'");
        }
        if (layout.evaluatedEqu.contains(name)) {
            return layout.symbols.get(name);
        }
        if (!layout.evaluatingEqu.add(name)) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.CIRCULAR_EXPRESSION,
                    "constant '" + name + "' refers to itself");
        }
        try {
            int value = evalTokens(layout.equExpressions.get(name), layout, false);
            layout.symbols.put(name, value);
            layout.evaluatedEqu.add(name);
            return value;
        } finally {
            layout.evaluatingEqu.remove(name);
        }
    }

    /**
     * Classifies an expression independently of its numeric value. The
     * classification is recursive through {@code equ} definitions, so
     * forward references do not depend on evaluation order.
     */
    private ExpressionKind expressionKind(List<Token> tokens, Layout layout)
            throws AssemblerException {
        if (tokens.isEmpty()) {
            throw new AssemblerException(0,
                    AssemblerException.Reason.INVALID_EXPRESSION, "empty expression");
        }
        int[] pos = {0};
        ExpressionKind result = evalKindExpr(tokens, pos, layout);
        if (pos[0] != tokens.size()) {
            throw new AssemblerException(tokens.get(0).line,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "trailing tokens in expression");
        }
        return result;
    }

    private ExpressionKind evalKindExpr(List<Token> tokens, int[] pos, Layout layout)
            throws AssemblerException {
        ExpressionKind left = evalKindTerm(tokens, pos, layout);
        while (pos[0] < tokens.size()
                && (tokens.get(pos[0]).isPunct("+") || tokens.get(pos[0]).isPunct("-"))) {
            boolean subtract = tokens.get(pos[0]).isPunct("-");
            pos[0]++;
            ExpressionKind right = evalKindTerm(tokens, pos, layout);
            left = combineKinds(left, right, subtract);
        }
        return left;
    }

    private ExpressionKind evalKindTerm(List<Token> tokens, int[] pos, Layout layout)
            throws AssemblerException {
        ExpressionKind left = evalKindFactor(tokens, pos, layout);
        while (pos[0] < tokens.size()
                && (tokens.get(pos[0]).isPunct("*") || tokens.get(pos[0]).isPunct("/"))) {
            pos[0]++;
            ExpressionKind right = evalKindFactor(tokens, pos, layout);
            left = left == ExpressionKind.NUMERIC && right == ExpressionKind.NUMERIC
                    ? ExpressionKind.NUMERIC : ExpressionKind.UNSUPPORTED;
        }
        return left;
    }

    private ExpressionKind evalKindFactor(List<Token> tokens, int[] pos, Layout layout)
            throws AssemblerException {
        if (pos[0] >= tokens.size()) {
            throw new AssemblerException(tokens.get(tokens.size() - 1).line,
                    AssemblerException.Reason.INVALID_EXPRESSION,
                    "expression ends unexpectedly");
        }
        Token token = tokens.get(pos[0]);
        if (token.isPunct("+")) {
            pos[0]++;
            return evalKindFactor(tokens, pos, layout);
        }
        if (token.isPunct("-")) {
            pos[0]++;
            ExpressionKind nested = evalKindFactor(tokens, pos, layout);
            return nested == ExpressionKind.NUMERIC
                    ? ExpressionKind.NUMERIC : ExpressionKind.UNSUPPORTED;
        }
        if (token.isPunct("(")) {
            pos[0]++;
            ExpressionKind nested = evalKindExpr(tokens, pos, layout);
            if (pos[0] >= tokens.size() || !tokens.get(pos[0]).isPunct(")")) {
                throw new AssemblerException(token.line,
                        AssemblerException.Reason.INVALID_EXPRESSION,
                        "missing closing parenthesis");
            }
            pos[0]++;
            return nested;
        }
        if (token.kind == KIND_NUMBER) {
            pos[0]++;
            return ExpressionKind.NUMERIC;
        }
        if (token.kind == KIND_IDENT) {
            pos[0]++;
            return resolveKind(token.text, token.line, layout);
        }
        throw new AssemblerException(token.line,
                AssemblerException.Reason.INVALID_EXPRESSION,
                "unexpected token '" + token.text + "' in expression");
    }

    private ExpressionKind resolveKind(String name, int lineNumber, Layout layout)
            throws AssemblerException {
        if (layout.labelSymbols.contains(name)) {
            return ExpressionKind.ADDRESS;
        }
        if (!layout.equExpressions.containsKey(name)) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.UNKNOWN_SYMBOL,
                    "unknown symbol '" + name + "'");
        }
        ExpressionKind known = layout.equKinds.get(name);
        if (known != null) {
            return known;
        }
        if (!layout.evaluatingEquKinds.add(name)) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.CIRCULAR_EXPRESSION,
                    "constant '" + name + "' refers to itself");
        }
        try {
            ExpressionKind kind = expressionKind(layout.equExpressions.get(name), layout);
            layout.equKinds.put(name, kind);
            return kind;
        } finally {
            layout.evaluatingEquKinds.remove(name);
        }
    }

    private static ExpressionKind combineKinds(ExpressionKind left,
            ExpressionKind right, boolean subtract) {
        if (left == ExpressionKind.UNSUPPORTED || right == ExpressionKind.UNSUPPORTED) {
            return ExpressionKind.UNSUPPORTED;
        }
        if (subtract) {
            if (left == ExpressionKind.ADDRESS && right == ExpressionKind.ADDRESS) {
                return ExpressionKind.NUMERIC;
            }
            if (left == ExpressionKind.ADDRESS) {
                return ExpressionKind.ADDRESS;
            }
            return right == ExpressionKind.ADDRESS
                    ? ExpressionKind.UNSUPPORTED : ExpressionKind.NUMERIC;
        }
        if (left == ExpressionKind.ADDRESS && right == ExpressionKind.ADDRESS) {
            return ExpressionKind.UNSUPPORTED;
        }
        return left == ExpressionKind.ADDRESS || right == ExpressionKind.ADDRESS
                ? ExpressionKind.ADDRESS : ExpressionKind.NUMERIC;
    }

    // ------------------------------------------------------------------
    // pass two: encoding and listing
    // ------------------------------------------------------------------

    /** A growable byte area at unsigned 32-bit virtual addresses. */
    private static final class ByteSegment {
        final String name;
        final int flags;
        int base;
        boolean baseSet;
        /** Highest exclusive unsigned address written so far. */
        long maxUsed;
        /** Written ranges by unsigned start address, with exclusive ends. */
        final TreeMap<Long, Long> writes = new TreeMap<>();
        byte[] bytes = new byte[64];

        ByteSegment(String name, int flags) {
            this.name = name;
            this.flags = flags;
        }

        void put(int virtualAddress, byte[] data, int lineNumber)
                throws AssemblerException {
            long start = Integer.toUnsignedLong(virtualAddress);
            long end = start + data.length;
            if (end > 0x1_0000_0000L) {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        name + " wraps the 32-bit address space");
            }
            if (!baseSet) {
                base = virtualAddress;
                baseSet = true;
            }
            long baseAddress = Integer.toUnsignedLong(base);
            if (start < baseAddress) {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        "org moves below the start of " + name);
            }
            Map.Entry<Long, Long> previous = writes.floorEntry(start);
            Map.Entry<Long, Long> next = writes.ceilingEntry(start);
            if ((previous != null && previous.getValue() > start)
                    || (next != null && end > next.getKey())) {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        "org overlaps earlier data in " + name);
            }
            long required = end - baseAddress;
            if (required > Integer.MAX_VALUE) {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        name + " is too large for a Java byte array");
            }
            if (required > bytes.length) {
                long grown = bytes.length;
                while (grown < required) {
                    if (grown > Integer.MAX_VALUE / 2) {
                        grown = required;
                        break;
                    }
                    grown *= 2;
                }
                bytes = Arrays.copyOf(bytes, (int) grown);
            }
            System.arraycopy(data, 0, bytes, (int) (start - baseAddress), data.length);
            writes.put(start, end);
            maxUsed = Math.max(maxUsed, end);
        }

        Segment finish() {
            if (!baseSet) {
                return new Segment(name, 0, flags, new byte[0]);
            }
            int size = (int) (maxUsed - Integer.toUnsignedLong(base));
            return new Segment(name, base, flags, Arrays.copyOf(bytes, size));
        }
    }

    /** An encoded field whose expression kind is resolved after pass two. */
    private static final class PendingRelocation {
        final ByteSegment target;
        final int address;
        final List<Token> expression;
        final boolean supportsAdd32;
        final int line;
        final boolean directRelative;

        PendingRelocation(ByteSegment target, int address, List<Token> expression,
                boolean supportsAdd32, int line) {
            this(target, address, expression, supportsAdd32, line, false);
        }

        PendingRelocation(ByteSegment target, int address, List<Token> expression,
                boolean supportsAdd32, int line, boolean directRelative) {
            this.target = target;
            this.address = address;
            this.expression = new ArrayList<>(expression);
            this.supportsAdd32 = supportsAdd32;
            this.line = line;
            this.directRelative = directRelative;
        }
    }

    private Program encode(List<RawLine> raw, Layout layout)
            throws AssemblerException {
        ByteSegment text = new ByteSegment(".text", Segment.FLAG_EXECUTABLE);
        ByteSegment data = new ByteSegment(".data", Segment.FLAG_WRITABLE);
        ByteSegment shared = new ByteSegment(".shared",
                Segment.FLAG_WRITABLE | Segment.FLAG_SHARED);
        List<ListingLine> listing = new ArrayList<>();
        List<PendingRelocation> pendingRelocations = new ArrayList<>();
        String section = ".text";
        int textCounter = DEFAULT_TEXT_VA;
        int dataCounter = layout.dataBase;
        int sharedCounter = SharedMemory.VIRTUAL_ADDRESS;
        for (RawLine line : raw) {
            if (line.keyword == null) {
                if (line.label != null) {
                    listing.add(new ListingLine(line.number,
                            layout.symbols.get(line.label), line.label + ":", null));
                }
                continue;
            }
            if (line.keyword.equals("section")) {
                section = sectionOf(line, line.number);
                listing.add(new ListingLine(line.number, currentAddress(section,
                        textCounter, dataCounter, sharedCounter),
                        "section " + section, null));
                continue;
            }
            if (line.label != null) {
                Integer value = layout.symbols.get(line.label);
                listing.add(new ListingLine(line.number, value, line.label + ":", null));
            }
            if (line.keyword.equals("equ")) {
                int value = resolveSymbol(line.equName, line.number, layout, false);
                listing.add(new ListingLine(line.number, value,
                        line.equName + " = " + hex(value), null));
                continue;
            }
            ByteSegment target = section.equals(".text") ? text
                    : section.equals(".data") ? data : shared;
            if (line.keyword.equals("org")) {
                if (line.operands.size() != 1) {
                    throw new AssemblerException(line.number,
                            AssemblerException.Reason.INVALID_DIRECTIVE,
                            "org expects exactly one operand");
                }
                int value = evalTokens(line.operands.get(0), layout, false);
                if (section.equals(".text")) {
                    textCounter = value;
                } else if (section.equals(".data")) {
                    dataCounter = value;
                } else {
                    sharedCounter = value;
                }
                listing.add(new ListingLine(line.number, value, "org " + hex(value), null));
                continue;
            }
            if (line.keyword.equals("db") || line.keyword.equals("dw")
                    || line.keyword.equals("dd")) {
                int per = line.keyword.equals("db") ? 1 : line.keyword.equals("dw") ? 2 : 4;
                int address = currentAddress(section, textCounter, dataCounter,
                        sharedCounter);
                byte[] bytes = new byte[per * line.operands.size()];
                StringBuilder text2 = new StringBuilder(line.keyword);
                for (int i = 0; i < line.operands.size(); i++) {
                    int value = evalTokens(line.operands.get(i), layout, false);
                    pendingRelocations.add(new PendingRelocation(target,
                            address + i * per, line.operands.get(i), per == Integer.BYTES,
                            line.number));
                    for (int b = 0; b < per; b++) {
                        bytes[i * per + b] = (byte) (value >>> (8 * b));
                    }
                    if (i > 0) {
                        text2.append(", ");
                    }
                    text2.append(hex(value));
                }
                target.put(address, bytes, line.number);
                listing.add(new ListingLine(line.number, address, text2.toString(), bytes));
                if (section.equals(".text")) {
                    textCounter += bytes.length;
                } else if (section.equals(".data")) {
                    dataCounter += bytes.length;
                } else {
                    sharedCounter += bytes.length;
                }
                continue;
            }
            // instruction
            int address = currentAddress(section, textCounter, dataCounter,
                    sharedCounter);
            byte[] instruction = encodeInstruction(line, address, layout);
            recordInstructionRelocations(line, address, target, pendingRelocations);
            target.put(address, instruction, line.number);
            listing.add(new ListingLine(line.number, address,
                    line.text.trim(), instruction));
            if (section.equals(".text")) {
                textCounter += INSTRUCTION_SIZE;
            } else if (section.equals(".data")) {
                dataCounter += INSTRUCTION_SIZE;
            } else {
                sharedCounter += INSTRUCTION_SIZE;
            }
        }
        List<Segment> segments = new ArrayList<>();
        Segment textSegment = text.finish();
        Segment dataSegment = data.finish();
        Segment sharedSegment = shared.finish();
        if (text.baseSet) {
            segments.add(textSegment);
        }
        // .data joins the program only when bytes were actually
        // placed into it. An unwritten segment has no base of its own
        // and would otherwise land at VA 0, which kernel modules
        // cannot use (their segments must stay in kernel space).
        if (data.baseSet) {
            segments.add(dataSegment);
        }
        if (shared.baseSet) {
            segments.add(sharedSegment);
        }
        if (segments.isEmpty()) {
            segments.add(textSegment);
        }
        List<AddressRelocation> relocations = finishRelocations(pendingRelocations,
                text, data, textSegment, dataSegment, sharedSegment, segments, layout);
        Set<String> addressSymbols = findAddressSymbols(layout);
        Set<String> unsupportedSymbols = findUnsupportedSymbols(layout);
        int entry = segments.get(0).getVirtualAddress();
        return new Program(segments, entry, layout.symbols, new Listing(listing),
                relocations, addressSymbols, unsupportedSymbols);
    }

    private List<AddressRelocation> finishRelocations(
            List<PendingRelocation> pendingRelocations, ByteSegment text,
            ByteSegment data, Segment textSegment, Segment dataSegment,
            Segment sharedSegment, List<Segment> segments, Layout layout)
            throws AssemblerException {
        List<AddressRelocation> result = new ArrayList<>();
        for (PendingRelocation pending : pendingRelocations) {
            ExpressionKind expressionKind = expressionKind(pending.expression, layout);
            if ((expressionKind == ExpressionKind.NUMERIC && !pending.directRelative)
                    || (pending.directRelative
                            && expressionKind == ExpressionKind.ADDRESS)) {
                continue;
            }
            Segment segment = pending.target == text ? textSegment
                    : pending.target == data ? dataSegment : sharedSegment;
            int segmentIndex = segments.indexOf(segment);
            long offset = Integer.toUnsignedLong(pending.address)
                    - Integer.toUnsignedLong(segment.getVirtualAddress());
            AddressRelocation.Kind kind = !pending.directRelative
                    && expressionKind == ExpressionKind.ADDRESS && pending.supportsAdd32
                    ? AddressRelocation.Kind.ADD_32 : AddressRelocation.Kind.UNSUPPORTED;
            int width = kind == AddressRelocation.Kind.ADD_32 ? Integer.BYTES : 1;
            if (segmentIndex < 0 || offset < 0 || offset + width > segment.getSize()) {
                throw new AssemblerException(pending.line,
                        AssemblerException.Reason.INVALID_DIRECTIVE,
                        "address relocation lies outside its segment");
            }
            result.add(new AddressRelocation(segmentIndex, (int) offset, kind));
        }
        return result;
    }

    private Set<String> findAddressSymbols(Layout layout) throws AssemblerException {
        Set<String> result = new LinkedHashSet<>();
        List<String> names = new ArrayList<>(layout.symbols.keySet());
        names.sort(String::compareTo);
        for (String name : names) {
            if (layout.labelSymbols.contains(name)) {
                result.add(name);
            } else if (layout.equExpressions.containsKey(name)) {
                List<Token> expression = layout.equExpressions.get(name);
                int line = expression.isEmpty() ? 0 : expression.get(0).line;
                if (resolveKind(name, line, layout) == ExpressionKind.ADDRESS) {
                    result.add(name);
                }
            }
        }
        return result;
    }

    /** Finds equ symbols whose address algebra cannot take one load delta. */
    private Set<String> findUnsupportedSymbols(Layout layout)
            throws AssemblerException {
        Set<String> result = new LinkedHashSet<>();
        List<String> names = new ArrayList<>(layout.equExpressions.keySet());
        names.sort(String::compareTo);
        for (String name : names) {
            List<Token> expression = layout.equExpressions.get(name);
            int line = expression.isEmpty() ? 0 : expression.get(0).line;
            if (resolveKind(name, line, layout) == ExpressionKind.UNSUPPORTED) {
                result.add(name);
            }
        }
        return result;
    }

    private static int currentAddress(String section, int textCounter,
            int dataCounter, int sharedCounter) {
        if (section.equals(".text")) {
            return textCounter;
        }
        return section.equals(".data") ? dataCounter : sharedCounter;
    }

    private static String hex(int value) {
        return "0x" + Integer.toHexString(value);
    }

    /**
     * Captures the fixed-width fields of an instruction after its encoding
     * has succeeded. Direct branches never receive an ADD_32 relocation:
     * their immediate is a PC-relative displacement. Address-valued targets
     * need no adjustment; numeric targets and unsupported address algebra
     * are retained as UNSUPPORTED so they cannot be relocated silently.
     */
    private void recordInstructionRelocations(RawLine line, int address,
            ByteSegment target, List<PendingRelocation> pendingRelocations)
            throws AssemblerException {
        boolean directRelativeJump = isDirectRelativeJump(line.keyword);
        for (int i = 0; i < line.operands.size(); i++) {
            List<Token> tokens = line.operands.get(i);
            if ((line.keyword.equals("movzx") || line.keyword.equals("movsx"))
                    && i == 1 && tokens.size() >= 1 && tokens.get(0).kind == KIND_IDENT
                    && (tokens.get(0).text.equalsIgnoreCase("byte")
                    || tokens.get(0).text.equalsIgnoreCase("word"))) {
                tokens = tokens.subList(1, tokens.size());
            }
            Operand operand = parseOperand(tokens, line.number);
            if (operand.kind == OP_MEM && operand.dispTokens != null) {
                pendingRelocations.add(new PendingRelocation(target, address + 4,
                        operand.dispTokens, true, line.number));
            } else if (operand.kind == OP_IMM) {
                pendingRelocations.add(new PendingRelocation(target, address + 8,
                        operand.immTokens,
                        !directRelativeJump && isWideImmediate(line.keyword),
                        line.number, directRelativeJump));
            }
        }
    }

    private static boolean isDirectRelativeJump(String mnemonic) {
        switch (mnemonic) {
            case "jmp":
            case "je":
            case "jz":
            case "jne":
            case "jnz":
            case "jl":
            case "jg":
            case "jle":
            case "jge":
            case "ja":
            case "jae":
            case "jnb":
            case "jb":
            case "jc":
            case "jbe":
            case "call":
                return true;
            default:
                return false;
        }
    }

    private static boolean isWideImmediate(String mnemonic) {
        switch (mnemonic) {
            case "mov":
            case "add":
            case "sub":
            case "cmp":
            case "and":
            case "or":
            case "xor":
            case "test":
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------
    // operand parsing
    // ------------------------------------------------------------------

    /** One parsed instruction operand. */
    private static final class Operand {
        int kind;
        int regCode;
        int baseCode = -1;
        int indexCode = -1;
        int scale = 1;
        List<Token> dispTokens;
        List<Token> immTokens;
        int line;
    }

    private Operand parseOperand(List<Token> tokens, int lineNumber)
            throws AssemblerException {
        Operand operand = new Operand();
        operand.line = lineNumber;
        if (tokens.isEmpty()) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.INVALID_OPERANDS, "empty operand");
        }
        if (tokens.get(0).isPunct("[")) {
            if (tokens.size() >= 2 && tokens.get(tokens.size() - 1).isPunct("]")) {
                operand.kind = OP_MEM;
                parseMemory(tokens.subList(1, tokens.size() - 1), operand, lineNumber);
                return operand;
            }
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.INVALID_OPERANDS,
                    "memory operand needs [ ... ]");
        }
        if (tokens.size() == 1) {
            Token token = tokens.get(0);
            if (token.kind == KIND_IDENT
                    && REGISTERS.containsKey(token.text.toLowerCase(Locale.ROOT))) {
                operand.kind = OP_REG;
                operand.regCode = REGISTERS.get(token.text.toLowerCase(Locale.ROOT));
                return operand;
            }
        }
        operand.kind = OP_IMM;
        operand.immTokens = tokens;
        return operand;
    }

    /**
     * Parses the inside of a memory operand: {@code disp}, {@code base},
     * {@code base+disp} or {@code base+index*scale+disp}, with {@code +}
     * or {@code -} in front of the displacement.
     */
    private void parseMemory(List<Token> inner, Operand operand, int lineNumber)
            throws AssemblerException {
        if (inner.isEmpty()) {
            throw new AssemblerException(lineNumber,
                    AssemblerException.Reason.INVALID_OPERANDS, "empty memory operand");
        }
        Token first = inner.get(0);
        if (first.kind != KIND_IDENT
                || !REGISTERS.containsKey(first.text.toLowerCase(Locale.ROOT))) {
            operand.dispTokens = inner;
            return;
        }
        operand.baseCode = REGISTERS.get(first.text.toLowerCase(Locale.ROOT));
        int pos = 1;
        if (pos >= inner.size()) {
            return; // [base]
        }
        boolean hasSign = inner.get(pos).isPunct("+") || inner.get(pos).isPunct("-");
        boolean hasIndex = hasSign && pos + 3 < inner.size()
                && inner.get(pos + 1).kind == KIND_IDENT
                && REGISTERS.containsKey(inner.get(pos + 1).text.toLowerCase(Locale.ROOT))
                && inner.get(pos + 2).isPunct("*");
        if (hasIndex) {
            // The CPU has no subtract-index mode; reject '-' here.
            if (inner.get(pos).isPunct("-")) {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.INVALID_OPERANDS,
                        "subtract-index addressing is not supported");
            }
            operand.indexCode = REGISTERS.get(inner.get(pos + 1).text.toLowerCase(Locale.ROOT));
            Token scaleToken = inner.get(pos + 3);
            if (scaleToken.kind != KIND_NUMBER
                    || (scaleToken.value != 1 && scaleToken.value != 2 && scaleToken.value != 4)) {
                throw new AssemblerException(lineNumber,
                        AssemblerException.Reason.INVALID_OPERANDS,
                        "index scale must be 1, 2 or 4");
            }
            operand.scale = scaleToken.value;
            pos += 4;
            if (pos < inner.size()) {
                if (!inner.get(pos).isPunct("+") && !inner.get(pos).isPunct("-")) {
                    throw new AssemblerException(lineNumber,
                            AssemblerException.Reason.INVALID_OPERANDS,
                            "expected + or - before the displacement");
                }
                operand.dispTokens = inner.subList(pos, inner.size());
            }
            return;
        }
        if (hasSign) {
            operand.dispTokens = inner.subList(pos, inner.size());
            return;
        }
        throw new AssemblerException(lineNumber,
                AssemblerException.Reason.INVALID_OPERANDS,
                "expected + or - after the base register");
    }

    private int memoryMode(Operand operand) {
        if (operand.baseCode < 0) {
            return 1; // ABS
        }
        if (operand.indexCode >= 0) {
            return 4; // INDEX
        }
        return operand.dispTokens == null ? 2 : 3; // BASE / BASE_DISP
    }

    private static int scaleCode(int scale) {
        return scale == 1 ? 0 : scale == 2 ? 1 : 2;
    }

    private int evalDisp(Operand operand, Layout layout) throws AssemblerException {
        return operand.dispTokens == null ? 0
                : evalTokens(operand.dispTokens, layout, false);
    }

    // ------------------------------------------------------------------
    // instruction encoding
    // ------------------------------------------------------------------

    private byte[] encodeInstruction(RawLine line, int address, Layout layout)
            throws AssemblerException {
        String mnemonic = line.keyword;
        List<List<Token>> rawOperands = line.operands;
        switch (mnemonic) {
            case "nop":
            case "cdq":
            case "hlt":
            case "cli":
            case "sti":
            case "iret":
            case "ret":
                requireOperandCount(line, 0);
                return encode(noOperandOpcode(mnemonic), 0, 0, 0, 0, 0, 0,
                        false, false, false, 0, 0);
            case "inc":
            case "dec":
            case "neg":
            case "not":
            case "div":
            case "idiv":
            case "push":
            case "pop": {
                requireOperandCount(line, 1);
                Operand operand = parseOperand(rawOperands.get(0), line.number);
                if (operand.kind == OP_IMM) {
                    throw invalidOperands(line,
                            mnemonic + " takes a register or memory operand");
                }
                int opcode = singleOpcode(mnemonic);
                if (operand.kind == OP_REG) {
                    checkWideRegisters(operand, null, line, mnemonic);
                    return encode(opcode, operand.regCode, 0, 0, 0, 0, 0,
                            false, false, false, 0, 0);
                }
                checkAddressRegisters(operand, line);
                return encode(opcode, 0, memoryMode(operand), operand.baseCode,
                        operand.indexCode, scaleCode(operand.scale), 0,
                        false, false, false, evalDisp(operand, layout), 0);
            }
            case "shl":
            case "shr":
            case "sar": {
                requireOperandCount(line, 2);
                Operand target = parseOperand(rawOperands.get(0), line.number);
                if (target.kind == OP_IMM) {
                    throw invalidOperands(line,
                            mnemonic + " target is not a register or memory");
                }
                List<Token> countTokens = rawOperands.get(1);
                boolean fromCl = countTokens.size() == 1
                        && countTokens.get(0).kind == KIND_IDENT
                        && countTokens.get(0).text.equalsIgnoreCase("cl");
                int imm = 0;
                if (!fromCl) {
                    int value = evalTokens(countTokens, layout, false);
                    if (value < 0 || value > 255) {
                        throw new AssemblerException(line.number,
                                AssemblerException.Reason.VALUE_OUT_OF_RANGE,
                                "shift count must fit in 8 bits");
                    }
                    imm = value;
                }
                int opcode = shiftOpcode(mnemonic);
                if (target.kind == OP_REG) {
                    checkWideRegisters(target, null, line, mnemonic);
                    return encode(opcode, target.regCode, 0, 0, 0, 0, 0,
                            false, false, fromCl, 0, imm);
                }
                checkAddressRegisters(target, line);
                return encode(opcode, 0, memoryMode(target), target.baseCode,
                        target.indexCode, scaleCode(target.scale), 0,
                        false, false, fromCl, evalDisp(target, layout), imm);
            }
            case "mov":
                return encodeMov(line, rawOperands, layout);
            case "movzx":
            case "movsx":
                return encodeMoveExtend(line, rawOperands, layout,
                        mnemonic.equals("movsx"));
            case "lea": {
                requireOperandCount(line, 2);
                Operand dest = parseOperand(rawOperands.get(0), line.number);
                Operand operand = parseOperand(rawOperands.get(1), line.number);
                if (dest.kind != OP_REG || dest.regCode > 5) {
                    throw invalidOperands(line, "lea destination is a full register");
                }
                if (operand.kind != OP_MEM) {
                    throw invalidOperands(line, "lea source is a memory operand");
                }
                return encode(OpCodes.LEA, dest.regCode, memoryMode(operand),
                        operand.baseCode, operand.indexCode, scaleCode(operand.scale), 0,
                        false, false, false, evalDisp(operand, layout), 0);
            }
            case "xchg": {
                requireOperandCount(line, 2);
                Operand a = parseOperand(rawOperands.get(0), line.number);
                Operand b = parseOperand(rawOperands.get(1), line.number);
                if (a.kind == OP_REG && b.kind == OP_REG) {
                    checkWideRegisters(a, b, line, "xchg");
                    return encode(OpCodes.XCHG, a.regCode, 0, b.regCode, 0, 0, 0,
                            false, false, false, 0, 0);
                }
                Operand reg = a.kind == OP_REG ? a : b.kind == OP_REG ? b : null;
                Operand mem = a.kind == OP_MEM ? a : b.kind == OP_MEM ? b : null;
                if (reg == null || mem == null) {
                    throw invalidOperands(line,
                            "xchg takes register and memory operands");
                }
                checkWideRegisters(reg, null, line, "xchg");
                checkAddressRegisters(mem, line);
                return encode(OpCodes.XCHG, reg.regCode, memoryMode(mem), mem.baseCode,
                        mem.indexCode, scaleCode(mem.scale), 0,
                        false, false, false, evalDisp(mem, layout), 0);
            }
            case "imul": {
                requireOperandCount(line, 2);
                Operand dest = parseOperand(rawOperands.get(0), line.number);
                Operand src = parseOperand(rawOperands.get(1), line.number);
                if (dest.kind != OP_REG || src.kind == OP_IMM) {
                    throw invalidOperands(line,
                            "imul takes a register and a register or memory");
                }
                if (src.kind == OP_REG) {
                    checkWideRegisters(dest, src, line, "imul");
                    return encode(OpCodes.IMUL, dest.regCode, 0, src.regCode, 0, 0, 0,
                            false, false, false, 0, 0);
                }
                checkAddressRegisters(src, line);
                return encode(OpCodes.IMUL, dest.regCode, memoryMode(src), src.baseCode,
                        src.indexCode, scaleCode(src.scale), 0,
                        false, false, false, evalDisp(src, layout), 0);
            }
            case "add":
            case "sub":
            case "cmp":
            case "and":
            case "or":
            case "xor":
            case "test":
                return encodeAlu(line, rawOperands, layout, mnemonic);
            case "jmp":
            case "je":
            case "jz":
            case "jne":
            case "jnz":
            case "jl":
            case "jg":
            case "jle":
            case "jge":
            case "ja":
            case "jae":
            case "jnb":
            case "jb":
            case "jc":
            case "jbe":
            case "call":
                return encodeJump(line, rawOperands, layout, address, mnemonic);
            case "int": {
                requireOperandCount(line, 1);
                int value = evalTokens(rawOperands.get(0), layout, false);
                if (value < 0 || value > 255) {
                    throw new AssemblerException(line.number,
                            AssemblerException.Reason.VALUE_OUT_OF_RANGE,
                            "int vector must fit in 8 bits");
                }
                return encode(OpCodes.INT, 0, 0, 0, 0, 0, 0, true, false, false, 0, value);
            }
            case "in":
            case "out":
                return encodeIo(line, rawOperands, layout, mnemonic);
            case "lidt": {
                requireOperandCount(line, 1);
                Operand operand = parseOperand(rawOperands.get(0), line.number);
                if (operand.kind != OP_MEM) {
                    throw invalidOperands(line, "lidt takes a memory operand");
                }
                checkAddressRegisters(operand, line);
                return encode(OpCodes.LIDT, 0, memoryMode(operand), operand.baseCode,
                        operand.indexCode, scaleCode(operand.scale), 0,
                        false, false, false, evalDisp(operand, layout), 0);
            }
            default:
                throw new AssemblerException(line.number,
                        AssemblerException.Reason.UNKNOWN_MNEMONIC,
                        "unknown mnemonic '" + mnemonic + "'");
        }
    }

    private byte[] encodeMov(RawLine line, List<List<Token>> rawOperands, Layout layout)
            throws AssemblerException {
        requireOperandCount(line, 2);
        Operand dest = parseOperand(rawOperands.get(0), line.number);
        Operand src = parseOperand(rawOperands.get(1), line.number);
        if (dest.kind == OP_REG && isByteRegister(dest.regCode)) {
            throw invalidOperands(line, "8-bit register is not a mov destination");
        }
        if (dest.kind == OP_REG) {
            if (dest.regCode == 6 || dest.regCode == 7) {
                throw invalidOperands(line, "invalid mov destination register");
            }
            if (src.kind == OP_REG) {
                if (isByteRegister(src.regCode) || src.regCode == 6 || src.regCode == 7) {
                    throw invalidOperands(line, "invalid mov source register");
                }
                return encode(OpCodes.MOV_R_RM, dest.regCode, 0, src.regCode, 0, 0, 0,
                        false, false, false, 0, 0);
            }
            if (src.kind == OP_IMM) {
                int value = evalTokens(src.immTokens, layout, false);
                return encode(OpCodes.MOV_R_RM, dest.regCode, 0, 0, 0, 0, 0,
                        true, false, false, 0, value);
            }
            checkAddressRegisters(src, line);
            return encode(OpCodes.MOV_R_RM, dest.regCode, memoryMode(src), src.baseCode,
                    src.indexCode, scaleCode(src.scale), 0,
                    false, false, false, evalDisp(src, layout), 0);
        }
        if (dest.kind == OP_MEM) {
            checkAddressRegisters(dest, line);
            if (src.kind == OP_REG) {
                // Byte registers are valid as 8-bit store sources
                // (AGENTS.md section 4.2); codes 6-7 are not implemented.
                if (src.regCode == 6 || src.regCode == 7) {
                    throw invalidOperands(line, "invalid mov source register");
                }
                return encode(OpCodes.MOV_RM_R, src.regCode, memoryMode(dest),
                        dest.baseCode, dest.indexCode, scaleCode(dest.scale), 0,
                        false, false, false, evalDisp(dest, layout), 0);
            }
            if (src.kind == OP_IMM) {
                int value = evalTokens(src.immTokens, layout, false);
                return encode(OpCodes.MOV_RM_R, 0, memoryMode(dest), dest.baseCode,
                        dest.indexCode, scaleCode(dest.scale), 0,
                        true, false, false, evalDisp(dest, layout), value);
            }
            throw invalidOperands(line, "mov memory needs a register or immediate source");
        }
        throw invalidOperands(line, "mov destination is not a register or memory");
    }

    private byte[] encodeMoveExtend(RawLine line, List<List<Token>> rawOperands,
            Layout layout, boolean sign) throws AssemblerException {
        requireOperandCount(line, 2);
        Operand dest = parseOperand(rawOperands.get(0), line.number);
        if (dest.kind != OP_REG || dest.regCode > 5) {
            throw invalidOperands(line,
                    (sign ? "movsx" : "movzx") + " destination must be a 32-bit register");
        }
        List<Token> srcTokens = rawOperands.get(1);
        int width = 8;
        int pos = 0;
        if (srcTokens.size() >= 1 && srcTokens.get(0).kind == KIND_IDENT
                && (srcTokens.get(0).text.equalsIgnoreCase("byte")
                || srcTokens.get(0).text.equalsIgnoreCase("word"))) {
            width = srcTokens.get(0).text.equalsIgnoreCase("word") ? 16 : 8;
            pos = 1;
        }
        Operand src = parseOperand(srcTokens.subList(pos, srcTokens.size()), line.number);
        if (src.kind == OP_IMM) {
            throw invalidOperands(line, "movzx/movsx source is not a register or memory");
        }
        int widthCode = width == 8 ? 0 : 1;
        if (src.kind == OP_REG) {
            if (width == 16) {
                throw invalidOperands(line, "16-bit source needs a memory operand");
            }
            if (!isByteRegister(src.regCode) && src.regCode > 5) {
                throw invalidOperands(line, "invalid source register");
            }
            return encode(sign ? OpCodes.MOVSX : OpCodes.MOVZX, dest.regCode, 0,
                    src.regCode, 0, 0, widthCode, false, false, false, 0, 0);
        }
        checkAddressRegisters(src, line);
        return encode(sign ? OpCodes.MOVSX : OpCodes.MOVZX, dest.regCode, memoryMode(src),
                src.baseCode, src.indexCode, scaleCode(src.scale), widthCode,
                false, false, false, evalDisp(src, layout), 0);
    }

    private byte[] encodeAlu(RawLine line, List<List<Token>> rawOperands, Layout layout,
            String mnemonic) throws AssemblerException {
        requireOperandCount(line, 2);
        Operand dest = parseOperand(rawOperands.get(0), line.number);
        Operand src = parseOperand(rawOperands.get(1), line.number);
        int opcode = aluOpcode(mnemonic);
        if (dest.kind == OP_IMM) {
            throw invalidOperands(line,
                    mnemonic + " destination is not a register or memory");
        }
        if (dest.kind == OP_REG && src.kind == OP_REG) {
            checkWideRegisters(dest, src, line, mnemonic);
            return encode(opcode, src.regCode, 0, dest.regCode, 0, 0, 0,
                    false, false, false, 0, 0);
        }
        if (dest.kind == OP_REG && src.kind == OP_IMM) {
            checkWideRegisters(dest, null, line, mnemonic);
            int value = evalTokens(src.immTokens, layout, false);
            return encode(opcode, dest.regCode, 0, 0, 0, 0, 0,
                    true, true, false, 0, value);
        }
        if (dest.kind == OP_MEM) {
            checkAddressRegisters(dest, line);
            if (src.kind == OP_REG) {
                checkWideRegisters(null, src, line, mnemonic);
                return encode(opcode, src.regCode, memoryMode(dest), dest.baseCode,
                        dest.indexCode, scaleCode(dest.scale), 0,
                        false, false, false, evalDisp(dest, layout), 0);
            }
            if (src.kind == OP_IMM) {
                int value = evalTokens(src.immTokens, layout, false);
                return encode(opcode, 0, memoryMode(dest), dest.baseCode,
                        dest.indexCode, scaleCode(dest.scale), 0,
                        true, false, false, evalDisp(dest, layout), value);
            }
        }
        throw invalidOperands(line, mnemonic + " operands do not fit");
    }

    private byte[] encodeJump(RawLine line, List<List<Token>> rawOperands, Layout layout,
            int address, String mnemonic) throws AssemblerException {
        requireOperandCount(line, 1);
        Operand operand = parseOperand(rawOperands.get(0), line.number);
        int opcode = jumpOpcode(mnemonic);
        if (operand.kind == OP_IMM) {
            int target = evalTokens(operand.immTokens, layout, false);
            int relative = target - (address + INSTRUCTION_SIZE);
            return encode(opcode, 0, 0, 0, 0, 0, 0, true, false, false, 0, relative);
        }
        if (operand.kind == OP_REG) {
            checkWideRegisters(operand, null, line, mnemonic);
            return encode(opcode, operand.regCode, 0, 0, 0, 0, 0,
                    false, false, false, 0, 0);
        }
        checkAddressRegisters(operand, line);
        return encode(opcode, 0, memoryMode(operand), operand.baseCode,
                operand.indexCode, scaleCode(operand.scale), 0,
                false, false, false, evalDisp(operand, layout), 0);
    }

    private byte[] encodeIo(RawLine line, List<List<Token>> rawOperands, Layout layout,
            String mnemonic) throws AssemblerException {
        requireOperandCount(line, 2);
        Operand first = parseOperand(rawOperands.get(0), line.number);
        Operand second = parseOperand(rawOperands.get(1), line.number);
        boolean immPort;
        int port = 0;
        if (mnemonic.equals("in")) {
            if (first.kind != OP_REG || first.regCode != 0) {
                throw invalidOperands(line, "in reads into eax");
            }
            if (second.kind == OP_IMM) {
                immPort = true;
                port = evalTokens(second.immTokens, layout, false);
            } else if (second.kind == OP_REG && second.regCode == 3) {
                immPort = false;
            } else {
                throw invalidOperands(line, "in port is an immediate or edx");
            }
        } else {
            if (second.kind != OP_REG || second.regCode != 0) {
                throw invalidOperands(line, "out writes eax");
            }
            if (first.kind == OP_IMM) {
                immPort = true;
                port = evalTokens(first.immTokens, layout, false);
            } else if (first.kind == OP_REG && first.regCode == 3) {
                immPort = false;
            } else {
                throw invalidOperands(line, "out port is an immediate or edx");
            }
        }
        if (immPort && (port < 0 || port > 255)) {
            throw new AssemblerException(line.number,
                    AssemblerException.Reason.VALUE_OUT_OF_RANGE,
                    "port must fit in 8 bits");
        }
        return encode(mnemonic.equals("in") ? OpCodes.IN : OpCodes.OUT, 0, 0, 0, 0, 0, 0,
                immPort, false, false, 0, port);
    }

    // ------------------------------------------------------------------
    // encoding helpers
    // ------------------------------------------------------------------

    private static byte[] encode(int opcode, int reg, int mode, int base, int index,
            int scale, int width, boolean imm, boolean dir, boolean countFromCl,
            int disp, int immValue) {
        byte[] bytes = new byte[16];
        bytes[0] = (byte) opcode;
        bytes[1] = (byte) ((reg & 0xF) | ((mode & 0xF) << 4));
        bytes[2] = (byte) ((base & 0xF) | ((index & 0xF) << 4));
        int ctrl = (scale & 0x3) | ((width & 0x3) << 2)
                | (imm ? 0x10 : 0) | (dir ? 0x20 : 0) | (countFromCl ? 0x40 : 0);
        bytes[3] = (byte) ctrl;
        putInt(bytes, 4, disp);
        putInt(bytes, 8, immValue);
        return bytes;
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
        target[offset + 3] = (byte) (value >>> 24);
    }

    private static boolean isByteRegister(int code) {
        return code >= 8 && code <= 11;
    }

    private void checkAddressRegisters(Operand operand, RawLine line)
            throws AssemblerException {
        if (operand.baseCode > 5) {
            throw invalidOperands(line, "base register must be a 32-bit register");
        }
        if (operand.indexCode > 5) {
            throw invalidOperands(line, "index register must be a 32-bit register");
        }
    }

    private void checkWideRegisters(Operand dest, Operand src, RawLine line,
            String mnemonic) throws AssemblerException {
        if (dest != null && dest.regCode > 5) {
            throw invalidOperands(line, mnemonic + " operands must be 32-bit registers");
        }
        if (src != null && src.regCode > 5) {
            throw invalidOperands(line, mnemonic + " operands must be 32-bit registers");
        }
    }

    private void requireOperandCount(RawLine line, int count)
            throws AssemblerException {
        if (line.operands.size() != count) {
            throw new AssemblerException(line.number,
                    AssemblerException.Reason.INVALID_OPERANDS,
                    "instruction expects " + count + " operand(s), got "
                            + line.operands.size());
        }
    }

    private AssemblerException invalidOperands(RawLine line, String message) {
        return new AssemblerException(line.number,
                AssemblerException.Reason.INVALID_OPERANDS, message);
    }

    private static int noOperandOpcode(String mnemonic) {
        switch (mnemonic) {
            case "nop": return OpCodes.NOP;
            case "cdq": return OpCodes.CDQ;
            case "hlt": return OpCodes.HLT;
            case "cli": return OpCodes.CLI;
            case "sti": return OpCodes.STI;
            case "iret": return OpCodes.IRET;
            default: return OpCodes.RET;
        }
    }

    private static int singleOpcode(String mnemonic) {
        switch (mnemonic) {
            case "inc": return OpCodes.INC;
            case "dec": return OpCodes.DEC;
            case "neg": return OpCodes.NEG;
            case "not": return OpCodes.NOT;
            case "div": return OpCodes.DIV;
            case "idiv": return OpCodes.IDIV;
            case "push": return OpCodes.PUSH;
            default: return OpCodes.POP;
        }
    }

    private static int shiftOpcode(String mnemonic) {
        switch (mnemonic) {
            case "shl": return OpCodes.SHL;
            case "shr": return OpCodes.SHR;
            default: return OpCodes.SAR;
        }
    }

    private static int aluOpcode(String mnemonic) {
        switch (mnemonic) {
            case "add": return OpCodes.ADD;
            case "sub": return OpCodes.SUB;
            case "cmp": return OpCodes.CMP;
            case "and": return OpCodes.AND;
            case "or": return OpCodes.OR;
            case "xor": return OpCodes.XOR;
            default: return OpCodes.TEST;
        }
    }

    private static int jumpOpcode(String mnemonic) {
        switch (mnemonic) {
            case "jmp": return OpCodes.JMP;
            case "je":
            case "jz": return OpCodes.JE;
            case "jne":
            case "jnz": return OpCodes.JNE;
            case "jl": return OpCodes.JL;
            case "jg": return OpCodes.JG;
            case "jle": return OpCodes.JLE;
            case "jge": return OpCodes.JGE;
            case "ja": return OpCodes.JA;
            case "jae":
            case "jnb": return OpCodes.JAE;
            case "jb":
            case "jc": return OpCodes.JB;
            case "jbe": return OpCodes.JBE;
            default: return OpCodes.CALL;
        }
    }
}