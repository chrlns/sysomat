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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the tolerant Assembler and SysC highlighting scanner. */
class SyntaxHighlighterTest {

    @Test
    @DisplayName("Assembler keywords, registers, labels and comments are tokens")
    void highlightsAssembler() {
        String source = "; comment\nsection .text\nstart:\n"
                + "    mov eax, 0x80 ; trap\n";

        List<SyntaxHighlighter.Token> tokens = SyntaxHighlighter.highlight(
                source, ProgramEditorModel.Language.ASSEMBLER);

        assertToken(source, tokens, "; comment", SyntaxHighlighter.Kind.COMMENT);
        assertToken(source, tokens, "section", SyntaxHighlighter.Kind.DIRECTIVE);
        assertToken(source, tokens, ".text", SyntaxHighlighter.Kind.DIRECTIVE);
        assertToken(source, tokens, "start", SyntaxHighlighter.Kind.LABEL);
        assertToken(source, tokens, "mov", SyntaxHighlighter.Kind.KEYWORD);
        assertToken(source, tokens, "eax", SyntaxHighlighter.Kind.REGISTER);
        assertToken(source, tokens, "0x80", SyntaxHighlighter.Kind.NUMBER);
        assertToken(source, tokens, "; trap", SyntaxHighlighter.Kind.COMMENT);
    }

    @Test
    @DisplayName("SysC keywords, literals and operators are tokens")
    void highlightsSysc() {
        String source = "__kernel int pick(int current) {\n"
                + "  if (current >= 0 && current != 42) { return 'x'; }\n"
                + "  return \"text\";\n"
                + "}\n";

        List<SyntaxHighlighter.Token> tokens = SyntaxHighlighter.highlight(
                source, ProgramEditorModel.Language.SYSC);

        assertToken(source, tokens, "__kernel", SyntaxHighlighter.Kind.KEYWORD);
        assertToken(source, tokens, "if", SyntaxHighlighter.Kind.KEYWORD);
        assertToken(source, tokens, "return", SyntaxHighlighter.Kind.KEYWORD);
        assertToken(source, tokens, "42", SyntaxHighlighter.Kind.NUMBER);
        assertToken(source, tokens, "'x'", SyntaxHighlighter.Kind.STRING);
        assertToken(source, tokens, "\"text\"", SyntaxHighlighter.Kind.STRING);
        assertToken(source, tokens, "&&", SyntaxHighlighter.Kind.OPERATOR);
        assertToken(source, tokens, ">=", SyntaxHighlighter.Kind.OPERATOR);
    }

    @Test
    @DisplayName("SysC struct and unsigned keywords and field access are tokens")
    void highlightsStructsAndUnsigned() {
        String source = "struct Pair { int left; };\n"
                + "u32 value = pair.left;\n";

        List<SyntaxHighlighter.Token> tokens = SyntaxHighlighter.highlight(
                source, ProgramEditorModel.Language.SYSC);

        assertToken(source, tokens, "struct", SyntaxHighlighter.Kind.KEYWORD);
        assertToken(source, tokens, "u32", SyntaxHighlighter.Kind.KEYWORD);
        assertToken(source, tokens, ".", SyntaxHighlighter.Kind.OPERATOR);
    }

    @Test
    @DisplayName("incomplete input remains highlightable without exceptions")
    void incompleteInputIsTolerated() {
        assertDoesNotThrow(() -> SyntaxHighlighter.highlight(
                "int main( { \"unterminated", ProgramEditorModel.Language.SYSC));
        assertDoesNotThrow(() -> SyntaxHighlighter.highlight(
                "mov eax, ; comment", ProgramEditorModel.Language.ASSEMBLER));
    }

    @Test
    @DisplayName("the token list is immutable and covers valid ranges")
    void tokensAreImmutableAndOrdered() {
        String source = "int value = 1;";
        List<SyntaxHighlighter.Token> tokens = SyntaxHighlighter.highlight(
                source, ProgramEditorModel.Language.SYSC);

        assertTrue(tokens.size() >= 2);
        int previousEnd = 0;
        for (SyntaxHighlighter.Token token : tokens) {
            assertTrue(token.getStart() >= previousEnd);
            assertTrue(token.getEnd() > token.getStart());
            assertTrue(token.getEnd() <= source.length());
            previousEnd = token.getEnd();
        }
        assertThrows(UnsupportedOperationException.class, tokens::clear);
    }

    private static void assertToken(String source,
            List<SyntaxHighlighter.Token> tokens, String text,
            SyntaxHighlighter.Kind kind) {
        for (SyntaxHighlighter.Token token : tokens) {
            if (token.getKind() == kind
                    && source.substring(token.getStart(), token.getEnd())
                            .equals(text)) {
                return;
            }
        }
        throw new AssertionError("missing token " + kind + " for " + text);
    }
}
