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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Small, tolerant lexical highlighter for the GUI-2 editor. It is
 * deliberately not a parser: incomplete source while typing never causes
 * an exception and never prevents the remaining text from being shown.
 * Token offsets are UTF-16 offsets into the source, as used by Swing's
 * {@code StyledDocument}.
 */
final class SyntaxHighlighter {

    /** Visual categories used by the editor panel. */
    enum Kind {
        KEYWORD,
        DIRECTIVE,
        REGISTER,
        LABEL,
        NUMBER,
        STRING,
        COMMENT,
        OPERATOR
    }

    /** One half-open source range with its visual category. */
    static final class Token {

        private final int start;
        private final int end;
        private final Kind kind;

        private Token(int start, int end, Kind kind) {
            this.start = start;
            this.end = end;
            this.kind = kind;
        }

        int getStart() {
            return start;
        }

        int getEnd() {
            return end;
        }

        Kind getKind() {
            return kind;
        }
    }

    private static final Set<String> ASSEMBLER_INSTRUCTIONS = Set.of(
            "mov", "movzx", "movsx", "lea", "xchg", "push", "pop",
            "add", "sub", "inc", "dec", "neg", "imul", "div", "idiv",
            "cdq", "cmp", "and", "or", "xor", "not", "test", "shl",
            "shr", "sar", "jmp", "je", "jne", "jl", "jg", "jle",
            "jge", "ja", "jae", "jb", "jbe", "call", "ret", "int",
            "iret", "hlt", "cli", "sti", "lidt", "in", "out", "nop");

    private static final Set<String> ASSEMBLER_DIRECTIVES = Set.of(
            "section", "org", "db", "dw", "dd", "equ", "byte", "word");

    private static final Set<String> REGISTERS = Set.of(
            "eax", "ebx", "ecx", "edx", "ebp", "esp", "eip", "eflags",
            "cr0", "cr2", "cr3", "idtr", "ksp", "cpl", "al", "bl",
            "cl", "dl", "cs", "ss");

    private static final Set<String> SYSC_KEYWORDS = Set.of(
            "int", "char", "u32", "void", "struct", "if", "else", "while",
            "for", "return", "asm", "__kernel", "__interrupt");

    private SyntaxHighlighter() {
    }

    /**
     * Highlights one complete source string.
     *
     * @param source source text, not {@code null}
     * @param language source language, not {@code null}
     * @return immutable tokens in source order
     */
    static List<Token> highlight(String source,
            ProgramEditorModel.Language language) {
        if (source == null || language == null) {
            throw new IllegalArgumentException(
                    "source and language must not be null");
        }
        List<Token> tokens = language == ProgramEditorModel.Language.SYSC
                ? sysc(source) : assembler(source);
        return List.copyOf(tokens);
    }

    private static List<Token> assembler(String source) {
        List<Token> tokens = new ArrayList<>();
        int lineStart = 0;
        while (lineStart < source.length()) {
            int newline = source.indexOf('\n', lineStart);
            int lineEnd = newline < 0 ? source.length() : newline;
            assemblerLine(source, lineStart, lineEnd, tokens);
            if (newline < 0) {
                break;
            }
            lineStart = newline + 1;
        }
        return tokens;
    }

    private static void assemblerLine(String source, int start, int end,
            List<Token> tokens) {
        int index = start;
        while (index < end) {
            char current = source.charAt(index);
            if (current == ';') {
                add(tokens, index, end, Kind.COMMENT);
                return;
            }
            if (current == '"' || current == '\'') {
                int literalEnd = literalEnd(source, index, end);
                add(tokens, index, literalEnd, Kind.STRING);
                index = literalEnd;
                continue;
            }
            if (Character.isDigit(current)) {
                int numberEnd = assemblerNumberEnd(source, index, end);
                add(tokens, index, numberEnd, Kind.NUMBER);
                index = numberEnd;
                continue;
            }
            if (isWordStart(current)) {
                int wordStart = index++;
                while (index < end && isWordPart(source.charAt(index))) {
                    index++;
                }
                String word = source.substring(wordStart, index);
                String lower = word.toLowerCase(Locale.ROOT);
                int after = index;
                while (after < end
                        && Character.isWhitespace(source.charAt(after))) {
                    after++;
                }
                Kind kind = null;
                if (after < end && source.charAt(after) == ':') {
                    kind = Kind.LABEL;
                } else if (lower.startsWith(".")
                        || ASSEMBLER_DIRECTIVES.contains(lower)) {
                    kind = Kind.DIRECTIVE;
                } else if (REGISTERS.contains(lower)) {
                    kind = Kind.REGISTER;
                } else if (ASSEMBLER_INSTRUCTIONS.contains(lower)) {
                    kind = Kind.KEYWORD;
                }
                if (kind != null) {
                    add(tokens, wordStart, index, kind);
                }
                continue;
            }
            index++;
        }
    }

    private static int assemblerNumberEnd(String source, int start, int end) {
        if (source.charAt(start) == '0' && start + 1 < end
                && (source.charAt(start + 1) == 'x'
                        || source.charAt(start + 1) == 'X')) {
            int index = start + 2;
            while (index < end && isHexDigit(source.charAt(index))) {
                index++;
            }
            return index;
        }
        int index = start;
        while (index < end && Character.isDigit(source.charAt(index))) {
            index++;
        }
        return index;
    }

    private static List<Token> sysc(String source) {
        List<Token> tokens = new ArrayList<>();
        int index = 0;
        while (index < source.length()) {
            char current = source.charAt(index);
            if (Character.isWhitespace(current)) {
                index++;
                continue;
            }
            if (current == '"' || current == '\'') {
                int literalEnd = literalEnd(source, index, source.length());
                add(tokens, index, literalEnd, Kind.STRING);
                index = literalEnd;
                continue;
            }
            if (isIdentifierStart(current)) {
                int wordStart = index++;
                while (index < source.length()
                        && isIdentifierPart(source.charAt(index))) {
                    index++;
                }
                String word = source.substring(wordStart, index);
                if (SYSC_KEYWORDS.contains(word)) {
                    add(tokens, wordStart, index, Kind.KEYWORD);
                }
                continue;
            }
            if (Character.isDigit(current)) {
                int numberStart = index++;
                while (index < source.length()
                        && Character.isDigit(source.charAt(index))) {
                    index++;
                }
                add(tokens, numberStart, index, Kind.NUMBER);
                continue;
            }
            if (isOperator(current)) {
                int operatorStart = index++;
                if (index < source.length() && isOperatorPair(
                        current, source.charAt(index))) {
                    index++;
                }
                add(tokens, operatorStart, index, Kind.OPERATOR);
                continue;
            }
            index++;
        }
        return tokens;
    }

    private static int literalEnd(String source, int start, int end) {
        char quote = source.charAt(start);
        int index = start + 1;
        while (index < end) {
            char current = source.charAt(index);
            if (current == '\n' || current == '\r') {
                break;
            }
            index++;
            if (current == quote) {
                break;
            }
        }
        return index;
    }

    private static boolean isOperatorPair(char first, char second) {
        return (first == '&' && second == '&')
                || (first == '|' && second == '|')
                || (first == '=' && second == '=')
                || (first == '!' && second == '=')
                || (first == '<' && second == '=')
                || (first == '>' && second == '=');
    }

    private static boolean isOperator(char value) {
        return "+-*/%&|^!~<>=.".indexOf(value) >= 0;
    }

    private static boolean isWordStart(char value) {
        return Character.isLetter(value) || value == '_' || value == '.';
    }

    private static boolean isWordPart(char value) {
        return Character.isLetterOrDigit(value) || value == '_'
                || value == '.';
    }

    private static boolean isIdentifierStart(char value) {
        return Character.isLetter(value) || value == '_';
    }

    private static boolean isIdentifierPart(char value) {
        return Character.isLetterOrDigit(value) || value == '_';
    }

    private static boolean isHexDigit(char value) {
        return Character.isDigit(value)
                || (value >= 'a' && value <= 'f')
                || (value >= 'A' && value <= 'F');
    }

    private static void add(List<Token> tokens, int start, int end,
            Kind kind) {
        if (end > start) {
            tokens.add(new Token(start, end, kind));
        }
    }
}
