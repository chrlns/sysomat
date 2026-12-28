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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads the packaged user manuals and makes their embedded images available
 * to Swing's HTML editor kit. The editor kit does not implement the
 * {@code data:} URL protocol, so each PNG is written beside a rewritten HTML
 * copy in a temporary directory. Both languages and all exported pages are
 * prepared so that cross-page and cross-language links continue to work.
 */
final class ManualSupport {

    /** Start page of the modular German manual. */
    static final String GERMAN_PAGE = "index.html";
    /** Start page of the modular English manual. */
    static final String ENGLISH_PAGE = "index-en.html";
    /** Legacy complete German manual, retained during the migration. */
    static final String LEGACY_GERMAN_PAGE = "user-manual.html";
    /** Legacy complete English manual, retained during the migration. */
    static final String LEGACY_ENGLISH_PAGE = "user-manual-en.html";

    private static final String START_PAGE_ID = "index";
    private static final List<PageDefinition> PAGE_DEFINITIONS = List.of(
            new PageDefinition("index", GERMAN_PAGE, ENGLISH_PAGE, true),
            new PageDefinition("getting-started", "getting-started.html",
                    "getting-started-en.html", true),
            new PageDefinition("user-interface", "user-interface.html",
                    "user-interface-en.html", true),
            new PageDefinition("sysc-reference", "sysc-reference.html",
                    "sysc-reference-en.html", true),
            new PageDefinition("legacy", LEGACY_GERMAN_PAGE,
                    LEGACY_ENGLISH_PAGE, true));

    private static final Pattern EMBEDDED_PNG = Pattern.compile(
            "src=\"data:image/png;base64,([^\"]+)\"");
    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'
    };

    private ManualSupport() {
    }

    /**
     * Prepares all manual pages in a new temporary directory.
     *
     * @param locale preferred manual language
     * @return a closeable bundle containing both languages and all pages
     * @throws IOException if a resource or image cannot be read or written
     */
    static Bundle open(Locale locale) throws IOException {
        Path directory = Files.createTempDirectory("sysomat-manual-");
        try {
            Map<String, Path> pages = new LinkedHashMap<>();
            Map<String, Locale> locales = new LinkedHashMap<>();
            for (PageDefinition definition : PAGE_DEFINITIONS) {
                boolean legacy = definition.german.equals(LEGACY_GERMAN_PAGE);
                String germanPrefix = legacy ? "de" : "de-" + definition.id;
                String englishPrefix = legacy ? "en" : "en-" + definition.id;
                extract("/docs/" + definition.german, directory,
                        definition.german, germanPrefix, pages, locales,
                        Locale.GERMAN);
                extract("/docs/" + definition.english, directory,
                        definition.english, englishPrefix, pages, locales,
                        Locale.ENGLISH);
            }
            return new Bundle(directory, pages, locales, locale);
        } catch (IOException | RuntimeException e) {
            try {
                deleteRecursively(directory);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static void extract(String resource, Path directory,
            String pageName, String prefix, Map<String, Path> pages,
            Map<String, Locale> locales, Locale locale) throws IOException {
        String source = readResource(resource);
        Matcher matcher = EMBEDDED_PNG.matcher(source);
        StringBuffer rewritten = new StringBuffer();
        int imageNumber = 0;
        while (matcher.find()) {
            imageNumber++;
            byte[] image;
            try {
                image = Base64.getDecoder().decode(matcher.group(1));
            } catch (IllegalArgumentException e) {
                throw new IOException("Invalid embedded PNG in " + resource, e);
            }
            if (!hasPngSignature(image)) {
                throw new IOException("Invalid PNG signature in " + resource);
            }
            String fileName = prefix + "-image-" + imageNumber + ".png";
            Files.write(directory.resolve(fileName), image);
            matcher.appendReplacement(rewritten, Matcher.quoteReplacement(
                    "src=\"" + fileName + "\""));
        }
        matcher.appendTail(rewritten);
        Path page = directory.resolve(pageName);
        Files.write(page, rewritten.toString().getBytes(
                java.nio.charset.StandardCharsets.UTF_8));
        pages.put(pageName, page);
        locales.put(pageName, locale);
    }

    private static String readResource(String resource) throws IOException {
        try (InputStream input = ManualSupport.class
                .getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("Missing manual resource " + resource);
            }
            return new String(input.readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static boolean hasPngSignature(byte[] data) {
        if (data.length < PNG_SIGNATURE.length) {
            return false;
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (data[i] != PNG_SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file,
                    BasicFileAttributes attributes) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory,
                    IOException failure) throws IOException {
                if (failure != null) {
                    throw failure;
                }
                Files.deleteIfExists(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Describes one logical page and its two localized HTML files. */
    private static final class PageDefinition {
        private final String id;
        private final String german;
        private final String english;
        private final boolean selectable;

        private PageDefinition(String id, String german, String english,
                boolean selectable) {
            this.id = id;
            this.german = german;
            this.english = english;
            this.selectable = selectable;
        }
    }

    /** A temporary collection of HTML pages and their extracted images. */
    static final class Bundle implements AutoCloseable {
        private final Path directory;
        private final Map<String, Path> pages;
        private final Map<String, Locale> locales;
        private final Locale locale;

        private Bundle(Path directory, Map<String, Path> pages,
                Map<String, Locale> locales, Locale requestedLocale) {
            this.directory = directory;
            this.pages = Map.copyOf(pages);
            this.locales = Map.copyOf(locales);
            this.locale = Messages.normalize(requestedLocale);
        }

        /** @return the start page in the requested language */
        Path page(Locale requestedLocale) {
            return page(START_PAGE_ID, requestedLocale);
        }

        /** @return a page by its exported HTML file name */
        Path page(String fileName) {
            Path page = pages.get(fileName);
            if (page == null) {
                throw new IllegalArgumentException("Not a manual page: " + fileName);
            }
            return page;
        }

        /** @return one logical page in the requested language */
        Path page(String id, Locale requestedLocale) {
            for (PageDefinition definition : PAGE_DEFINITIONS) {
                if (definition.id.equals(id)) {
                    return page(Locale.GERMAN.equals(
                            Messages.normalize(requestedLocale))
                            ? definition.german : definition.english);
                }
            }
            throw new IllegalArgumentException("Not a manual page id: " + id);
        }

        /** @return selectable logical page IDs in navigation order */
        List<String> pageIds() {
            return PAGE_DEFINITIONS.stream().filter(definition -> definition.selectable)
                    .map(definition -> definition.id).toList();
        }

        /** @return the logical ID of a selectable page, or {@code null} */
        String pageId(Path page) {
            if (page == null || page.getFileName() == null) {
                return null;
            }
            String fileName = page.getFileName().toString();
            for (PageDefinition definition : PAGE_DEFINITIONS) {
                if (definition.selectable && (definition.german.equals(fileName)
                        || definition.english.equals(fileName))) {
                    return definition.id;
                }
            }
            return null;
        }

        /** @return the language of an extracted page */
        Locale localeOf(Path page) {
            return page == null || page.getFileName() == null ? null
                    : locales.get(page.getFileName().toString());
        }

        Path currentPage() {
            return page(locale);
        }

        Path directory() {
            return directory;
        }

        @Override
        public void close() throws IOException {
            deleteRecursively(directory);
        }
    }
}
