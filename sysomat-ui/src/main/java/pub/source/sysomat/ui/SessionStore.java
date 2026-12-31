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

import pub.source.sysomat.machine.EventLog;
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

/**
 * Serialises a session consisting of a machine snapshot, view settings, the
 * complete project, installed OS-module records, and bounded event history.
 * The byte form has one current version; the event-history part is mandatory.
 * File access lives in this UI module because AGENTS.md section 3.2 keeps
 * file I/O out of core and lang.
 *
 * <p>Stable document IDs distinguish equal display names, and loader-local
 * installation IDs reattach isolated modules. A module document ID of -1
 * deliberately preserves an unresolved, unmarked reference. Module entries
 * without a module ID use the validated address fallback. Strings in the
 * project part use an
 * explicit UTF-8 byte length rather than {@link DataOutputStream#writeUTF},
 * so source files are not limited to 65,535 bytes.</p>
 */
public final class SessionStore {

    /** Magic of the session form, ASCII "SES1". */
    public static final int SESSION_MAGIC = 0x53455331;
    /** Current version of the session form. */
    public static final int SESSION_VERSION = 1;

    private static final int MAX_COLLECTION_SIZE = 100_000;
    private static final int MAX_STRING_BYTES = 16 * 1024 * 1024;
    private static final int MAX_SNAPSHOT_BYTES = 300 * 1024 * 1024;

    private SessionStore() {
    }

    /**
     * Builds a version 1 session with the complete editable project, stable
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
        return saveProject(locale, theme, snapshot, project, modules,
                EventListModel.Snapshot.empty());
    }

    static byte[] saveProject(Locale locale, Theme theme, byte[] snapshot,
            ProjectModel project, List<ModuleSession.Entry> modules,
            EventListModel.Snapshot eventHistory) {
        if (project == null || modules == null || eventHistory == null) {
            throw new IllegalArgumentException(
                    "project, modules and event history must not be null");
        }
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        try {
            writeHeader(out, locale, theme);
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
            writeEventHistory(out, eventHistory);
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

    private static void writeHeader(DataOutputStream out, Locale locale,
            Theme theme) throws IOException {
        out.writeInt(SESSION_MAGIC);
        out.writeInt(SESSION_VERSION);
        out.writeUTF(locale == null ? "en" : locale.getLanguage());
        out.writeUTF((theme == null ? Theme.WORKBENCH : theme).name());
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
     * Reads version 1 session bytes back.
     *
     * @param data the session bytes
     * @return the restored session data
     * @throws IllegalArgumentException if the data is malformed or has
     *         another version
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
            if (magic != SESSION_MAGIC || version != SESSION_VERSION) {
                throw new IllegalArgumentException(
                        "unknown session format: magic=0x"
                                + Integer.toHexString(magic)
                                + " version=" + version);
            }
            Locale locale = Locale.forLanguageTag(in.readUTF());
            Theme theme = Theme.valueOf(in.readUTF());
            byte[] snapshot = readBytes(in, MAX_SNAPSHOT_BYTES);
            List<ProjectModel.Document> documents = new ArrayList<>();
            List<ModuleSession.Entry> modules = new ArrayList<>();
            int documentCount = readCount(in);
            for (int i = 0; i < documentCount; i++) {
                String name = readString(in);
                long documentId = in.readLong();
                if (documentId <= 0) {
                    throw new IllegalArgumentException("invalid document id");
                }
                ProjectModel.Kind kind = enumValue(
                        ProjectModel.Kind.class, in.readInt());
                ProgramEditorModel.Language language = enumValue(
                        ProgramEditorModel.Language.class, in.readInt());
                boolean editable = in.readBoolean();
                boolean buildRequired = in.readBoolean();
                String source = readString(in);
                documents.add(ProjectModel.Document.restoredDocument(
                        documentId, name, kind, language, source, editable,
                        buildRequired));
            }
            int selected = in.readInt();
            if (selected < 0 || selected >= documents.size()) {
                throw new IllegalArgumentException(
                        "invalid selected document index");
            }
            int moduleCount = readCount(in);
            for (int i = 0; i < moduleCount; i++) {
                ProjectModel.Kind kind = enumValue(
                        ProjectModel.Kind.class, in.readInt());
                String documentName = readString(in);
                long documentId = in.readLong();
                if (documentId == 0 || documentId < -1) {
                    throw new IllegalArgumentException(
                            "invalid module document id");
                }
                ProgramEditorModel.Language language = enumValue(
                        ProgramEditorModel.Language.class, in.readInt());
                String source = readString(in);
                long moduleId = in.readLong();
                int functionAddress = in.readInt();
                int vectorCount = readCount(in);
                Set<Integer> vectors = new LinkedHashSet<>();
                for (int vector = 0; vector < vectorCount; vector++) {
                    vectors.add(in.readInt());
                }
                modules.add(new ModuleSession.Entry(kind, documentName,
                        language, source, moduleId, functionAddress, vectors,
                        documentId));
            }
            EventListModel.Snapshot eventHistory = readEventHistory(in);
            return new SessionData(locale, theme, snapshot, documents,
                    selected, modules, eventHistory);
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalArgumentException illegal) {
                throw illegal;
            }
            throw new IllegalArgumentException("session truncated or malformed",
                    e);
        }
    }

    /** Writes the bounded event history at the end of a version 1 session. */
    private static void writeEventHistory(DataOutputStream out,
            EventListModel.Snapshot eventHistory) throws IOException {
        EventListModel.validateSnapshot(eventHistory);
        out.writeInt(eventHistory.getRecords().size());
        out.writeLong(eventHistory.getGeneration());
        out.writeLong(eventHistory.getNextSequence());
        out.writeLong(eventHistory.getMemoryAccessCount());
        out.writeBoolean(eventHistory.getLastMemoryAccess() != null);
        if (eventHistory.getLastMemoryAccess() != null) {
            writeRecord(out, eventHistory.getLastMemoryAccess());
        }
        for (EventListModel.Record record : eventHistory.getRecords()) {
            writeRecord(out, record);
        }
    }

    private static void writeRecord(DataOutputStream out,
            EventListModel.Record record) throws IOException {
        out.writeLong(record.getSequence());
        out.writeLong(record.getLogicalTime());
        out.writeInt(record.getKind().ordinal());
        writeString(out, record.getText());
        out.writeLong(record.getGeneration());
    }

    /** Reads and validates the mandatory event-history part. */
    private static EventListModel.Snapshot readEventHistory(
            DataInputStream in) throws IOException {
        int count = readCount(in);
        long generation = in.readLong();
        long nextSequence = in.readLong();
        long memoryAccessCount = in.readLong();
        boolean hasLastMemoryAccess = in.readBoolean();
        EventListModel.Record lastMemoryAccess = hasLastMemoryAccess
                ? readRecord(in) : null;
        List<EventListModel.Record> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(readRecord(in));
        }
        EventListModel.Snapshot snapshot = EventListModel.Snapshot.restored(
                records, generation, nextSequence, memoryAccessCount,
                lastMemoryAccess);
        EventListModel.validateSnapshot(snapshot);
        return snapshot;
    }

    private static EventListModel.Record readRecord(DataInputStream in)
            throws IOException {
        long sequence = in.readLong();
        long logicalTime = in.readLong();
        EventLog.Entry.Kind kind = enumValue(EventLog.Entry.Kind.class,
                in.readInt());
        String text = readString(in);
        long generation = in.readLong();
        return EventListModel.Record.restored(sequence, logicalTime, kind,
                text, generation);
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
        // Reject before allocating: a length prefix larger than the
        // remaining input would force a huge allocation followed by EOF
        // (mirror MachineSnapshot.readByteArray hardening, issue #11).
        if (length > in.available()) {
            throw new IllegalArgumentException(
                    "truncated byte array: length " + length
                            + " exceeds remaining " + in.available());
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
        private final EventListModel.Snapshot eventHistory;

        SessionData(Locale locale, Theme theme, byte[] snapshot,
                List<ProjectModel.Document> documents,
                int selectedDocumentIndex,
                List<ModuleSession.Entry> modules,
                EventListModel.Snapshot eventHistory) {
            this.locale = locale;
            this.theme = theme;
            this.snapshot = snapshot;
            this.documents = Collections.unmodifiableList(
                    new ArrayList<>(documents));
            this.selectedDocumentIndex = selectedDocumentIndex;
            this.modules = Collections.unmodifiableList(new ArrayList<>(modules));
            this.eventHistory = eventHistory;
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

        /** @return project documents */
        List<ProjectModel.Document> getDocuments() {
            return documents;
        }

        /** @return selected document index */
        int getSelectedDocumentIndex() {
            return selectedDocumentIndex;
        }

        /** @return installed module entries */
        List<ModuleSession.Entry> getModules() {
            return modules;
        }

        /** @return retained event history and sequencing metadata */
        EventListModel.Snapshot getEventHistory() {
            return eventHistory;
        }
    }
}
