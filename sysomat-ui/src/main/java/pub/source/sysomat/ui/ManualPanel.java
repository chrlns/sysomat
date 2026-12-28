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
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import javax.swing.JEditorPane;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;

/** A read-only HTML view of the packaged user manual. */
final class ManualPanel extends JPanel implements AutoCloseable {

    private static final long serialVersionUID = 1L;

    private final JEditorPane editorPane;
    private final JScrollPane scrollPane;
    private Messages messages;
    private ManualSupport.Bundle bundle;
    private Path currentPage;
    private Theme theme;

    /**
     * Creates a read-only manual view with the initially selected language.
     *
     * @param messages messages for the initially selected language
     * @throws IOException if the manual resources cannot be prepared
     */
    ManualPanel(Messages messages) throws IOException {
        this(messages, Theme.WORKBENCH);
    }

    /**
     * Creates a read-only manual view with the initial language and theme.
     *
     * @param messages messages for the initially selected language
     * @param theme initial colour theme
     * @throws IOException if the manual resources cannot be prepared
     */
    ManualPanel(Messages messages, Theme theme) throws IOException {
        super(new BorderLayout());
        this.messages = messages;
        this.theme = theme == null ? Theme.WORKBENCH : theme;
        this.bundle = ManualSupport.open(messages.getLocale());
        this.editorPane = new JEditorPane();
        this.editorPane.setEditable(false);
        this.editorPane.setContentType("text/html");
        configureHtmlStyle(this.editorPane);
        this.editorPane.addHyperlinkListener(this::followLink);
        this.scrollPane = new JScrollPane(editorPane);
        add(scrollPane, BorderLayout.CENTER);
        applyThemeColors();
        try {
            loadPage(bundle.currentPage());
        } catch (IOException | RuntimeException e) {
            try {
                bundle.close();
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static void configureHtmlStyle(JEditorPane pane) {
        HTMLEditorKit kit = (HTMLEditorKit) pane.getEditorKit();
        StyleSheet styles = kit.getStyleSheet();
        styles.addRule("body { font-family: SansSerif; font-size: 14pt; }");
        styles.addRule("h1 { font-size: 24pt; }");
        styles.addRule("h2 { font-size: 18pt; }");
        styles.addRule("h3 { font-size: 15pt; }");
        styles.addRule("pre { font-family: Monospaced; font-size: 12pt; }");
    }

    /** Applies the current palette without replacing the HTML document. */
    private void applyThemeColors() {
        RetroPalette palette = RetroPalette.forTheme(theme);
        editorPane.setBackground(palette.surface());
        editorPane.setForeground(palette.ink());
        setBackground(palette.panel());
        scrollPane.getViewport().setBackground(palette.surface());
        HTMLEditorKit kit = (HTMLEditorKit) editorPane.getEditorKit();
        StyleSheet styles = kit.getStyleSheet();
        styles.addRule("body { background-color: " + hex(palette.surface())
                + "; color: " + hex(palette.ink()) + "; }");
        styles.addRule("a { color: " + hex(palette.accent()) + "; }");
        editorPane.repaint();
    }

    private static String hex(java.awt.Color color) {
        return String.format(Locale.ROOT, "#%06X", color.getRGB() & 0xFFFFFF);
    }

    /** Changes the manual colours while retaining its document and view. */
    void setTheme(Theme updated) {
        theme = updated == null ? Theme.WORKBENCH : updated;
        applyThemeColors();
    }

    /**
     * Switches the displayed manual when the application language changes.
     *
     * @param updated current application messages
     * @throws IOException if the other language cannot be prepared
     */
    void setMessages(Messages updated) throws IOException {
        if (messages.getLocale().equals(updated.getLocale())) {
            messages = updated;
            return;
        }
        int caret = editorPane.getCaretPosition();
        int vertical = scrollPane.getVerticalScrollBar().getValue();
        int horizontal = scrollPane.getHorizontalScrollBar().getValue();
        ManualSupport.Bundle replacement = ManualSupport.open(
                updated.getLocale());
        try {
            loadPage(replacement, replacement.currentPage());
        } catch (IOException | RuntimeException e) {
            try {
                replacement.close();
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
        ManualSupport.Bundle previous = bundle;
        bundle = replacement;
        messages = updated;
        previous.close();
        restoreViewState(caret, vertical, horizontal, replacement,
                replacement.currentPage());
    }

    /** Restores the view after the replacement HTML document is laid out. */
    private void restoreViewState(int caret, int vertical, int horizontal,
            ManualSupport.Bundle expectedBundle, Path expectedPage) {
        int maximum = editorPane.getDocument().getLength();
        editorPane.setCaretPosition(Math.max(0, Math.min(caret, maximum)));
        SwingUtilities.invokeLater(() -> {
            if (bundle != expectedBundle || !expectedPage.equals(currentPage)) {
                return;
            }
            setScrollValue(scrollPane.getVerticalScrollBar(), vertical);
            setScrollValue(scrollPane.getHorizontalScrollBar(), horizontal);
        });
    }

    private static void setScrollValue(JScrollBar bar, int value) {
        int maximum = Math.max(0, bar.getMaximum() - bar.getVisibleAmount());
        bar.setValue(Math.max(0, Math.min(value, maximum)));
    }

    /** Releases the temporary files held by this panel. */
    @Override
    public void close() throws IOException {
        bundle.close();
    }

    JEditorPane editorPane() {
        return editorPane;
    }

    Path currentPage() {
        return currentPage;
    }

    private void loadPage(Path page) throws IOException {
        loadPage(bundle, page);
    }

    private void loadPage(ManualSupport.Bundle targetBundle, Path page)
            throws IOException {
        editorPane.setText(Files.readString(page, StandardCharsets.UTF_8));
        if (editorPane.getDocument() instanceof HTMLDocument) {
            ((HTMLDocument) editorPane.getDocument()).setBase(
                    page.toUri().toURL());
        }
        currentPage = page;
        if (targetBundle == bundle) {
            editorPane.setCaretPosition(0);
        }
    }

    private void followLink(HyperlinkEvent event) {
        if (event.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
            return;
        }
        String target = event.getDescription();
        if (target == null || target.isEmpty()) {
            return;
        }
        if (target.startsWith("#")) {
            scrollToAnchor(target.substring(1));
            return;
        }
        int hash = target.indexOf('#');
        String pageName = hash < 0 ? target : target.substring(0, hash);
        int slash = Math.max(pageName.lastIndexOf('/'),
                pageName.lastIndexOf('\\'));
        if (slash >= 0) {
            pageName = pageName.substring(slash + 1);
        }
        if (ManualSupport.GERMAN_PAGE.equals(pageName)
                || ManualSupport.ENGLISH_PAGE.equals(pageName)) {
            try {
                loadPage(bundle.page(pageName));
                if (hash >= 0) {
                    scrollToAnchor(target.substring(hash + 1));
                }
            } catch (IOException e) {
                showError(e);
            }
            return;
        }
        DialogSupport.showMessageDialog(this,
                messages.get("manual.external.note"),
                messages.get("manual.title"),
                JOptionPane.INFORMATION_MESSAGE, messages);
    }

    private void scrollToAnchor(String anchor) {
        SwingUtilities.invokeLater(() -> {
            if (!(editorPane.getDocument() instanceof HTMLDocument document)) {
                return;
            }
            HTMLDocument.Iterator iterator = document.getIterator(HTML.Tag.A);
            while (iterator != null && iterator.isValid()) {
                AttributeSet attributes = iterator.getAttributes();
                if (anchor.equals(attributes.getAttribute(HTML.Attribute.ID))
                        || anchor.equals(attributes.getAttribute(
                                HTML.Attribute.NAME))) {
                    int offset = iterator.getStartOffset();
                    editorPane.setCaretPosition(offset);
                    revealCaret(offset);
                    return;
                }
                iterator.next();
            }
        });
    }

    private void revealCaret(int offset) {
        try {
            Rectangle2D bounds = editorPane.modelToView2D(offset);
            if (bounds != null) {
                editorPane.scrollRectToVisible(bounds.getBounds());
            }
        } catch (BadLocationException e) {
            // The document may have been replaced before this queued navigation.
            return;
        }
    }

    private void showError(IOException error) {
        DialogSupport.showMessageDialog(this,
                ExceptionMessages.describe(error, messages),
                messages.get("manual.failed"), JOptionPane.ERROR_MESSAGE,
                messages);
    }
}
