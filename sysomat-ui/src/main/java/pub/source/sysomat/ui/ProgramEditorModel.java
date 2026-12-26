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

/**
 * Headless model of the GUI-2/GUI-3 source editor. It contains the selected
 * source language, current source text and build demand. Switching the
 * interface language or colour theme does not touch these values; changing
 * the editor language deliberately preserves the source text.
 */
public final class ProgramEditorModel {

    /** Source languages supported by the editor. */
    public enum Language {
        /** Assembler source for the Teneon T386-SX machine. */
        ASSEMBLER,
        /** SysC stage-1 source. */
        SYSC
    }

    /** Assembler hello-world template; the message is exactly 6 bytes. */
    private static final String ASSEMBLER_TEMPLATE =
            "section .text\n"
            + "start:\n"
            + "    mov eax, 2\n"
            + "    mov ebx, message\n"
            + "    mov ecx, 6\n"
            + "    int 0x80\n"
            + "    mov eax, 1\n"
            + "    xor ebx, ebx\n"
            + "    int 0x80\n"
            + "section .data\n"
            + "message:\n"
            + "    db 72, 101, 108, 108, 111, 10\n";

    private static final String SYSC_TEMPLATE =
            "int main() {\n"
            + "    return 0;\n"
            + "}\n";

    private Language language;
    private String source;
    /** Whether Step/Start must build this source into a fresh machine. */
    private boolean buildRequired;
    /** Whether this document contains changes not saved in a session. */
    private boolean dirty;

    /** Creates an editor with the Assembler hello-world template. */
    public ProgramEditorModel() {
        this(Language.ASSEMBLER, template(Language.ASSEMBLER));
    }

    /**
     * Creates an editor around existing source text.
     *
     * @param language the source language, not {@code null}
     * @param source the source text, not {@code null}
     */
    public ProgramEditorModel(Language language, String source) {
        setLanguage(language);
        setSource(source);
        buildRequired = false;
        dirty = false;
    }

    /**
     * Returns the selected source language.
     *
     * @return the selected source language
     */
    public Language getLanguage() {
        return language;
    }

    /**
     * Selects the source language without replacing the current text.
     *
     * @param language the new source language, not {@code null}
     */
    public void setLanguage(Language language) {
        if (language == null) {
            throw new IllegalArgumentException("language must not be null");
        }
        if (this.language != language) {
            this.language = language;
            buildRequired = true;
            dirty = true;
        }
    }

    /**
     * Returns the current source text.
     *
     * @return the current source text, never {@code null}
     */
    public String getSource() {
        return source;
    }

    /**
     * Replaces the current source text.
     *
     * @param source the new source text, not {@code null}
     */
    public void setSource(String source) {
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        if (!source.equals(this.source)) {
            this.source = source;
            buildRequired = true;
            dirty = true;
        }
    }

    /**
     * Starts a new program with the template of the selected language.
     * This is an explicit editor action and does not build or run it.
     *
     * @param language the language of the new program, not {@code null}
     */
    public void newProgram(Language language) {
        if (language == null) {
            throw new IllegalArgumentException("language must not be null");
        }
        this.language = language;
        this.source = template(language);
        buildRequired = true;
        dirty = true;
    }

    /**
     * Returns whether Step/Start must build the current editor program.
     *
     * @return {@code true} after New/Open/edit/language change, {@code false}
     *         initially and after a successful machine replacement
     */
    public boolean isBuildRequired() {
        return buildRequired;
    }

    /** Marks the current source as needing a build without changing it. */
    public void requestBuild() {
        buildRequired = true;
    }

    /** Marks the current source as successfully built and loaded. */
    public void markBuilt() {
        buildRequired = false;
    }

    /**
     * Returns whether this document has changes not saved in a session.
     * Building or running a program does not clear this flag.
     *
     * @return {@code true} after an edit, language change, or new program
     */
    public boolean isDirty() {
        return dirty;
    }

    /** Marks this document as saved without changing its source or build state. */
    public void markSaved() {
        dirty = false;
    }

    /** Marks this document as changed; used for newly imported documents. */
    void markDirty() {
        dirty = true;
    }

    private static String template(Language language) {
        return language == Language.SYSC ? SYSC_TEMPLATE : ASSEMBLER_TEMPLATE;
    }
}
