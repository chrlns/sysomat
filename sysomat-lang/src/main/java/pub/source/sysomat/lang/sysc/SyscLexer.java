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

import java.util.ArrayList;
import java.util.List;

/**
 * The lexer of the SysC stage 1 language ({@code docs/sysc-grammar.ebnf},
 * task T6.1). It turns source text into a token list that always ends
 * with an {@link SyscToken.Kind#EOF} token. Every token carries line
 * and column; lexical errors are reported as {@link SyscException}
 * with position.
 *
 * <p>The language has no comments and no escape sequences (AGENTS.md
 * section 5, stage 1). Integer literals are decimal and must fit into
 * 32 unsigned bits. Keywords are recognised by the parser from the
 * token text.</p>
 */
public final class SyscLexer {

    private static final long MAX_UNSIGNED = 4294967295L;

    private final String source;
    private int index;
    private int line = 1;
    private int column = 1;

    private SyscLexer(String source) {
        this.source = source;
    }

    /**
     * Tokenizes the whole source. The result ends with an EOF token.
     *
     * @param source the complete SysC source text
     * @return the token list, last token is EOF
     * @throws SyscException on a lexical error, with line and column
     */
    public static List<SyscToken> tokenize(String source) throws SyscException {
        SyscLexer lexer = new SyscLexer(source);
        List<SyscToken> tokens = new ArrayList<>();
        while (true) {
            SyscToken token = lexer.nextToken();
            tokens.add(token);
            if (token.getKind() == SyscToken.Kind.EOF) {
                return tokens;
            }
        }
    }

    private SyscToken nextToken() throws SyscException {
        skipWhitespace();
        int startLine = line;
        int startColumn = column;
        if (index >= source.length()) {
            return new SyscToken(SyscToken.Kind.EOF, "", startLine, startColumn);
        }
        char c = source.charAt(index);
        if (isIdentStart(c)) {
            return readIdentifier(startLine, startColumn);
        }
        if (Character.isDigit(c)) {
            return readNumber(startLine, startColumn);
        }
        switch (c) {
            case '\'':
                return readCharLiteral(startLine, startColumn);
            case '"':
                return readStringLiteral(startLine, startColumn);
            case '(':
                return simple(SyscToken.Kind.LPAREN);
            case ')':
                return simple(SyscToken.Kind.RPAREN);
            case '{':
                return simple(SyscToken.Kind.LBRACE);
            case '}':
                return simple(SyscToken.Kind.RBRACE);
            case '[':
                return simple(SyscToken.Kind.LBRACKET);
            case ']':
                return simple(SyscToken.Kind.RBRACKET);
            case ';':
                return simple(SyscToken.Kind.SEMI);
            case ',':
                return simple(SyscToken.Kind.COMMA);
            case '.':
                return simple(SyscToken.Kind.DOT);
            case '=':
                return pair(SyscToken.Kind.EQUAL, '=', SyscToken.Kind.ASSIGN);
            case '!':
                return pair(SyscToken.Kind.NOT_EQUAL, '=', SyscToken.Kind.BANG);
            case '<':
                return pair(SyscToken.Kind.LESS_EQUAL, '=', SyscToken.Kind.LESS);
            case '>':
                return pair(SyscToken.Kind.GREATER_EQUAL, '=', SyscToken.Kind.GREATER);
            case '&':
                return pair(SyscToken.Kind.AND_AND, '&', SyscToken.Kind.AMP);
            case '|':
                return pair(SyscToken.Kind.OR_OR, '|', SyscToken.Kind.PIPE);
            case '~':
                return simple(SyscToken.Kind.TILDE);
            case '+':
                return simple(SyscToken.Kind.PLUS);
            case '-':
                return simple(SyscToken.Kind.MINUS);
            case '*':
                return simple(SyscToken.Kind.STAR);
            case '/':
                return simple(SyscToken.Kind.SLASH);
            case '%':
                return simple(SyscToken.Kind.PERCENT);
            case '^':
                return simple(SyscToken.Kind.CARET);
            default:
                throw new SyscException("unexpected character '" + c + "'",
                        startLine, startColumn);
        }
    }

    private SyscToken simple(SyscToken.Kind kind) {
        String text = String.valueOf(source.charAt(index));
        int tokenLine = line;
        int tokenColumn = column;
        advance();
        return new SyscToken(kind, text, tokenLine, tokenColumn);
    }

    /**
     * Lexes an operator whose first character is at the current
     * position: the two-character form when {@code pairChar} follows,
     * otherwise the single-character form.
     */
    private SyscToken pair(SyscToken.Kind pairKind, char pairChar,
            SyscToken.Kind singleKind) {
        int tokenLine = line;
        int tokenColumn = column;
        char first = source.charAt(index);
        if (index + 1 < source.length() && source.charAt(index + 1) == pairChar) {
            advance();
            advance();
            return new SyscToken(pairKind, "" + first + pairChar, tokenLine, tokenColumn);
        }
        advance();
        return new SyscToken(singleKind, String.valueOf(first), tokenLine, tokenColumn);
    }

    private SyscToken readIdentifier(int startLine, int startColumn) {
        int start = index;
        while (index < source.length() && isIdentPart(source.charAt(index))) {
            advance();
        }
        String text = source.substring(start, index);
        return new SyscToken(SyscToken.Kind.IDENT, text, startLine, startColumn);
    }

    private SyscToken readNumber(int startLine, int startColumn) throws SyscException {
        int start = index;
        while (index < source.length() && Character.isDigit(source.charAt(index))) {
            advance();
        }
        String text = source.substring(start, index);
        long value;
        try {
            value = Long.parseLong(text);
        } catch (NumberFormatException exception) {
            throw new SyscException("integer literal exceeds 32 bits",
                    startLine, startColumn);
        }
        if (value > MAX_UNSIGNED) {
            throw new SyscException("integer literal exceeds 32 bits", startLine, startColumn);
        }
        return new SyscToken(SyscToken.Kind.NUMBER, text, startLine, startColumn);
    }

    private SyscToken readCharLiteral(int startLine, int startColumn) throws SyscException {
        int startLine2 = startLine;
        advance(); // opening quote
        if (index >= source.length() || source.charAt(index) == '\''
                || source.charAt(index) == '\n') {
            throw new SyscException("unterminated character literal", startLine2, startColumn);
        }
        char c = source.charAt(index);
        advance();
        if (index >= source.length() || source.charAt(index) != '\'') {
            throw new SyscException("character literal must contain exactly one character",
                    startLine2, startColumn);
        }
        advance(); // closing quote
        return new SyscToken(SyscToken.Kind.CHAR_LITERAL, "'" + c + "'",
                startLine2, startColumn);
    }

    private SyscToken readStringLiteral(int startLine, int startColumn) throws SyscException {
        StringBuilder text = new StringBuilder();
        advance(); // opening quote
        while (true) {
            if (index >= source.length() || source.charAt(index) == '\n') {
                throw new SyscException("unterminated string literal", startLine, startColumn);
            }
            char c = source.charAt(index);
            advance();
            if (c == '"') {
                break;
            }
            text.append(c);
        }
        return new SyscToken(SyscToken.Kind.STRING_LITERAL, text.toString(),
                startLine, startColumn);
    }

    private void skipWhitespace() {
        while (index < source.length()) {
            char c = source.charAt(index);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                advance();
            } else {
                return;
            }
        }
    }

    private void advance() {
        if (source.charAt(index) == '\n') {
            line++;
            column = 1;
        } else {
            column++;
        }
        index++;
    }

    private static boolean isIdentStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}