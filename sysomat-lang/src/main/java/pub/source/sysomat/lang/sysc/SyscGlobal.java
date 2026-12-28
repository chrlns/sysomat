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
package pub.source.sysomat.lang.sysc;

/**
 * A global variable declaration of the SysC stage 1 language, with an
 * optional initializer that must be a constant expression (task T6.2
 * checks this) and an optional user-shared storage class.
 */
public final class SyscGlobal {

    private final SyscType type;
    private final String name;
    private final SyscExpression initializer;
    private final boolean shared;
    private final int line;
    private final int column;

    /**
     * Creates a global variable declaration.
     *
     * @param type        the declared type, arrays allowed
     * @param name        the variable name
     * @param initializer the initializer or {@code null}
     * @param line        the one-based source line of the declaration
     * @param column      the one-based source column of the declaration
     */
    public SyscGlobal(SyscType type, String name, SyscExpression initializer, int line,
            int column) {
        this(type, name, initializer, false, line, column);
    }

    /**
     * Creates a global variable declaration with an explicit storage class.
     *
     * @param type        the declared type, arrays allowed
     * @param name        the variable name
     * @param initializer the initializer or {@code null}
     * @param shared      whether the variable lives in the user-shared page
     * @param line        the one-based source line of the declaration
     * @param column      the one-based source column of the declaration
     */
    public SyscGlobal(SyscType type, String name, SyscExpression initializer,
            boolean shared, int line, int column) {
        this.type = type;
        this.name = name;
        this.initializer = initializer;
        this.shared = shared;
        this.line = line;
        this.column = column;
    }

    /**
     * The declared type of the variable.
     *
     * @return the variable type, possibly an array type
     */
    public SyscType getType() {
        return type;
    }

    /**
     * The name of the variable.
     *
     * @return the variable name
     */
    public String getName() {
        return name;
    }

    /**
     * The initializer of the declaration.
     *
     * @return the initializer expression, or {@code null} when absent
     */
    public SyscExpression getInitializer() {
        return initializer;
    }

    /**
     * Returns whether this variable lives in the user-shared page.
     *
     * @return {@code true} for a {@code __shared} declaration
     */
    public boolean isShared() {
        return shared;
    }

    /**
     * The one-based source line of the declaration.
     *
     * @return the source line
     */
    public int getLine() {
        return line;
    }

    /**
     * The one-based source column of the declaration.
     *
     * @return the source column
     */
    public int getColumn() {
        return column;
    }
}
