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
package pub.source.sysomat.lang;

/**
 * A syntax or semantic error of the assembler (task T4.1, AGENTS.md
 * section 5). Every exception names the source line it occurred in, so
 * the message can be shown next to the offending line of the listing.
 */
public class AssemblerException extends Exception {

    private static final long serialVersionUID = 1L;

    /** The kind of error. */
    public enum Reason {
        /** A token appeared where the grammar expects something else. */
        UNEXPECTED_TOKEN,
        /** The mnemonic is not a Teneon T386-SX instruction or directive. */
        UNKNOWN_MNEMONIC,
        /** The name is not a Teneon T386-SX register. */
        UNKNOWN_REGISTER,
        /** A label or constant was used before it exists. */
        UNKNOWN_SYMBOL,
        /** A label, constant or symbol is defined twice. */
        DUPLICATE_SYMBOL,
        /** The operands do not fit the instruction. */
        INVALID_OPERANDS,
        /** An expression is malformed or divides by zero. */
        INVALID_EXPRESSION,
        /** A constant expression refers to itself. */
        CIRCULAR_EXPRESSION,
        /** A value does not fit its field. */
        VALUE_OUT_OF_RANGE,
        /** The section name is not one of .text or .data. */
        INVALID_SECTION,
        /** A directive is missing or malformed. */
        INVALID_DIRECTIVE
    }

    /** The 1-based source line of the error. */
    private final int line;
    /** The kind of error. */
    private final Reason reason;

    /**
     * Creates a new assembler exception.
     *
     * @param line   the 1-based source line
     * @param reason the kind of error
     * @param message the human-readable detail
     */
    public AssemblerException(int line, Reason reason, String message) {
        super("line " + line + ": " + message + " [" + reason + "]");
        this.line = line;
        this.reason = reason;
    }

    /**
     * Returns the source line the error occurred in.
     *
     * @return the 1-based source line of the error
     */
    public int getLine() {
        return line;
    }

    /**
     * Returns the kind of error.
     *
     * @return the kind of error
     */
    public Reason getReason() {
        return reason;
    }
}