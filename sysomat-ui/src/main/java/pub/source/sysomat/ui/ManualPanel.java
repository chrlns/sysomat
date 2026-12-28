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
import java.awt.Component;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JEditorPane;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;

/** A read-only HTML view of the packaged modular user manual. */
final class ManualPanel extends JPanel implements AutoCloseable {

    private static final long serialVersionUID = 1L;

    private final JEditorPane editorPane;
    private final JComboBox<String> pageSelector;
    private Messages messages;
    private Locale displayedLocale;
    private ManualSupport.Bundle bundle;
    private Path currentPage;
    private boolean updatingPageSelector;

    /**
     * Creates a read-only manual view with the initially selected language.
     *
     * @param messages messages for the initially selected language
     * @throws IOException if the manual resources cannot be prepared
     */
    ManualPanel(Messages messages) throws IOException {
        super(new BorderLayout());
        this.messages = messages;
        this.displayedLocale = messages.getLocale();
        this.bundle = ManualSupport.open(messages.getLocale());
        this.editorPane = new JEditorPane();
        this.editorPane.setEditable(false);
        this.editorPane.setContentType("text/html");
        configureHtmlStyle(this.editorPane);
        this.editorPane.addHyperlinkListener(this::followLink);
        this.pageSelector = new JComboBox<>(
                bundle.pageIds().toArray(String[]::new));
        this.pageSelector.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list,
                    Object value, int index, boolean selected, boolean focused) {
                super.getListCellRendererComponent(list, value, index, selected,
                        focused);
                if (value instanceof String id) {
                    setText(Messages.forLocale(displayedLocale).get(
                            "manual.page." + id));
                }
                return this;
            }
        });
        this.pageSelector.addActionListener(event -> selectPage());
        add(pageSelector, BorderLayout.NORTH);
        add(new JScrollPane(editorPane), BorderLayout.CENTER);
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
        pane.setBackground(Color.WHITE);
        pane.setForeground(new Color(0x17202A));
    }

    /**
     * Switches the displayed manual when the application language changes.
     * The current logical page is retained when it exists in the new language.
     *
     * @param updated current application messages
     * @throws IOException if the other language cannot be prepared
     */
    void setMessages(Messages updated) throws IOException {
        if (messages.getLocale().equals(updated.getLocale())) {
            messages = updated;
            pageSelector.repaint();
            return;
        }
        String pageId = bundle.pageId(currentPage);
        Locale targetLocale = updated.getLocale();
        ManualSupport.Bundle replacement = ManualSupport.open(targetLocale);
        Path target = pageId == null ? replacement.currentPage()
                : replacement.page(pageId, targetLocale);
        try {
            loadPage(replacement, target);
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
        displayedLocale = targetLocale;
        try {
            previous.close();
        } finally {
            updatePageSelector();
            editorPane.setCaretPosition(0);
        }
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
        Locale pageLocale = targetBundle.localeOf(page);
        if (pageLocale != null) {
            displayedLocale = pageLocale;
        }
        if (targetBundle == bundle) {
            updatePageSelector();
            editorPane.setCaretPosition(0);
        }
    }

    private void selectPage() {
        if (updatingPageSelector) {
            return;
        }
        Object selected = pageSelector.getSelectedItem();
        if (!(selected instanceof String id)) {
            return;
        }
        try {
            loadPage(bundle.page(id, displayedLocale));
        } catch (IOException | RuntimeException e) {
            showError(e);
        }
    }

    private void updatePageSelector() {
        String id = bundle.pageId(currentPage);
        updatingPageSelector = true;
        try {
            if (id != null && bundle.pageIds().contains(id)) {
                pageSelector.setSelectedItem(id);
            } else {
                pageSelector.setSelectedIndex(-1);
            }
        } finally {
            updatingPageSelector = false;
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
        try {
            loadPage(bundle.page(pageName));
            if (hash >= 0) {
                scrollToAnchor(target.substring(hash + 1));
            }
        } catch (IllegalArgumentException e) {
            showExternalNote();
        } catch (IOException e) {
            showError(e);
        }
    }

    private void showExternalNote() {
        JOptionPane.showMessageDialog(this,
                messages.get("manual.external.note"),
                messages.get("manual.title"),
                JOptionPane.INFORMATION_MESSAGE);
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

    private void showError(Exception error) {
        JOptionPane.showMessageDialog(this, String.valueOf(error.getMessage()),
                messages.get("manual.failed"), JOptionPane.ERROR_MESSAGE);
    }
}
