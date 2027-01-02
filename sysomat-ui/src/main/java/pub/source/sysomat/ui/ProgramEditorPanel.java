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

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/**
 * Swing editor of GUI phase 2. It edits source text only: assembling,
 * compiling, loading a program into the machine and executing it belong
 * to GUI phase 3. The document is never replaced for a language, theme or
 * change, so caret, selection and undo history remain intact.
 */
public final class ProgramEditorPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 13);

    /** Application model supplying messages and the colour theme. */
    private final AppModel appModel;
    /** Headless source-language and source-text model of the selected document. */
    private ProgramEditorModel editorModel;
    /** Whether the selected document is read-only system information. */
    private boolean readOnly;
    /** Editable source document with syntax attributes. */
    private final JTextPane editor = new JTextPane();
    /** Line-number gutter synchronized with the editor. */
    private LineNumberGutter gutter;
    /** Button for checking source correctness without loading a machine. */
    private final JButton checkButton = new JButton();
    /** Button installing the selected module (GUI-5/GUI-6a/GUI-6b). */
    private final JButton installButton = new JButton();
    /** Button removing the installed module (GUI-5/GUI-6a/GUI-6b). */
    private final JButton resetButton = new JButton();
    /** Small status line below the document. */
    private final JLabel statusLabel = new JLabel();
    /** Inline build/check error message below the status line. */
    private final JLabel messageLabel = new JLabel();
    /** One-based error line; zero when no error is displayed or the
     *  displayed error has no source position. */
    private int errorLine;
    /** One-based error column shown in the inline message. */
    private int errorColumn;
    /** Error detail, {@code null} when no error is displayed. */
    private String errorDetail;
    /** Callback for the explicit check action. */
    private Runnable checkHandler = () -> { };
    /** Callback installing the module of this document. */
    private Runnable installHandler = () -> { };
    /** Callback removing the installed module. */
    private Runnable resetHandler = () -> { };
    /** Whether the module buttons are shown (GUI-5/GUI-6a/GUI-6b). */
    private boolean moduleActionsVisible;
    /** Whether reset applies to the installed document's module. */
    private boolean resetEnabled = true;
    /** Whether Assembler trap-handler modules may be installed. */
    private boolean assemblerModuleAllowed;
    /** Guards document/combo events while the panel applies a new state. */
    private boolean adjusting;
    /** Coalesces highlight requests emitted during document notifications. */
    private boolean highlightPending;

    /**
     * Creates the source editor.
     *
     * @param appModel supplies messages and colour theme, not {@code null}
     * @param editorModel supplies source language and text, not {@code null}
     */
    public ProgramEditorPanel(AppModel appModel,
            ProgramEditorModel editorModel) {
        if (appModel == null || editorModel == null) {
            throw new IllegalArgumentException("models must not be null");
        }
        this.appModel = appModel;
        this.editorModel = editorModel;
        setLayout(new BorderLayout(6, 6));
        buildContent();
        replaceDocument(editorModel.getSource());
        applyTexts();
    }

    /**
     * Sets the callback for the explicit source-check button.
     *
     * @param handler action to run, not {@code null}
     */
    void setCheckHandler(Runnable handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        checkHandler = handler;
    }

    /**
     * Sets the callbacks of the module buttons. The install action
     * builds the document and loads the module into the running machine;
     * the reset action restores the Java default component.
     *
     * @param installHandler install action, not {@code null}
     * @param resetHandler   reset action, not {@code null}
     */
    void setModuleHandlers(Runnable installHandler, Runnable resetHandler) {
        if (installHandler == null || resetHandler == null) {
            throw new IllegalArgumentException("handlers must not be null");
        }
        this.installHandler = installHandler;
        this.resetHandler = resetHandler;
    }

    /**
     * Shows or hides the module buttons for the selected project
     * document. The one-argument form keeps SysC-only module kinds.
     *
     * @param visible whether the buttons are shown
     */
    void setModuleActionsVisible(boolean visible) {
        setModuleActionsVisible(visible, false);
    }

    /**
     * Shows or hides the module buttons and optionally allows Assembler
     * trap-handler modules in addition to SysC modules.
     *
     * @param visible whether the buttons are shown
     * @param assemblerAllowed whether Assembler modules are accepted
     */
    void setModuleActionsVisible(boolean visible, boolean assemblerAllowed) {
        moduleActionsVisible = visible;
        resetEnabled = visible;
        assemblerModuleAllowed = assemblerAllowed;
        installButton.setVisible(visible);
        resetButton.setVisible(visible);
        updateModuleButtons();
    }

    /** Enables reset only for the document that owns the active module. */
    void setModuleResetEnabled(boolean enabled) {
        resetEnabled = enabled;
        updateModuleButtons();
    }

    /**
     * Enables the install button only for an editable module document
     * in a supported language. Reset is additionally tied to the document
     * that owns the active module, never to an arbitrary document of the
     * same component kind.
     */
    private void updateModuleButtons() {
        installButton.setEnabled(moduleActionsVisible && !readOnly
                && (assemblerModuleAllowed || editorModel.getLanguage()
                        == ProgramEditorModel.Language.SYSC));
        resetButton.setEnabled(moduleActionsVisible && resetEnabled);
        installButton.setToolTipText(messages().get(
                installButton.isEnabled()
                        ? "editor.module.install.tip"
                        : "editor.module.install.disabled"));
        resetButton.setToolTipText(messages().get("editor.module.reset.tip"));
    }

    /**
     * Shows another project document. The previous document keeps its model,
     * so edits made in different documents are not lost during a switch.
     *
     * @param model selected document model, not {@code null}
     */
    void setModel(ProgramEditorModel model) {
        setModel(model, true);
    }

    /**
     * Shows another project document and selects its editability.
     *
     * @param model selected document model, not {@code null}
     * @param editable whether the document may be changed
     */
    void setModel(ProgramEditorModel model, boolean editable) {
        if (model == null) {
            throw new IllegalArgumentException("model must not be null");
        }
        if (editorModel == model && readOnly == !editable) {
            return;
        }
        editorModel = model;
        readOnly = !editable;
        editor.setEditable(editable);
        replaceDocument(model.getSource());
        applyTexts();
    }

    /** Reloads a read-only system document after its information changes. */
    void refreshReadOnlyModel() {
        if (readOnly) {
            replaceDocument(editorModel.getSource());
            applyTexts();
        }
    }

    /** Re-reads all visible strings without replacing the source document. */
    public void applyTexts() {
        if (editor.getAccessibleContext() != null) {
            editor.getAccessibleContext().setAccessibleName(
                    messages().get("access.editor"));
        }
        checkButton.setText(messages().get("editor.check"));
        installButton.setText(messages().get("editor.module.install"));
        resetButton.setText(messages().get("editor.module.reset"));
        checkButton.setEnabled(!readOnly);
        updateModuleButtons();
        if (errorDetail != null) {
            messageLabel.setText(errorLine > 0
                    ? messages().get("editor.error", errorLine, errorColumn,
                            errorDetail)
                    : messages().get("editor.error.unpositioned",
                            errorDetail));
            messageLabel.setForeground(errorColor());
        }
        highlight();
        updateStatus();
    }

    /**
     * Reapplies syntax colours after a theme change. The document, caret
     * and selection are deliberately left untouched.
     */
    public void applyTheme() {
        if (errorDetail != null) {
            messageLabel.setForeground(errorColor());
        }
        if (gutter != null) {
            gutter.setBackground(editor.getBackground());
            gutter.setForeground(editor.getForeground());
            gutter.repaint();
        }
        highlight();
    }

    /** Shows a successful source check without changing the machine. */
    void showBuildSuccess() {
        clearBuildError();
        statusLabel.setText(messages().get("editor.check.success"));
    }

    /** Shows the GUI-5 status line after a successful module install. */
    void showModuleInstalled() {
        clearBuildError();
        statusLabel.setText(messages().get("editor.module.installed"));
    }

    /**
     * Shows the editor feedback after a module reset (GUI-5/GUI-6a/GUI-6b):
     * a previous "Module installed" note or an old error must not survive
     * the reset, so the error is cleared and the status line reports the
     * restored Java default component.
     */
    void showModuleReset() {
        clearBuildError();
        statusLabel.setText(messages().get("editor.module.reset.done"));
    }

    /**
     * Shows a build error directly in the editor. Non-positive coordinates
     * denote a document-wide failure and must not invent a source position.
     */
    void showBuildError(ProgramBuildException error) {
        String detail = ExceptionMessages.buildDetail(error, messages());
        if (error.getLine() <= 0 || error.getColumn() <= 0) {
            showUnpositionedError(detail);
        } else {
            showBuildError(error.getLine(), error.getColumn(), detail);
        }
    }

    /** Shows an arbitrary build error directly in the editor. */
    void showBuildError(int line, int column, String detail) {
        errorLine = Math.max(1, line);
        errorColumn = Math.max(1, column);
        errorDetail = detail == null ? "" : detail;
        messageLabel.setText(messages().get("editor.error", errorLine,
                errorColumn, errorDetail));
        messageLabel.setForeground(errorColor());
        messageLabel.setVisible(true);
        statusLabel.setText(messages().get("editor.check.failed"));
        highlight();
    }

    /**
     * Shows a failure that has no source position (for example a machine
     * or install failure) directly in the editor. Unlike {@link
     * #showBuildError(int, int, String)} this form claims no line or
     * column and highlights no source line, so a non-positioned failure
     * is never displayed as "line 1, column 1".
     *
     * @param detail the failure detail, may be {@code null}
     */
    void showUnpositionedError(String detail) {
        errorLine = 0;
        errorColumn = 0;
        errorDetail = detail == null ? "" : detail;
        messageLabel.setText(messages().get("editor.error.unpositioned",
                errorDetail));
        messageLabel.setForeground(errorColor());
        messageLabel.setVisible(true);
        statusLabel.setText(messages().get("editor.check.failed"));
        highlight();
    }

    /** Clears the inline error and its source-line highlight. */
    void clearBuildError() {
        resetError();
        highlight();
    }

    private void buildContent() {
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        actions.add(checkButton);
        actions.add(installButton);
        actions.add(resetButton);
        add(actions, BorderLayout.NORTH);

        editor.setFont(MONO);
        editor.setEditable(true);
        // Issue #99: line-number gutter synchronized with editor scroll.
        gutter = new LineNumberGutter(editor, MONO);
        gutter.setBackground(editor.getBackground());
        gutter.setForeground(editor.getForeground());
        JScrollPane scroll = new JScrollPane(editor);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setRowHeaderView(gutter);
        // Keep gutter width in sync with line count changes.
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                gutter.updateWidth();
            }
            @Override
            public void removeUpdate(DocumentEvent e) {
                gutter.updateWidth();
            }
            @Override
            public void changedUpdate(DocumentEvent e) {
                // Attribute-only changes do not affect line count.
            }
        });
        add(scroll, BorderLayout.CENTER);
        statusLabel.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        messageLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
        messageLabel.setVisible(false);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(statusLabel, BorderLayout.NORTH);
        bottom.add(messageLabel, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);

        checkButton.addActionListener(event -> checkHandler.run());
        installButton.addActionListener(event -> installHandler.run());
        resetButton.addActionListener(event -> resetHandler.run());
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                sourceChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                sourceChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                // Attribute-only changes are produced by highlight() itself.
            }
        });
    }

    private void sourceChanged() {
        if (readOnly || adjusting) {
            return;
        }
        resetError();
        editorModel.setSource(editor.getText());
        updateStatus();
        if (!highlightPending) {
            highlightPending = true;
            SwingUtilities.invokeLater(() -> {
                highlightPending = false;
                highlight();
            });
        }
    }

    private void replaceDocument(String source) {
        resetError();
        boolean previous = adjusting;
        adjusting = true;
        try {
            editor.setText(source);
            editor.setCaretPosition(0);
            if (gutter != null) {
                gutter.updateWidth();
            }
        } finally {
            adjusting = previous;
        }
    }

    private void highlight() {
        StyledDocument document = editor.getStyledDocument();
        int length = document.getLength();
        SimpleAttributeSet base = new SimpleAttributeSet();
        StyleConstants.setFontFamily(base, editor.getFont().getFamily());
        StyleConstants.setFontSize(base, editor.getFont().getSize());
        StyleConstants.setForeground(base, editor.getForeground());
        StyleConstants.setBackground(base, editor.getBackground());
        document.setCharacterAttributes(0, length, base, true);
        if (readOnly) {
            return;
        }
        List<SyntaxHighlighter.Token> tokens = SyntaxHighlighter.highlight(
                editor.getText(), editorModel.getLanguage());
        for (SyntaxHighlighter.Token token : tokens) {
            if (token.getEnd() > length) {
                continue;
            }
            SimpleAttributeSet style = new SimpleAttributeSet();
            StyleConstants.setForeground(style, colorFor(token.getKind()));
            StyleConstants.setBold(style, token.getKind()
                    == SyntaxHighlighter.Kind.KEYWORD
                    || token.getKind() == SyntaxHighlighter.Kind.DIRECTIVE
                    || token.getKind() == SyntaxHighlighter.Kind.LABEL);
            StyleConstants.setItalic(style,
                    token.getKind() == SyntaxHighlighter.Kind.COMMENT);
            document.setCharacterAttributes(token.getStart(),
                    token.getEnd() - token.getStart(), style, false);
        }
        if (errorLine > 0) {
            int[] range = lineRange(editor.getText(), errorLine);
            if (range != null && range[1] > range[0]) {
                SimpleAttributeSet errorStyle = new SimpleAttributeSet();
                StyleConstants.setBackground(errorStyle, errorBackground());
                document.setCharacterAttributes(range[0], range[1] - range[0],
                        errorStyle, false);
            }
        }
    }

    private void resetError() {
        errorLine = 0;
        errorColumn = 0;
        errorDetail = null;
        messageLabel.setVisible(false);
    }

    private Color errorColor() {
        return isDark(editor.getBackground())
                ? new Color(0xFF, 0x90, 0x90) : new Color(0xA0, 0x20, 0x20);
    }

    private Color errorBackground() {
        return isDark(editor.getBackground())
                ? new Color(0x50, 0x20, 0x20) : new Color(0xFF, 0xE0, 0xE0);
    }

    private static int[] lineRange(String text, int line) {
        int currentLine = 1;
        int lineStart = 0;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) != '\n') {
                continue;
            }
            if (currentLine == line) {
                return new int[] {lineStart, index};
            }
            currentLine++;
            lineStart = index + 1;
        }
        return new int[] {lineStart, text.length()};
    }

    private Color colorFor(SyntaxHighlighter.Kind kind) {
        boolean dark = isDark(editor.getBackground());
        return switch (kind) {
            case KEYWORD -> dark ? new Color(0x80, 0xC0, 0xFF)
                    : new Color(0x00, 0x50, 0xA0);
            case DIRECTIVE -> dark ? new Color(0xFF, 0xC0, 0x70)
                    : new Color(0x90, 0x50, 0x00);
            case REGISTER -> dark ? new Color(0x80, 0xFF, 0xC0)
                    : new Color(0x00, 0x70, 0x60);
            case LABEL -> dark ? new Color(0xE0, 0xA0, 0xFF)
                    : new Color(0x70, 0x30, 0x90);
            case NUMBER -> dark ? new Color(0xFF, 0xA0, 0xA0)
                    : new Color(0xA0, 0x20, 0x20);
            case STRING -> dark ? new Color(0xC0, 0xE0, 0x80)
                    : new Color(0x40, 0x70, 0x20);
            case COMMENT -> isDark(editor.getBackground())
                    ? new Color(0x90, 0xA0, 0x90) : new Color(0x60, 0x70, 0x60);
            case OPERATOR -> editor.getForeground();
        };
    }

    private static boolean isDark(Color color) {
        return (color.getRed() * 299 + color.getGreen() * 587
                + color.getBlue() * 114) / 1000 < 128;
    }

    private void updateStatus() {
        if (readOnly) {
            statusLabel.setText(messages().get("editor.readOnly"));
            return;
        }
        String language = messages().get(editorModel.getLanguage()
                == ProgramEditorModel.Language.SYSC
                ? "editor.language.sysc" : "editor.language.assembler");
        statusLabel.setText(messages().get("editor.status", language,
                editor.getText().length()));
    }

    private Messages messages() {
        return appModel.getMessages();
    }
}
