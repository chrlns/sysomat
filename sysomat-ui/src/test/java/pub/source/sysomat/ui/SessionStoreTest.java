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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link SessionStore}: the version 1 byte form round-trips language,
 * theme, snapshot, project and modules, malformed data is refused, and the
 * file helpers work (the UI module may touch files, AGENTS.md section 3.2).
 */
class SessionStoreTest {

    private static final byte[] SNAPSHOT = {1, 2, 3, 4, 5};

    @Test
    @DisplayName("save/load round-trips locale, theme and snapshot as version 1")
    void roundTrip() {
        byte[] data = saveProject(Locale.GERMAN, Theme.PHOSPHOR);
        SessionStore.SessionData restored = SessionStore.load(data);
        assertEquals(1, ByteBuffer.wrap(data).getInt(Integer.BYTES));
        assertEquals("de", restored.getLocale().getLanguage());
        assertEquals(Theme.PHOSPHOR, restored.getTheme());
        assertArrayEquals(SNAPSHOT, restored.getSnapshot());
        assertEquals(1, restored.getDocuments().size());
    }

    @Test
    @DisplayName("the English language survives the round trip")
    void englishLanguageSurvives() {
        byte[] data = saveProject(Locale.ENGLISH, Theme.WORKBENCH);
        SessionStore.SessionData restored = SessionStore.load(data);
        assertEquals("en", restored.getLocale().getLanguage());
        assertEquals(Theme.WORKBENCH, restored.getTheme());
    }

    @Test
    @DisplayName("a wrong magic is refused")
    void wrongMagicRefused() {
        byte[] data = saveProject(Locale.GERMAN, Theme.WORKBENCH);
        data[0] = (byte) 0x00;
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(data));
    }

    @Test
    @DisplayName("versions other than the current version 1 are refused")
    void otherVersionsRefused() {
        for (int version : new int[] {0, 2, 5}) {
            byte[] data = saveProject(Locale.GERMAN, Theme.WORKBENCH);
            ByteBuffer.wrap(data).putInt(Integer.BYTES, version);
            assertThrows(IllegalArgumentException.class,
                    () -> SessionStore.load(data),
                    "unexpectedly accepted version " + version);
        }
    }

    @Test
    @DisplayName("truncated data is refused")
    void truncatedRefused() {
        byte[] data = saveProject(Locale.GERMAN, Theme.WORKBENCH);
        byte[] truncated = new byte[data.length / 2];
        System.arraycopy(data, 0, truncated, 0, truncated.length);
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(truncated));
    }

    @Test
    @DisplayName("a null snapshot is refused")
    void nullSnapshotRefused() {
        assertThrows(IllegalArgumentException.class, () -> saveProject(
                Locale.GERMAN, Theme.WORKBENCH, null));
    }

    @Test
    @DisplayName("null data is refused")
    void nullDataRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(null));
    }

    @Test
    @DisplayName("file write and read round-trip")
    void fileRoundTrip(@TempDir File dir) throws IOException {
        byte[] data = saveProject(Locale.GERMAN, Theme.PHOSPHOR);
        File file = new File(dir, "test.sysomat");
        SessionStore.write(file, data);
        assertTrue(file.exists(), "file was not written");
        assertArrayEquals(data, SessionStore.read(file));
    }

    @Test
    @DisplayName("version 1 round-trips document and module IDs")
    void currentProjectSessionRoundTripsBothIdKinds() {
        ProjectModel project = new ProjectModel("Program");
        ProjectModel.Document document = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "source");
        ModuleSession.Entry entry = new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, document.getName(),
                ProgramEditorModel.Language.SYSC, "source", 77, 1,
                Set.of(), document.getId());

        SessionStore.SessionData restored = SessionStore.load(
                SessionStore.saveProject(Locale.ENGLISH, Theme.WORKBENCH,
                        SNAPSHOT, project, List.of(entry)));

        assertEquals(document.getId(), restored.getDocuments().get(1).getId());
        assertEquals(document.getId(),
                restored.getModules().get(0).getDocumentId());
        assertEquals(77, restored.getModules().get(0).getModuleId());
    }

    private static byte[] saveProject(Locale locale, Theme theme) {
        return saveProject(locale, theme, SNAPSHOT);
    }

    private static byte[] saveProject(Locale locale, Theme theme,
            byte[] snapshot) {
        return SessionStore.saveProject(locale, theme, snapshot,
                new ProjectModel("Program"), List.of());
    }
}
