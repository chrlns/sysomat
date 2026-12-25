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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import pub.source.sysomat.lang.MachineSnapshot;

/**
 * Serialises a session: a machine snapshot together with the view settings
 * and, since version 3, the complete project and installed OS-module records.
 * The byte form is versioned; file access lives in this UI module because
 * AGENTS.md section 3.2 keeps file I/O out of core and lang.
 *
 * <p>Versions 1 and 2 retain their original layout. Version 1 has no legacy
 * visual-variant field; version 2 adds one. Version 3 adds the project
 * documents and the installed module entries after the opaque
 * {@link MachineSnapshot} bytes. Version 4 adds stable document IDs to the
 * project and module records so equal display names remain distinguishable.
 * Version 5 adds the loader-local installation ID to each module entry;
 * older entries use the validated address fallback. The variant field is now
 * ignored: current sessions write the former normal value only to preserve
 * the byte layout. Strings in the project part use an explicit UTF-8 byte
 * length rather than {@link DataOutputStream#writeUTF}, so source files are
 * not limited to 65,535 bytes.</p>
 */
public final class SessionStore {

    /** Magic of the session form, ASCII "SES1". */
    public static final int SESSION_MAGIC = 0x53455331;
    /** Version of the original session form. */
    public static final int SESSION_VERSION = 1;
    /** Version of the session form with the legacy variant field. */
    public static final int SESSION_VERSION_VARIANT = 2;
    /** Version of the session form with project and module state. */
    public static final int SESSION_VERSION_PROJECT = 3;
    /** Version of the session form with stable project-document IDs. */
    public static final int SESSION_VERSION_DOCUMENT_IDS = 4;
    /** Version of the session form with loader-local module identifiers. */
    public static final int SESSION_VERSION_MODULE_IDS = 5;

    /** Value written into the ignored variant slot of current sessions. */
    private static final String LEGACY_VARIANT_NORMAL = "NORMAL";

    private static final int MAX_COLLECTION_SIZE = 100_000;
    private static final int MAX_STRING_BYTES = 16 * 1024 * 1024;
    private static final int MAX_SNAPSHOT_BYTES = 300 * 1024 * 1024;

    private SessionStore() {
    }

    /**
     * Builds a version 1 session bytes without the legacy variant field.
     *
     * @param locale   the interface language to store
     * @param theme    the colour theme to store
     * @param snapshot the machine snapshot bytes, not {@code null}
     * @return the session bytes
     * @throws IllegalArgumentException if the snapshot is {@code null}
     */
    public static byte[] save(Locale locale, Theme theme,
            byte[] snapshot) {
        return write(locale, theme, snapshot, SESSION_VERSION);
    }

    /**
     * Builds a version 5 session with the complete editable project, stable
     * document IDs, loader-local module IDs, and the installed OS modules.
     *
     * @param locale view language
     * @param theme view theme
     * @param snapshot machine snapshot, not {@code null}
     * @param project project whose documents are stored, not {@code null}
     * @param modules installed module entries, not {@code null}
     * @return the session bytes
     */
    static byte[] saveProject(Locale locale, Theme theme, byte[] snapshot,
            ProjectModel project, List<ModuleSession.Entry> modules) {
        if (project == null || modules == null) {
            throw new IllegalArgumentException(
                    "project and modules must not be null");
        }
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        try {
            writeHeader(out, locale, theme, SESSION_VERSION_MODULE_IDS);
            writeBytes(out, snapshot);
            List<ProjectModel.Document> documents = project.getDocuments();
            int selected = selectedIndex(project, documents);
            out.writeInt(documents.size());
            for (ProjectModel.Document document : documents) {
                writeString(out, document.getName());
                out.writeLong(document.getId());
                out.writeInt(document.getKind().ordinal());
                out.writeInt(document.getModel().getLanguage().ordinal());
                out.writeBoolean(document.isEditable());
                out.writeBoolean(document.getModel().isBuildRequired());
                writeString(out, document.getModel().getSource());
            }
            out.writeInt(selected);
            out.writeInt(modules.size());
            for (ModuleSession.Entry module : modules) {
                out.writeInt(module.getKind().ordinal());
                writeString(out, module.getDocumentName());
                out.writeLong(module.getDocumentId());
                out.writeInt(module.getLanguage().ordinal());
                writeString(out, module.getSource());
                out.writeLong(module.getModuleId());
                out.writeInt(module.getFunctionAddress());
                out.writeInt(module.getVectors().size());
                for (int vector : module.getVectors()) {
                    out.writeInt(vector);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "session serialization failed", e);
        }
        return bytes.toByteArray();
    }

    private static int selectedIndex(ProjectModel project,
            List<ProjectModel.Document> documents) {
        ProjectModel.Document selected = project.getSelected();
        for (int i = 0; i < documents.size(); i++) {
            if (documents.get(i) == selected) {
                return i;
            }
        }
        return 0;
    }

    private static byte[] write(Locale locale, Theme theme,
            byte[] snapshot, int version) {
        if (snapshot == null) {
            throw new IllegalArgumentException(
                    "snapshot must not be null");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        try {
            writeHeader(out, locale, theme, version);
            writeBytes(out, snapshot);
        } catch (IOException e) {
            // A ByteArrayOutputStream never fails; this cannot happen.
            throw new IllegalStateException(
                    "session serialization failed", e);
        }
        return bytes.toByteArray();
    }

    private static void writeHeader(DataOutputStream out, Locale locale,
            Theme theme, int version) throws IOException {
        out.writeInt(SESSION_MAGIC);
        out.writeInt(version);
        out.writeUTF(locale == null ? "en" : locale.getLanguage());
        out.writeUTF((theme == null ? Theme.WORKBENCH : theme).name());
        if (version >= SESSION_VERSION_VARIANT) {
            // Keep the version 2 and later header layout consistent.
            // The value is ignored on load and is not an active UI setting.
            out.writeUTF(LEGACY_VARIANT_NORMAL);
        }
    }

    /** Reads current theme names and maps the pre-#48 LIGHT/DARK names. */
    private static Theme readTheme(DataInputStream in) throws IOException {
        String name = in.readUTF();
        if ("LIGHT".equals(name)) {
            return Theme.WORKBENCH;
        }
        if ("DARK".equals(name)) {
            return Theme.PHOSPHOR;
        }
        return Theme.valueOf(name);
    }

    private static void writeBytes(DataOutputStream out, byte[] value)
            throws IOException {
        out.writeInt(value.length);
        out.write(value);
    }

    private static void writeString(DataOutputStream out, String value)
            throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        writeBytes(out, encoded);
    }

    /**
     * Reads version 1 through 5 session bytes back.
     *
     * @param data the session bytes
     * @return the restored session data
     * @throws IllegalArgumentException if the data is malformed or of
     *         an unknown version
     */
    public static SessionData load(byte[] data) {
        if (data == null) {
            throw new IllegalArgumentException(
                    "session data must not be null");
        }
        DataInputStream in = new DataInputStream(
                new ByteArrayInputStream(data));
        try {
            int magic = in.readInt();
            int version = in.readInt();
            if (magic != SESSION_MAGIC || version < SESSION_VERSION
                    || version > SESSION_VERSION_MODULE_IDS) {
                throw new IllegalArgumentException(
                        "unknown session format: magic=0x"
                                + Integer.toHexString(magic)
                                + " version=" + version);
            }
            Locale locale = Locale.forLanguageTag(in.readUTF());
            Theme theme = readTheme(in);
            if (version >= SESSION_VERSION_VARIANT) {
                // Consume the legacy variant field without restoring it as
                // UI state; the two colour themes are the only style setting.
                in.readUTF();
            }
            byte[] snapshot = readBytes(in, MAX_SNAPSHOT_BYTES);
            List<ProjectModel.Document> documents = new ArrayList<>();
            List<ModuleSession.Entry> modules = new ArrayList<>();
            int selected = -1;
            if (version >= SESSION_VERSION_PROJECT) {
                int documentCount = readCount(in);
                for (int i = 0; i < documentCount; i++) {
                    String name = readString(in);
                    long documentId = -1;
                    if (version >= SESSION_VERSION_DOCUMENT_IDS) {
                        documentId = in.readLong();
                        if (documentId <= 0) {
                            throw new IllegalArgumentException(
                                    "invalid document id");
                        }
                    }
                    ProjectModel.Kind kind = enumValue(
                            ProjectModel.Kind.class, in.readInt());
                    ProgramEditorModel.Language language = enumValue(
                            ProgramEditorModel.Language.class, in.readInt());
                    boolean editable = in.readBoolean();
                    boolean buildRequired = in.readBoolean();
                    String source = readString(in);
                    if (version >= SESSION_VERSION_DOCUMENT_IDS) {
                        documents.add(ProjectModel.Document.restoredDocument(
                                documentId, name, kind, language, source,
                                editable, buildRequired));
                    } else {
                        documents.add(ProjectModel.Document.restoredDocument(
                                name, kind, language, source, editable,
                                buildRequired));
                    }
                }
                selected = in.readInt();
                if (selected < 0 || selected >= documents.size()) {
                    throw new IllegalArgumentException(
                            "invalid selected document index");
                }
                int moduleCount = readCount(in);
                for (int i = 0; i < moduleCount; i++) {
                    ProjectModel.Kind kind = enumValue(
                            ProjectModel.Kind.class, in.readInt());
                    String documentName = readString(in);
                    long documentId = version >= SESSION_VERSION_DOCUMENT_IDS
                            ? in.readLong() : -1;
                    if (documentId == 0 || documentId < -1) {
                        throw new IllegalArgumentException(
                                "invalid module document id");
                    }
                    ProgramEditorModel.Language language = enumValue(
                            ProgramEditorModel.Language.class, in.readInt());
                    String source = readString(in);
                    long moduleId = version >= SESSION_VERSION_MODULE_IDS
                            ? in.readLong() : -1;
                    int functionAddress = in.readInt();
                    int vectorCount = readCount(in);
                    Set<Integer> vectors = new LinkedHashSet<>();
                    for (int vector = 0; vector < vectorCount; vector++) {
                        vectors.add(in.readInt());
                    }
                    modules.add(new ModuleSession.Entry(kind, documentName,
                            language, source, moduleId, functionAddress,
                            vectors, documentId));
                }
            }
            return new SessionData(locale, theme, snapshot, documents,
                    selected, modules);
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalArgumentException illegal) {
                throw illegal;
            }
            throw new IllegalArgumentException("session truncated or malformed",
                    e);
        }
    }

    private static int readCount(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_COLLECTION_SIZE) {
            throw new IllegalArgumentException("implausible collection size");
        }
        return count;
    }

    private static byte[] readBytes(DataInputStream in, int maximum)
            throws IOException {
        int length = in.readInt();
        if (length < 0 || length > maximum) {
            throw new IllegalArgumentException("implausible byte array length");
        }
        byte[] value = new byte[length];
        in.readFully(value);
        return value;
    }

    private static String readString(DataInputStream in) throws IOException {
        return new String(readBytes(in, MAX_STRING_BYTES),
                StandardCharsets.UTF_8);
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, int ordinal) {
        E[] values = type.getEnumConstants();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("invalid enum ordinal");
        }
        return values[ordinal];
    }

    /**
     * Writes session bytes to a file. The UI module may touch files
     * (AGENTS.md section 3.2).
     *
     * @param file the target file
     * @param data the session bytes
     * @throws IOException if the file cannot be written
     */
    public static void write(File file, byte[] data)
            throws IOException {
        Files.write(file.toPath(), data);
    }

    /**
     * Reads session bytes from a file.
     *
     * @param file the source file
     * @return the session bytes
     * @throws IOException if the file cannot be read
     */
    public static byte[] read(File file) throws IOException {
        return Files.readAllBytes(file.toPath());
    }

    /** The restored content of a session. */
    public static final class SessionData {

        private final Locale locale;
        private final Theme theme;
        private final byte[] snapshot;
        private final List<ProjectModel.Document> documents;
        private final int selectedDocumentIndex;
        private final List<ModuleSession.Entry> modules;

        SessionData(Locale locale, Theme theme, byte[] snapshot) {
            this(locale, theme, snapshot, List.of(), -1, List.of());
        }

        SessionData(Locale locale, Theme theme, byte[] snapshot,
                List<ProjectModel.Document> documents,
                int selectedDocumentIndex,
                List<ModuleSession.Entry> modules) {
            this.locale = locale;
            this.theme = theme;
            this.snapshot = snapshot;
            this.documents = Collections.unmodifiableList(
                    new ArrayList<>(documents));
            this.selectedDocumentIndex = selectedDocumentIndex;
            this.modules = Collections.unmodifiableList(new ArrayList<>(modules));
        }

        /**
         * Returns the interface language stored in this session.
         *
         * @return the interface language stored in this session
         */
        public Locale getLocale() {
            return locale;
        }

        /**
         * Returns the colour theme stored in this session.
         *
         * @return the colour theme stored in this session
         */
        public Theme getTheme() {
            return theme;
        }

        /**
         * Returns the machine snapshot stored in this session.
         *
         * @return the machine snapshot stored in this session
         */
        public byte[] getSnapshot() {
            return snapshot;
        }

        /** @return project documents; empty for versions 1 and 2 */
        List<ProjectModel.Document> getDocuments() {
            return documents;
        }

        /** @return selected document index, or -1 for old sessions */
        int getSelectedDocumentIndex() {
            return selectedDocumentIndex;
        }

        /** @return installed module entries; empty for old sessions */
        List<ModuleSession.Entry> getModules() {
            return modules;
        }
    }
}
