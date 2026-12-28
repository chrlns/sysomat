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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** Tests for {@link ManualSupport}. */
class ManualSupportTest {

    @Test
    void preparesBothLanguagesAndExtractsEveryImage() throws Exception {
        Path directory;
        try (ManualSupport.Bundle bundle = ManualSupport.open(Locale.GERMAN)) {
            directory = bundle.directory();
            Path german = bundle.page(Locale.GERMAN);
            Path english = bundle.page(Locale.ENGLISH);
            assertEquals(german, bundle.currentPage());
            assertEquals(english, bundle.page(ManualSupport.ENGLISH_PAGE));
            assertManual(bundle.page(ManualSupport.LEGACY_GERMAN_PAGE), "de");
            assertManual(bundle.page(ManualSupport.LEGACY_ENGLISH_PAGE), "en");
            assertTrue(Files.readString(german).contains("Inhaltsverzeichnis"));
            assertTrue(Files.readString(english).contains("Table of contents"));
            try (Stream<Path> files = Files.list(directory)) {
                assertEquals(18, files.count(),
                        "ten HTML pages and eight legacy PNG images expected");
            }
            assertThrows(IllegalArgumentException.class,
                    () -> bundle.page("../outside.html"));
        }
        assertFalse(Files.exists(directory), "temporary files were not removed");
    }

    @Test
    void logicalPagesRetainTheirIdsAcrossLanguages() throws Exception {
        try (ManualSupport.Bundle bundle = ManualSupport.open(Locale.GERMAN)) {
            assertEquals(List.of("index", "getting-started", "user-interface",
                    "sysc-reference", "legacy"), bundle.pageIds());
            Path english = bundle.page("getting-started", Locale.ENGLISH);
            assertEquals("getting-started-en.html",
                    english.getFileName().toString());
            assertEquals("getting-started", bundle.pageId(english));
            assertEquals(Locale.ENGLISH, bundle.localeOf(english));
            assertEquals(bundle.page("getting-started-en.html"), english);
            Path sysc = bundle.page("sysc-reference", Locale.ENGLISH);
            assertEquals("sysc-reference-en.html",
                    sysc.getFileName().toString());
            assertEquals("sysc-reference", bundle.pageId(sysc));
            Path legacy = bundle.page("legacy", Locale.ENGLISH);
            assertEquals(ManualSupport.LEGACY_ENGLISH_PAGE,
                    legacy.getFileName().toString());
            assertEquals("legacy", bundle.pageId(legacy));
        }
    }

    @Test
    void englishIsSelectedForEnglishLocale() throws Exception {
        try (ManualSupport.Bundle bundle = ManualSupport.open(Locale.ENGLISH)) {
            assertEquals(ManualSupport.ENGLISH_PAGE,
                    bundle.currentPage().getFileName().toString());
        }
    }

    private static void assertManual(Path page, String prefix)
            throws Exception {
        assertTrue(Files.isRegularFile(page));
        String html = Files.readString(page);
        assertFalse(html.contains("data:image/png;base64,"));
        assertTrue(html.contains("<a id=\"sec-installation\"></a>"));
        for (int i = 1; i <= 4; i++) {
            Path image = page.getParent().resolve(
                    prefix + "-image-" + i + ".png");
            byte[] data = Files.readAllBytes(image);
            assertTrue(data.length > 8);
            assertEquals((byte) 0x89, data[0]);
            assertEquals('P', data[1]);
            assertEquals('N', data[2]);
            assertEquals('G', data[3]);
            assertTrue(html.contains("src=\"" + image.getFileName() + "\""));
        }
    }
}
