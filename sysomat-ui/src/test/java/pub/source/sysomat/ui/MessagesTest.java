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

import java.util.Locale;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.cpu.CpuModel;

/**
 * Tests for {@link Messages}: the two bundles must expose the same
 * keys, the texts must resolve (including the German umlauts, which
 * proves the UTF-8 encoding end to end) and unsupported locales must
 * normalise to one of the two supported languages.
 */
class MessagesTest {

    @Test
    @DisplayName("German and English bundles expose the same keys")
    void bundlesHaveIdenticalKeySets() {
        ResourceBundle de =
                ResourceBundle.getBundle("i18n.messages", Locale.GERMAN);
        ResourceBundle en =
                ResourceBundle.getBundle("i18n.messages", Locale.ENGLISH);
        Set<String> deKeys = new TreeSet<>(de.keySet());
        Set<String> enKeys = new TreeSet<>(en.keySet());
        assertEquals(deKeys, enKeys, "bundle key sets differ");
        assertFalse(deKeys.isEmpty(), "bundle is empty");
    }

    @Test
    @DisplayName("German text resolves with correct umlauts")
    void germanUmlautsResolve() {
        Messages de = Messages.forLocale(Locale.GERMAN);
        assertEquals("\u00dcber", de.get("help.about"));
        assertEquals("Nutzerhandbuch", de.get("help.manual"));
        assertEquals("Sprache", de.get("view.language"));
        assertEquals("Phosphor", de.get("view.theme.phosphor"));
        assertTrue(de.get("help.about.text").contains("f\u00fcr"),
                "umlaut missing in about text");
    }

    @Test
    @DisplayName("English text resolves")
    void englishTextResolves() {
        Messages en = Messages.forLocale(Locale.ENGLISH);
        assertEquals("About", en.get("help.about"));
        assertEquals("User manual", en.get("help.manual"));
        assertEquals("Language", en.get("view.language"));
        assertEquals("Theme", en.get("view.theme"));
        assertEquals("Sys-O-Mat", en.get("app.title"));
    }

    @Test
    @DisplayName("the CPU title uses the central model name")
    void cpuTitleUsesCentralModelName() {
        Messages en = Messages.forLocale(Locale.ENGLISH);
        assertEquals("CPU · Teneon T386-SX", en.get(
                "overview.hardware.cpu.title", CpuModel.CPU_MODEL));
    }

    @Test
    @DisplayName("any locale normalises to German or English")
    void normalizePicksSupportedLanguage() {
        assertEquals(Locale.GERMAN, Messages.normalize(Locale.GERMAN));
        assertEquals(Locale.GERMAN,
                Messages.normalize(Locale.forLanguageTag("de-AT")));
        assertEquals(Locale.ENGLISH, Messages.normalize(Locale.ENGLISH));
        assertEquals(Locale.ENGLISH,
                Messages.normalize(Locale.forLanguageTag("en-US")));
        assertEquals(Locale.ENGLISH,
                Messages.normalize(Locale.forLanguageTag("fr-FR")));
        assertEquals(Locale.ENGLISH, Messages.normalize(null));
    }

    @Test
    @DisplayName("forLocale returns the normalised locale")
    void forLocaleNormalises() {
        assertEquals(Locale.GERMAN,
                Messages.forLocale(Locale.forLanguageTag("de-DE")).getLocale());
        assertEquals(Locale.ENGLISH,
                Messages.forLocale(Locale.forLanguageTag("xx")).getLocale());
    }

    @Test
    @DisplayName("argument substitution formats {0}")
    void messageFormatSubstitutes() {
        Messages en = Messages.forLocale(Locale.ENGLISH);
        assertEquals("Session saved: run.sysomat",
                en.get("status.saved", "run.sysomat"));
    }

    @Test
    @DisplayName("argument substitution uses the interface locale, not the JVM default")
    void messageFormatUsesInterfaceLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMAN);
            Messages english = Messages.forLocale(Locale.ENGLISH);
            assertEquals("1,000 MiB", english.get(
                    "overview.hardware.memory.capacity", 1000));

            Locale.setDefault(Locale.ENGLISH);
            Messages german = Messages.forLocale(Locale.GERMAN);
            assertEquals("1.000 MiB", german.get(
                    "overview.hardware.memory.capacity", 1000));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    @DisplayName("decimal formatting uses the interface locale")
    void decimalFormattingUsesInterfaceLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ENGLISH);
            Messages german = Messages.forLocale(Locale.GERMAN);
            assertEquals("1234,5", german.formatDecimal(1234.5, 1));
            assertEquals("0,0005", german.formatDecimal(0.0005, 4));

            Locale.setDefault(Locale.GERMAN);
            Messages english = Messages.forLocale(Locale.ENGLISH);
            assertEquals("1234.5", english.formatDecimal(1234.5, 1));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    @DisplayName("hasKey reflects bundle content")
    void hasKeyWorks() {
        Messages en = Messages.forLocale(Locale.ENGLISH);
        assertTrue(en.hasKey("app.title"));
        assertFalse(en.hasKey("no.such.key"));
    }
}