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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Structural checks for the bilingual modular documentation sources. */
class ManualDocumentationTest {

    private static final String[][] PAGE_PAIRS = {
            {"index.md", "index-en.md"},
            {"getting-started.md", "getting-started-en.md"},
            {"user-interface.md", "user-interface-en.md"},
            {"sysc-reference.md", "sysc-reference-en.md"}
    };
    private static final Pattern HEADING = Pattern.compile(
            "(?m)^(#{1,6})\\s+");
    private static final Pattern ANCHOR = Pattern.compile(
            "<a id=\"([^\"]+)\"></a>");
    private static final Pattern LINK = Pattern.compile(
            "\\[[^]]*\\]\\(([^)]+)\\)");
    private static final Pattern HTML_LINK = Pattern.compile(
            "href=\"([^\"]+)\"");
    private static final Pattern CODE_BLOCK = Pattern.compile(
            "(?ms)^```[^\\n]*\\n(.*?)^```\\s*$");

    @Test
    void modularPagesHaveParityAndValidLocalLinks() throws Exception {
        Path directory = manualDirectory();
        for (String[] pair : PAGE_PAIRS) {
            String german = Files.readString(directory.resolve(pair[0]));
            String english = Files.readString(directory.resolve(pair[1]));
            assertEquals(headingLevels(german), headingLevels(english),
                    pair[0] + " heading levels differ");
            assertEquals(anchors(german), anchors(english),
                    pair[0] + " anchors differ");
            assertLinksResolve(directory, pair[0], german);
            assertLinksResolve(directory, pair[1], english);
            assertExportedLinks(directory, pair[0]);
            assertExportedLinks(directory, pair[1]);
        }
    }

    @Test
    void gettingStartedCommandsAreCanonicalInBothLanguages() throws Exception {
        Path directory = manualDirectory();
        List<String> german = codeBlocks(Files.readString(
                directory.resolve("getting-started.md")));
        List<String> english = codeBlocks(Files.readString(
                directory.resolve("getting-started-en.md")));
        assertEquals(3, german.size(), "expected three canonical command blocks");
        assertEquals(german, english);
    }

    @Test
    void syscReferenceExamplesAreCanonicalInBothLanguages() throws Exception {
        Path directory = manualDirectory();
        List<String> german = codeBlocks(Files.readString(
                directory.resolve("sysc-reference.md")));
        List<String> english = codeBlocks(Files.readString(
                directory.resolve("sysc-reference-en.md")));
        assertEquals(23, german.size(), "expected all SysC example blocks");
        assertEquals(german, english);
    }

    @Test
    void exportedListItemsKeepContinuationLines() throws Exception {
        Path directory = manualDirectory();
        String german = Files.readString(directory.resolve("index.html"));
        String english = Files.readString(directory.resolve("index-en.html"));
        List<String> germanItems = List.of(
                "<li><a href=\"getting-started.html\">Erste Schritte</a>: "
                        + "Voraussetzungen, Build, Start und Beispielprüfung.</li>",
                "<li><a href=\"user-interface.html\">Benutzeroberfläche</a>: "
                        + "Menüs, Ausführungssteuerung, Ansichten, Status und Sitzungen.</li>",
                "<li><a href=\"sysc-reference.html\">SysC-Referenz</a>: Sprache, "
                        + "Datentypen, Structs, Zeiger, Funktionen, Kernel-Attribute, "
                        + "Codegenerierung und Unterschiede zu C.</li>");
        List<String> englishItems = List.of(
                "<li><a href=\"getting-started-en.html\">Getting started</a>: "
                        + "requirements, build, start, and example verification.</li>",
                "<li><a href=\"user-interface-en.html\">User interface</a>: "
                        + "menus, execution controls, views, status, and sessions.</li>",
                "<li><a href=\"sysc-reference-en.html\">SysC reference</a>: language, "
                        + "types, structs, pointers, functions, kernel attributes, "
                        + "code generation, and differences from C.</li>");
        for (String item : germanItems) {
            assertTrue(german.contains(item), item);
        }
        for (String item : englishItems) {
            assertTrue(english.contains(item), item);
        }
    }

    private static List<Integer> headingLevels(String source) {
        List<Integer> levels = new ArrayList<>();
        Matcher matcher = HEADING.matcher(source);
        while (matcher.find()) {
            levels.add(matcher.group(1).length());
        }
        return levels;
    }

    private static List<String> anchors(String source) {
        List<String> anchors = new ArrayList<>();
        Matcher matcher = ANCHOR.matcher(source);
        while (matcher.find()) {
            anchors.add(matcher.group(1));
        }
        return anchors;
    }

    private static List<String> codeBlocks(String source) {
        List<String> blocks = new ArrayList<>();
        Matcher matcher = CODE_BLOCK.matcher(source);
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }
        return blocks;
    }

    private static void assertLinksResolve(Path directory, String sourceName,
            String source) throws IOException {
        Matcher matcher = LINK.matcher(source);
        while (matcher.find()) {
            String target = matcher.group(1);
            if (target.startsWith("#") || target.contains("://")) {
                continue;
            }
            String path = target.split("#", 2)[0];
            Path linked = directory.resolve(path).normalize();
            assertTrue(Files.exists(linked),
                    sourceName + " links to missing " + target);
            String anchor = target.contains("#")
                    ? target.substring(target.indexOf('#') + 1) : "";
            if (!anchor.isEmpty()) {
                String linkedText = Files.readString(linked);
                assertTrue(linkedText.contains("id=\"" + anchor + "\"")
                                || linkedText.contains("name=\"" + anchor + "\""),
                        sourceName + " links to missing anchor " + target);
            }
        }
    }

    private static void assertExportedLinks(Path directory, String sourceName)
            throws IOException {
        String htmlName = sourceName.substring(0, sourceName.length() - 3)
                + ".html";
        String html = Files.readString(directory.resolve(htmlName));
        Matcher matcher = HTML_LINK.matcher(html);
        while (matcher.find()) {
            String target = matcher.group(1);
            String path = target.split("#", 2)[0];
            assertFalse(path.endsWith(".md") && !path.startsWith("../"),
                    htmlName + " retains local Markdown link " + target);
            if (!target.contains("://") && !path.isEmpty()
                    && !path.startsWith("../")) {
                Path linked = directory.resolve(path);
                assertTrue(Files.exists(linked),
                        htmlName + " links to missing " + target);
                if (target.contains("#")) {
                    String anchor = target.substring(target.indexOf('#') + 1);
                    String linkedText = Files.readString(linked);
                    assertTrue(linkedText.contains("id=\"" + anchor + "\"")
                                    || linkedText.contains("name=\"" + anchor + "\""),
                            htmlName + " links to missing anchor " + target);
                }
            }
        }
    }

    private static Path manualDirectory() throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            Path candidate = directory.resolve("docs/user-manual");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            directory = directory.getParent();
        }
        throw new NoSuchFileException("docs/user-manual");
    }
}
