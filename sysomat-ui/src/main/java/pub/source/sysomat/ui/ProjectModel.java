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
import java.util.List;

/**
 * Headless project model of GUI-4. A project contains multiple independently
 * editable documents. Each document has a component kind, a display name and
 * its own {@link ProgramEditorModel}; selecting a document never changes the
 * source of another document. Read-only system documents describe the
 * currently installed operating-system components; they are not Java source
 * editors. Installing a component into the simulated OS is a later phase.
 */
final class ProjectModel {

    /** Kinds of source documents shown in the project tree. */
    enum Kind {
        PROGRAM,
        SCHEDULER,
        PAGE_REPLACEMENT,
        TRAP_HANDLER
    }

    /** One named project document with its own editor model. */
    static final class Document {

        private String name;
        private final Kind kind;
        private final ProgramEditorModel model;
        private final boolean editable;

        private Document(String name, Kind kind,
                ProgramEditorModel model, boolean editable) {
            this.name = name;
            this.kind = kind;
            this.model = model;
            this.editable = editable;
        }

        /** Creates a document while reading a version 3 session. */
        static Document restoredDocument(String name, Kind kind,
                ProgramEditorModel.Language language, String source,
                boolean editable, boolean buildRequired) {
            validateDocumentArguments(name, kind, language, source);
            ProgramEditorModel model = new ProgramEditorModel(language, source);
            if (buildRequired) {
                model.requestBuild();
            }
            return new Document(name, kind, model, editable);
        }

        String getName() {
            return name;
        }

        Kind getKind() {
            return kind;
        }

        ProgramEditorModel getModel() {
            return model;
        }

        boolean isEditable() {
            return editable;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private final List<Document> documents = new ArrayList<>();
    private Document selected;

    /**
     * Creates a project with one initial user program.
     *
     * @param initialName localized display name of the initial document
     */
    ProjectModel(String initialName) {
        if (initialName == null || initialName.isEmpty()) {
            throw new IllegalArgumentException("initialName must not be empty");
        }
        selected = new Document(initialName, Kind.PROGRAM,
                new ProgramEditorModel(), true);
        documents.add(selected);
    }

    /** Restores this project to one fresh, editable initial program. */
    void reset(String initialName) {
        if (initialName == null || initialName.isEmpty()) {
            throw new IllegalArgumentException("initialName must not be empty");
        }
        documents.clear();
        selected = new Document(initialName, Kind.PROGRAM,
                new ProgramEditorModel(), true);
        documents.add(selected);
    }

    /**
     * Replaces all documents with a session snapshot while keeping this
     * model object stable for the Swing tree and editor bindings.
     *
     * @param restored documents in their saved order, not {@code null}
     * @param selectedIndex index of the selected document
     */
    void replaceWith(List<Document> restored, int selectedIndex) {
        if (restored == null || restored.isEmpty()
                || selectedIndex < 0 || selectedIndex >= restored.size()) {
            throw new IllegalArgumentException("invalid project snapshot");
        }
        List<Document> copy = new ArrayList<>();
        for (Document document : restored) {
            if (document == null) {
                throw new IllegalArgumentException("null document");
            }
            ProgramEditorModel model = document.getModel();
            Document recreated = new Document(document.getName(),
                    document.getKind(),
                    new ProgramEditorModel(model.getLanguage(),
                            model.getSource()), document.isEditable());
            if (model.isBuildRequired()) {
                recreated.getModel().requestBuild();
            }
            copy.add(recreated);
        }
        documents.clear();
        documents.addAll(copy);
        selected = copy.get(selectedIndex);
    }

    /**
     * Adds a new independently editable document and requests its first build.
     *
     * @param name display name, not {@code null}
     * @param kind component kind, not {@code null}
     * @param language source language, not {@code null}
     * @param source initial source text, not {@code null}
     * @return the new document
     */
    Document addDocument(String name, Kind kind,
            ProgramEditorModel.Language language, String source) {
        validateDocumentArguments(name, kind, language, source);
        ProgramEditorModel model = new ProgramEditorModel(language, source);
        model.requestBuild();
        Document document = new Document(name, kind, model, true);
        documents.add(document);
        return document;
    }

    /**
     * Adds a read-only document describing an installed system component.
     * Read-only documents never request a program build.
     *
     * @param name display name, not {@code null}
     * @param kind component kind, not {@code null}
     * @param language display-language fallback, not {@code null}
     * @param source informational text, not {@code null}
     * @return the new read-only document
     */
    Document addReadOnlyDocument(String name, Kind kind,
            ProgramEditorModel.Language language, String source) {
        validateDocumentArguments(name, kind, language, source);
        Document document = new Document(name, kind,
                new ProgramEditorModel(language, source), false);
        documents.add(document);
        return document;
    }

    private static void validateDocumentArguments(String name, Kind kind,
            ProgramEditorModel.Language language, String source) {
        if (name == null || name.isEmpty() || kind == null || language == null
                || source == null) {
            throw new IllegalArgumentException("invalid document arguments");
        }
    }

    /**
     * Updates the localized name and informational text of a read-only
     * document without marking it for a build.
     *
     * @param document document from this project, not {@code null}
     * @param name localized display name, not {@code null}
     * @param source informational text, not {@code null}
     */
    void updateReadOnlyDocument(Document document, String name, String source) {
        if (document == null || document.editable
                || !documents.contains(document) || name == null || name.isEmpty()
                || source == null) {
            throw new IllegalArgumentException("invalid read-only document update");
        }
        document.name = name;
        document.model.setSource(source);
        document.model.markBuilt();
    }

    /**
     * Selects an existing document.
     *
     * @param document document from this project, not {@code null}
     */
    void select(Document document) {
        if (document == null || !documents.contains(document)) {
            throw new IllegalArgumentException("document does not belong to project");
        }
        selected = document;
    }

    /** @return the selected document, never {@code null} */
    Document getSelected() {
        return selected;
    }

    /** @return an immutable snapshot of all documents in insertion order */
    List<Document> getDocuments() {
        return List.copyOf(documents);
    }
}
