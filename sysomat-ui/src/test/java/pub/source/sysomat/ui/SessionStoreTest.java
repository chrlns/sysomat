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

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link SessionStore}: the byte form round-trips language,
 * theme and snapshot, malformed data is refused, and the file helpers
 * work (the UI module may touch files, AGENTS.md section 3.2).
 */
class SessionStoreTest {

    private static final byte[] SNAPSHOT = {1, 2, 3, 4, 5};

    @Test
    @DisplayName("save/load round-trips locale, theme and snapshot")
    void roundTrip() {
        byte[] data =
                SessionStore.save(Locale.GERMAN, Theme.PHOSPHOR, SNAPSHOT);
        SessionStore.SessionData restored = SessionStore.load(data);
        assertEquals("de", restored.getLocale().getLanguage());
        assertEquals(Theme.PHOSPHOR, restored.getTheme());
        assertArrayEquals(SNAPSHOT, restored.getSnapshot());
    }

    @Test
    @DisplayName("the English language survives the round trip")
    void englishLanguageSurvives() {
        byte[] data =
                SessionStore.save(Locale.ENGLISH, Theme.WORKBENCH, SNAPSHOT);
        SessionStore.SessionData restored = SessionStore.load(data);
        assertEquals("en", restored.getLocale().getLanguage());
        assertEquals(Theme.WORKBENCH, restored.getTheme());
    }

    @Test
    @DisplayName("a wrong magic is refused")
    void wrongMagicRefused() {
        byte[] data =
                SessionStore.save(Locale.GERMAN, Theme.WORKBENCH, SNAPSHOT);
        data[0] = (byte) 0x00;
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(data));
    }

    @Test
    @DisplayName("truncated data is refused")
    void truncatedRefused() {
        byte[] data =
                SessionStore.save(Locale.GERMAN, Theme.WORKBENCH, SNAPSHOT);
        byte[] truncated = new byte[data.length / 2];
        System.arraycopy(data, 0, truncated, 0, truncated.length);
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.load(truncated));
    }

    @Test
    @DisplayName("a null snapshot is refused")
    void nullSnapshotRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> SessionStore.save(Locale.GERMAN, Theme.WORKBENCH, null));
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
        byte[] data =
                SessionStore.save(Locale.GERMAN, Theme.PHOSPHOR, SNAPSHOT);
        File file = new File(dir, "test.sysomat");
        SessionStore.write(file, data);
        assertTrue(file.exists(), "file was not written");
        assertArrayEquals(data, SessionStore.read(file));
    }

    @Test
    @DisplayName("version 2 legacy variant values are consumed and ignored")
    void legacyVariantIsIgnored() throws IOException {
        for (String variant : new String[] {"NORMAL", "RETRO", "CRT"}) {
            SessionStore.SessionData restored = SessionStore.load(
                    legacySession("PHOSPHOR", 2, variant));
            assertEquals(Theme.PHOSPHOR, restored.getTheme());
            assertArrayEquals(SNAPSHOT, restored.getSnapshot());
        }
    }

    @Test
    @DisplayName("version 1 sessions remain readable without a variant field")
    void versionOneRemainsReadable() {
        SessionStore.SessionData restored = SessionStore.load(
                SessionStore.save(Locale.GERMAN, Theme.WORKBENCH, SNAPSHOT));
        assertEquals(Theme.WORKBENCH, restored.getTheme());
        assertArrayEquals(SNAPSHOT, restored.getSnapshot());
    }

    @Test
    @DisplayName("legacy Light and Dark theme names remain readable")
    void legacyThemeNamesAreMapped() throws IOException {
        assertEquals(Theme.WORKBENCH,
                SessionStore.load(legacySession("LIGHT")).getTheme());
        assertEquals(Theme.PHOSPHOR,
                SessionStore.load(legacySession("DARK")).getTheme());
    }

    @Test
    @DisplayName("version 3 module entries retain the legacy address fallback")
    void versionThreeModuleEntriesUseLegacyAddressFallback() throws IOException {
        SessionStore.SessionData restored = SessionStore.load(
                legacyProjectSession());

        assertEquals(1, restored.getModules().size());
        assertEquals(-1L, restored.getModules().get(0).getModuleId());
        assertEquals(-1L, restored.getModules().get(0).getDocumentId());
        assertEquals(0xE0000000,
                restored.getModules().get(0).getFunctionAddress());
    }

    @Test
    @DisplayName("version 3 project sessions remain readable without document IDs")
    void versionThreeProjectSessionRemainsReadable() throws IOException {
        SessionStore.SessionData restored = SessionStore.load(
                documentProjectSession(SessionStore.SESSION_VERSION_PROJECT));

        assertEquals(1, restored.getDocuments().size());
        assertEquals(-1, restored.getDocuments().get(0).getId());
        assertEquals(1, restored.getModules().size());
        assertEquals(-1, restored.getModules().get(0).getDocumentId());
        assertEquals(-1, restored.getModules().get(0).getModuleId());
        assertEquals("Scheduler", restored.getModules().get(0).getDocumentName());
    }

    @Test
    @DisplayName("version 4 keeps document IDs and uses the address fallback")
    void versionFourProjectSessionRemainsReadable() throws IOException {
        SessionStore.SessionData restored = SessionStore.load(
                documentProjectSession(SessionStore.SESSION_VERSION_DOCUMENT_IDS));

        assertEquals(42, restored.getDocuments().get(0).getId());
        assertEquals(42, restored.getModules().get(0).getDocumentId());
        assertEquals(-1, restored.getModules().get(0).getModuleId());
        assertEquals(1, restored.getModules().get(0).getFunctionAddress());
    }

    @Test
    @DisplayName("current project sessions round-trip document and module IDs")
    void currentProjectSessionRoundTripsBothIdKinds() {
        ProjectModel project = new ProjectModel("Program");
        ProjectModel.Document document = project.addDocument("Scheduler",
                ProjectModel.Kind.SCHEDULER,
                ProgramEditorModel.Language.SYSC, "source");
        ModuleSession.Entry entry = new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, document.getName(),
                ProgramEditorModel.Language.SYSC, "source", 77, 1,
                java.util.Set.of(), document.getId());

        SessionStore.SessionData restored = SessionStore.load(
                SessionStore.saveProject(Locale.ENGLISH, Theme.WORKBENCH,
                        SNAPSHOT, project, List.of(entry)));

        assertEquals(document.getId(), restored.getDocuments().get(1).getId());
        assertEquals(document.getId(),
                restored.getModules().get(0).getDocumentId());
        assertEquals(77, restored.getModules().get(0).getModuleId());
    }

    private static byte[] legacyProjectSession() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        writeProjectHeader(out, SessionStore.SESSION_VERSION_PROJECT);
        out.writeInt(1);
        writeString(out, "Program");
        out.writeInt(ProjectModel.Kind.PROGRAM.ordinal());
        out.writeInt(ProgramEditorModel.Language.ASSEMBLER.ordinal());
        out.writeBoolean(true);
        out.writeBoolean(false);
        writeString(out, "section .text\nstart:\n    nop\n");
        out.writeInt(0);
        out.writeInt(1);
        out.writeInt(ProjectModel.Kind.SCHEDULER.ordinal());
        writeString(out, "Scheduler");
        out.writeInt(ProgramEditorModel.Language.SYSC.ordinal());
        writeString(out, "source");
        out.writeInt(0xE0000000);
        out.writeInt(0);
        return bytes.toByteArray();
    }

    private static byte[] documentProjectSession(int version) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        writeProjectHeader(out, version);
        out.writeInt(1);
        writeString(out, "Scheduler");
        if (version >= SessionStore.SESSION_VERSION_DOCUMENT_IDS) {
            out.writeLong(42);
        }
        out.writeInt(ProjectModel.Kind.SCHEDULER.ordinal());
        out.writeInt(ProgramEditorModel.Language.SYSC.ordinal());
        out.writeBoolean(true);
        out.writeBoolean(false);
        writeString(out, "source");
        out.writeInt(0);
        out.writeInt(1);
        out.writeInt(ProjectModel.Kind.SCHEDULER.ordinal());
        writeString(out, "Scheduler");
        if (version >= SessionStore.SESSION_VERSION_DOCUMENT_IDS) {
            out.writeLong(42);
        }
        out.writeInt(ProgramEditorModel.Language.SYSC.ordinal());
        writeString(out, "source");
        if (version >= SessionStore.SESSION_VERSION_MODULE_IDS) {
            out.writeLong(77);
        }
        out.writeInt(1);
        out.writeInt(0);
        return bytes.toByteArray();
    }

    private static void writeProjectHeader(DataOutputStream out, int version)
            throws IOException {
        out.writeInt(SessionStore.SESSION_MAGIC);
        out.writeInt(version);
        out.writeUTF("en");
        out.writeUTF(Theme.WORKBENCH.name());
        out.writeUTF("NORMAL");
        out.writeInt(SNAPSHOT.length);
        out.write(SNAPSHOT);
    }

    private static void writeString(DataOutputStream out, String value)
            throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(encoded.length);
        out.write(encoded);
    }

    private static byte[] legacySession(String theme) throws IOException {
        return legacySession(theme, SessionStore.SESSION_VERSION, null);
    }

    private static byte[] legacySession(String theme, int version,
            String variant) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(SessionStore.SESSION_MAGIC);
        out.writeInt(version);
        out.writeUTF("en");
        out.writeUTF(theme);
        if (version >= SessionStore.SESSION_VERSION_VARIANT) {
            out.writeUTF(variant);
        }
        out.writeInt(SNAPSHOT.length);
        out.write(SNAPSHOT);
        return bytes.toByteArray();
    }
}
