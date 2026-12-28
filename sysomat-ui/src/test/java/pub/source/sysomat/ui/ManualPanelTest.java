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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import javax.swing.JComboBox;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;
import javax.swing.event.HyperlinkListener;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;

import org.junit.jupiter.api.Test;

/** Headless tests for {@link ManualPanel}. */
class ManualPanelTest {

    @Test
    void panelIsReadOnlyAndSwitchesLanguage() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN))) {
            Path germanDirectory = panel.currentPage().getParent();
            assertFalse(panel.editorPane().isEditable());
            assertEquals("text/html", panel.editorPane().getContentType());
            assertEquals(1, panel.editorPane().getHyperlinkListeners().length);
            assertTrue(documentText(panel).contains("Inhaltsverzeichnis"));

            panel.setMessages(Messages.forLocale(Locale.ENGLISH));
            assertEquals(ManualSupport.ENGLISH_PAGE,
                    panel.currentPage().getFileName().toString());
            assertTrue(documentText(panel).contains("Table of contents"));
            assertTrue(Files.exists(panel.currentPage()));
            assertFalse(Files.exists(germanDirectory),
                    "old language directory was not removed");
        }
    }

    @Test
    void hyperlinkOpensTheOtherManual() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN))) {
            HyperlinkEvent event = new HyperlinkEvent(panel.editorPane(),
                    HyperlinkEvent.EventType.ACTIVATED, null,
                    ManualSupport.ENGLISH_PAGE);
            for (HyperlinkListener listener
                    : panel.editorPane().getHyperlinkListeners()) {
                listener.hyperlinkUpdate(event);
            }
            assertEquals(ManualSupport.ENGLISH_PAGE,
                    panel.currentPage().getFileName().toString());
            assertTrue(documentText(panel).contains("Table of contents"));
        }
    }

    @Test
    void hyperlinkNavigatesToIdAnchor() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN))) {
            int expected = anchorOffset(panel, "sec-overview");
            assertTrue(expected > 0, "test anchor is missing");
            HyperlinkEvent event = new HyperlinkEvent(panel.editorPane(),
                    HyperlinkEvent.EventType.ACTIVATED, null,
                    "#sec-overview");
            SwingUtilities.invokeAndWait(() -> {
                for (HyperlinkListener listener
                        : panel.editorPane().getHyperlinkListeners()) {
                    listener.hyperlinkUpdate(event);
                }
            });
            // Flush the queued anchor navigation on the event dispatch thread.
            SwingUtilities.invokeAndWait(() -> panel.editorPane()
                    .getDocument().getLength());
            assertEquals(expected, panel.editorPane().getCaretPosition());
        }
    }

    @Test
    void languageAndThemeChangesRetainViewState() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN), Theme.PHOSPHOR)) {
            int caret = Math.min(120, panel.editorPane().getDocument().getLength());
            assertTrue(caret > 0);
            panel.editorPane().setCaretPosition(caret);
            JScrollPane scroll = (JScrollPane) panel.getComponent(1);
            JScrollBar vertical = scroll.getVerticalScrollBar();
            vertical.setMaximum(1000);
            vertical.setVisibleAmount(100);
            vertical.setValue(250);
            assertEquals(RetroPalette.PHOSPHOR.surface(),
                    panel.editorPane().getBackground());
            assertEquals(RetroPalette.PHOSPHOR.ink(),
                    panel.editorPane().getForeground());

            panel.setMessages(Messages.forLocale(Locale.ENGLISH));
            SwingUtilities.invokeAndWait(() -> panel.editorPane()
                    .getDocument().getLength());
            assertEquals(caret, panel.editorPane().getCaretPosition());
            assertEquals(250, vertical.getValue());
            assertEquals(RetroPalette.PHOSPHOR.surface(),
                    panel.editorPane().getBackground());

            panel.setTheme(Theme.WORKBENCH);
            assertEquals(RetroPalette.WORKBENCH.surface(),
                    panel.editorPane().getBackground());
            assertEquals(RetroPalette.WORKBENCH.ink(),
                    panel.editorPane().getForeground());
            assertEquals(caret, panel.editorPane().getCaretPosition());
        }
    }

    @Test
    void pageSelectorNavigatesAndLanguageSwitchKeepsPage() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN))) {
            JComboBox<?> selector = (JComboBox<?>) panel.getComponent(0);
            selector.setSelectedItem("user-interface");
            assertEquals("user-interface.html",
                    panel.currentPage().getFileName().toString());

            panel.setMessages(Messages.forLocale(Locale.ENGLISH));
            assertEquals("user-interface-en.html",
                    panel.currentPage().getFileName().toString());
        }
    }

    @Test
    void syscReferencePageSurvivesLanguageSwitch() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN))) {
            JComboBox<?> selector = (JComboBox<?>) panel.getComponent(0);
            selector.setSelectedItem("sysc-reference");
            assertEquals("sysc-reference.html",
                    panel.currentPage().getFileName().toString());

            panel.setMessages(Messages.forLocale(Locale.ENGLISH));
            assertEquals("sysc-reference-en.html",
                    panel.currentPage().getFileName().toString());
            assertEquals("sysc-reference", selector.getSelectedItem());
        }
    }

    @Test
    void legacyPageSurvivesLanguageSwitch() throws Exception {
        try (ManualPanel panel = new ManualPanel(
                Messages.forLocale(Locale.GERMAN))) {
            JComboBox<?> selector = (JComboBox<?>) panel.getComponent(0);
            selector.setSelectedItem("legacy");
            assertEquals(ManualSupport.LEGACY_GERMAN_PAGE,
                    panel.currentPage().getFileName().toString());

            panel.setMessages(Messages.forLocale(Locale.ENGLISH));
            assertEquals(ManualSupport.LEGACY_ENGLISH_PAGE,
                    panel.currentPage().getFileName().toString());
            assertEquals("legacy", selector.getSelectedItem());
        }
    }

    private static int anchorOffset(ManualPanel panel, String anchor) {
        HTMLDocument document = (HTMLDocument) panel.editorPane()
                .getDocument();
        HTMLDocument.Iterator iterator = document.getIterator(HTML.Tag.A);
        while (iterator != null && iterator.isValid()) {
            AttributeSet attributes = iterator.getAttributes();
            if (anchor.equals(attributes.getAttribute(HTML.Attribute.ID))
                    || anchor.equals(attributes.getAttribute(
                            HTML.Attribute.NAME))) {
                return iterator.getStartOffset();
            }
            iterator.next();
        }
        return -1;
    }

    private static String documentText(ManualPanel panel)
            throws BadLocationException {
        return panel.editorPane().getDocument().getText(0,
                panel.editorPane().getDocument().getLength());
    }
}
