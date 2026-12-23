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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextPane;
import javax.swing.text.AttributeSet;
import javax.swing.text.StyleConstants;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Swing tests for the GUI-2 source editor. */
class ProgramEditorPanelTest {

    @Test
    @DisplayName("the editor is editable and applies Assembler styles")
    void editsAndHighlightsAssembler() throws Exception {
        String source = "section .text\nstart:\n    mov eax, 1 ; comment\n";
        ProgramEditorModel model = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, source);
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), model);
        JTextPane editor = editor(panel);

        assertTrue(editor.isEditable());
        assertTrue(StyleConstants.isBold(attributes(editor,
                source.indexOf("mov"))));
        assertTrue(StyleConstants.isItalic(attributes(editor,
                source.indexOf("; comment"))));

        editor.getDocument().insertString(editor.getDocument().getLength(),
                "    nop\n", null);

        assertEquals(source + "    nop\n", model.getSource());
    }

    @Test
    @DisplayName("language and variant changes preserve text, caret and selection")
    void changesPreserveEditorState() {
        String source = "int main() {\n    return 0;\n}\n";
        ProgramEditorModel model = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC, source);
        AppModel appModel = germanModel();
        ProgramEditorPanel panel = new ProgramEditorPanel(appModel, model);
        JTextPane editor = editor(panel);
        editor.select(5, 12);
        int caret = editor.getCaretPosition();
        int selectionStart = editor.getSelectionStart();
        int selectionEnd = editor.getSelectionEnd();

        // The language now comes from the document model (project tree
        // or file extension); the panel only re-applies its highlighting.
        model.setLanguage(ProgramEditorModel.Language.ASSEMBLER);
        panel.applyTexts();
        assertEquals(ProgramEditorModel.Language.ASSEMBLER,
                model.getLanguage());
        assertState(editor, source, caret, selectionStart, selectionEnd);

        appModel.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertState(editor, source, caret, selectionStart, selectionEnd);

        VariantSupport support = new VariantSupport();
        for (UiVariant variant : UiVariant.values()) {
            appModel.setVariant(variant);
            support.apply(panel, variant);
            panel.applyVariant();
            assertState(editor, source, caret, selectionStart, selectionEnd);
            if (variant == UiVariant.CRT) {
                assertEquals(editor.getForeground(), StyleConstants.getForeground(
                        attributes(editor, source.indexOf("int"))));
            }
            support.apply(panel, UiVariant.NORMAL);
            panel.applyVariant();
        }
        appModel.setVariant(UiVariant.NORMAL);
    }

    @Test
    @DisplayName("check button and inline errors visualize without a popup")
    void checkButtonAndInlineErrors() {
        String source = "section .text\nstart:\n    mov eax, missing\n";
        ProgramEditorModel model = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, source);
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), model);
        AtomicInteger checks = new AtomicInteger();
        panel.setCheckHandler(checks::incrementAndGet);

        button(panel, "Prüfen…").doClick();
        assertEquals(1, checks.get());

        JTextPane editor = editor(panel);
        panel.showBuildError(new ProgramBuildException(3, 1,
                "missing label", null));

        assertTrue(labels(panel).stream().anyMatch(label ->
                label.isVisible() && label.getText().contains("Zeile 3")));
        assertNotEquals(
                StyleConstants.getBackground(attributes(editor,
                        source.indexOf("section"))),
                StyleConstants.getBackground(attributes(editor,
                        source.indexOf("mov"))));

        panel.showBuildSuccess();

        assertTrue(labels(panel).stream().noneMatch(label ->
                label.isVisible() && label.getText().contains("Fehler in Zeile")));
        assertTrue(labels(panel).stream().anyMatch(label ->
                "Prüfung erfolgreich".equals(label.getText())));
    }

    @Test
    @DisplayName("unpositioned failures show neither line/column nor a line highlight")
    void unpositionedErrorHasNoPosition() {
        String source = "section .text\nstart:\n    nop\n";
        ProgramEditorModel model = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, source);
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), model);
        JTextPane editor = editor(panel);

        panel.showUnpositionedError("machine has no frame pool");

        assertTrue(labels(panel).stream().anyMatch(label ->
                label.isVisible() && label.getText()
                        .equals("Fehler: machine has no frame pool")),
                "the inline message names no line or column");
        assertTrue(labels(panel).stream().noneMatch(label ->
                label.isVisible() && label.getText().contains("Zeile")),
                "no positioned error text may appear");
        assertEquals(
                StyleConstants.getBackground(attributes(editor,
                        source.indexOf("section"))),
                StyleConstants.getBackground(attributes(editor,
                        source.indexOf("nop"))),
                "no source line may be highlighted");

        // Retexting (language change) keeps the unpositioned form.
        panel.applyTexts();
        assertTrue(labels(panel).stream().anyMatch(label ->
                label.isVisible() && label.getText()
                        .equals("Fehler: machine has no frame pool")));

        // A positioned error still shows its line and highlights it.
        panel.showBuildError(new ProgramBuildException(3, 1,
                "missing label", null));
        assertTrue(labels(panel).stream().anyMatch(label ->
                label.isVisible() && label.getText().contains("Zeile 3")));
        assertNotEquals(
                StyleConstants.getBackground(attributes(editor,
                        source.indexOf("section"))),
                StyleConstants.getBackground(attributes(editor,
                        source.indexOf("nop"))));

        // The exception form routes document-wide errors to the same display.
        panel.showBuildError(new ProgramBuildException(0, 0,
                "SysC only", null));
        assertTrue(labels(panel).stream().anyMatch(label ->
                label.isVisible() && label.getText().equals("Fehler: SysC only")));
        assertTrue(labels(panel).stream().noneMatch(label ->
                label.isVisible() && label.getText().contains("Zeile")));
    }

    @Test
    @DisplayName("module reset clears the installed note and any old error")
    void moduleResetClearsEditorFeedback() {
        ProgramEditorModel model = new ProgramEditorModel();
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), model);

        panel.showModuleInstalled();
        assertTrue(labels(panel).stream().anyMatch(label ->
                "Modul installiert".equals(label.getText())));

        panel.showModuleReset();

        assertTrue(labels(panel).stream().noneMatch(label ->
                "Modul installiert".equals(label.getText())),
                "reset must not leave the installed note in the editor");
        assertTrue(labels(panel).stream().anyMatch(label ->
                "Modul deaktiviert; Java-Standard wiederhergestellt"
                        .equals(label.getText())),
                "reset shows its own localized feedback");

        panel.showBuildError(new ProgramBuildException(2, 1,
                "old error", null));
        panel.showModuleReset();
        assertTrue(labels(panel).stream().noneMatch(label ->
                label.isVisible() && label.getText().contains("old error")),
                "reset must not leave an old error in the editor");
    }

    @Test
    @DisplayName("editor toolbar leaves document creation and opening to the project tree")
    void editorToolbarHasNoNewOrOpenButtons() {
        ProgramEditorModel model = new ProgramEditorModel();
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), model);

        assertTrue(SwingTestSupport.find(panel, JButton.class).stream()
                .noneMatch(button -> "Neu…".equals(button.getText())
                        || "Öffnen…".equals(button.getText())),
                "the editor toolbar must not duplicate project-tree actions");
        assertTrue(button(panel, "Prüfen…").isEnabled());
    }

    @Test
    @DisplayName("switching project documents preserves each document model")
    void switchesDocumentModels() throws Exception {
        ProgramEditorModel first = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "first");
        ProgramEditorModel second = new ProgramEditorModel(
                ProgramEditorModel.Language.SYSC, "second");
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), first);
        JTextPane editor = editor(panel);

        editor.getDocument().insertString(editor.getDocument().getLength(),
                " edited", null);
        panel.setModel(second);
        assertEquals("second", editor.getText());
        assertTrue(labels(panel).stream().anyMatch(label ->
                label.getText().contains("SysC")),
                "the status line shows the document language");

        editor.getDocument().insertString(editor.getDocument().getLength(),
                " edited", null);
        assertEquals("first edited", first.getSource());
        assertEquals("second edited", second.getSource());

        panel.setModel(first);
        assertEquals("first edited", editor.getText());
    }

    @Test
    @DisplayName("read-only system documents disable editing and checking")
    void readOnlyDocumentDisablesEditingAndChecking() {
        ProgramEditorModel editable = new ProgramEditorModel();
        ProgramEditorModel system = new ProgramEditorModel(
                ProgramEditorModel.Language.ASSEMBLER, "system information");
        ProgramEditorPanel panel = new ProgramEditorPanel(germanModel(), editable);

        panel.setModel(system, false);

        assertFalse(editor(panel).isEditable());
        assertFalse(button(panel, "Prüfen…").isEnabled());
        panel.setModel(editable, true);
        assertTrue(editor(panel).isEditable());
        assertTrue(button(panel, "Prüfen…").isEnabled());
    }

    private static AppModel germanModel() {
        return new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
    }

    private static JTextPane editor(ProgramEditorPanel panel) {
        return SwingTestSupport.find(panel, JTextPane.class).get(0);
    }

    private static JButton button(ProgramEditorPanel panel, String text) {
        return SwingTestSupport.find(panel, JButton.class).stream()
                .filter(candidate -> text.equals(candidate.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing button: " + text));
    }

    private static java.util.List<JLabel> labels(ProgramEditorPanel panel) {
        return SwingTestSupport.find(panel, JLabel.class);
    }

    private static AttributeSet attributes(JTextPane editor, int offset) {
        return editor.getStyledDocument().getCharacterElement(offset)
                .getAttributes();
    }

    private static void assertState(JTextPane editor, String source, int caret,
            int selectionStart, int selectionEnd) {
        assertEquals(source, editor.getText());
        assertEquals(caret, editor.getCaretPosition());
        assertEquals(selectionStart, editor.getSelectionStart());
        assertEquals(selectionEnd, editor.getSelectionEnd());
    }
}
