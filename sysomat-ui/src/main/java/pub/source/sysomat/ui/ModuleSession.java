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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;

/**
 * Headless description of the operating-system modules installed in a
 * session. A module is identified by its project document and loader-local
 * installation ID and stores the source used at installation time as well as
 * the runtime addresses needed to reattach it to a restored machine. Entries
 * without a module ID use a validated address fallback. A document ID of -1
 * preserves an unresolved reference without marking a project document. The
 * source is retained separately from the editable document so later edits do
 * not silently change an installed module.
 */
final class ModuleSession {

    /** One installed scheduler, page-replacement, or trap-handler module. */
    static final class Entry {

        private final ProjectModel.Kind kind;
        private final String documentName;
        private final long documentId;
        private final ProgramEditorModel.Language language;
        private final String source;
        private final long moduleId;
        private final int functionAddress;
        private final Set<Integer> vectors;

        Entry(ProjectModel.Kind kind, String documentName,
                ProgramEditorModel.Language language, String source,
                int functionAddress, Set<Integer> vectors) {
            this(kind, documentName, language, source, -1,
                    functionAddress, vectors, -1);
        }

        Entry(ProjectModel.Kind kind, String documentName,
                ProgramEditorModel.Language language, String source,
                long moduleId, int functionAddress, Set<Integer> vectors) {
            this(kind, documentName, language, source, moduleId,
                    functionAddress, vectors, -1);
        }

        Entry(ProjectModel.Kind kind, String documentName,
                ProgramEditorModel.Language language, String source,
                int functionAddress, Set<Integer> vectors, long documentId) {
            this(kind, documentName, language, source, -1,
                    functionAddress, vectors, documentId);
        }

        Entry(ProjectModel.Kind kind, String documentName,
                ProgramEditorModel.Language language, String source,
                long moduleId, int functionAddress, Set<Integer> vectors,
                long documentId) {
            if (kind == null || documentName == null || documentName.isEmpty()
                    || language == null || source == null || vectors == null
                    || moduleId == 0 || moduleId < -1
                    || documentId == 0 || documentId < -1) {
                throw new IllegalArgumentException("invalid module entry");
            }
            if (kind == ProjectModel.Kind.TRAP_HANDLER) {
                if (vectors.isEmpty()) {
                    throw new IllegalArgumentException(
                            "a trap module needs at least one vector");
                }
            } else if (kind == ProjectModel.Kind.PROGRAM
                    || functionAddress == -1) {
                throw new IllegalArgumentException(
                        "a scheduler/victim module needs a function address");
            }
            this.kind = kind;
            this.documentName = documentName;
            this.documentId = documentId;
            this.language = language;
            this.source = source;
            this.moduleId = moduleId;
            this.functionAddress = functionAddress;
            this.vectors = Collections.unmodifiableSet(
                    new LinkedHashSet<>(vectors));
        }

        ProjectModel.Kind getKind() {
            return kind;
        }

        String getDocumentName() {
            return documentName;
        }

        long getDocumentId() {
            return documentId;
        }

        ProgramEditorModel.Language getLanguage() {
            return language;
        }

        String getSource() {
            return source;
        }

        long getModuleId() {
            return moduleId;
        }

        int getFunctionAddress() {
            return functionAddress;
        }

        Set<Integer> getVectors() {
            return vectors;
        }

        Entry withDocumentId(long id) {
            return new Entry(kind, documentName, language, source, moduleId,
                    functionAddress, vectors, id);
        }

        /** Returns the same installed source under a renamed document. */
        Entry withDocumentName(String name) {
            return new Entry(kind, name, language, source, moduleId,
                    functionAddress, vectors, documentId);
        }

        /** Returns the same installed source with new loader-local runtime data. */
        Entry withInstallation(long id, int address,
                Set<Integer> installedVectors) {
            return new Entry(kind, documentName, language, source, id, address,
                    installedVectors, documentId);
        }

        Entry copy() {
            return withDocumentId(documentId);
        }
    }

    private ModuleSession() {
    }

    /**
     * Builds and installs every saved module into a fresh, private loader.
     * The entries retain their document identity and installation-time source;
     * only their loader-local IDs, entry points and trap vectors are renewed.
     * A failure discards the candidate loader and leaves the caller's current
     * machine untouched.
     *
     * @param loader fresh candidate machine, not {@code null}
     * @param entries installed module entries, not {@code null}
     * @param trapInstaller installer used for trap bookkeeping, not {@code null}
     * @param messages active interface texts, not {@code null}
     * @return newly installed entries in the input order
     * @throws ProgramBuildException if a stored module cannot be rebuilt or
     *         installed; the error identifies the affected document
     */
    static List<Entry> rebuild(Loader loader, List<Entry> entries,
            TrapModuleInstaller trapInstaller, Messages messages)
            throws ProgramBuildException {
        if (loader == null || entries == null || trapInstaller == null
                || messages == null) {
            throw new IllegalArgumentException("arguments must not be null");
        }
        List<Entry> rebuilt = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry == null) {
                throw new IllegalArgumentException(
                        "module entry must not be null");
            }
            rebuilt.add(rebuildOne(loader, entry, trapInstaller, messages));
        }
        return List.copyOf(rebuilt);
    }

    private static Entry rebuildOne(Loader loader, Entry entry,
            TrapModuleInstaller trapInstaller, Messages messages)
            throws ProgramBuildException {
        try {
            return switch (entry.getKind()) {
                case SCHEDULER -> {
                    Program module = SchedulerModuleInstaller.buildModule(
                            entry.getLanguage(), entry.getSource(), messages);
                    LoadedKernelModule installed = SchedulerModuleInstaller
                            .install(loader, module);
                    yield entry.withInstallation(installed.getId(),
                            installed.getSymbolAddress(
                                    SchedulerModuleInstaller.PICK_FUNCTION),
                            Set.of());
                }
                case PAGE_REPLACEMENT -> {
                    Program module = VictimModuleInstaller.buildModule(
                            entry.getLanguage(), entry.getSource(), messages);
                    LoadedKernelModule installed = VictimModuleInstaller.install(
                            loader, module, messages);
                    yield entry.withInstallation(installed.getId(),
                            installed.getSymbolAddress(
                                    VictimModuleInstaller.VICTIM_FUNCTION),
                            Set.of());
                }
                case TRAP_HANDLER -> {
                    TrapModuleInstaller.BuiltModule module =
                            TrapModuleInstaller.buildModule(entry.getLanguage(),
                                    entry.getSource(), messages);
                    LoadedKernelModule installed = trapInstaller.install(loader,
                            module);
                    yield entry.withInstallation(installed.getId(), -1,
                            module.getVectors());
                }
                case PROGRAM -> throw new IllegalArgumentException(
                        "a program is not an installable OS module");
                default -> throw new IllegalArgumentException(
                        "unknown module kind: " + entry.getKind());
            };
        } catch (ProgramBuildException e) {
            throw rebuildFailure(entry, e.getDetail(), e, messages);
        } catch (RuntimeException e) {
            String detail = e.getMessage() == null ? e.toString()
                    : e.getMessage();
            throw rebuildFailure(entry, detail, e, messages);
        }
    }

    private static ProgramBuildException rebuildFailure(Entry entry,
            String detail, Throwable cause, Messages messages) {
        return new ProgramBuildException(0, 0, messages.get(
                "editor.module.rebuildFailed", entry.getDocumentName(), detail),
                cause);
    }

    /**
     * Reattaches a module to a restored loader without mapping its code a
     * second time. The snapshot already contains the module mappings and,
     * for trap handlers, the IDT bytes.
     *
     * @param loader restored machine, not {@code null}
     * @param entry saved module entry, not {@code null}
     * @param trapInstaller installer used for trap bookkeeping, not {@code null}
     */
    static void restore(Loader loader, Entry entry,
            TrapModuleInstaller trapInstaller) {
        if (loader == null || entry == null || trapInstaller == null) {
            throw new IllegalArgumentException("arguments must not be null");
        }
        switch (entry.getKind()) {
            case SCHEDULER -> SchedulerModuleInstaller.restore(loader,
                    entry.getModuleId(), entry.getFunctionAddress());
            case PAGE_REPLACEMENT -> VictimModuleInstaller.restore(loader,
                    entry.getModuleId(), entry.getFunctionAddress());
            case TRAP_HANDLER -> trapInstaller.restore(loader,
                    entry.getModuleId(), entry.getVectors());
            case PROGRAM -> throw new IllegalArgumentException(
                    "a program is not an installable OS module");
            default -> throw new IllegalArgumentException(
                    "unknown module kind: " + entry.getKind());
        }
    }
}
