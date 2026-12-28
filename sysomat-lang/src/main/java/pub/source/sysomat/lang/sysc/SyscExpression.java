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

import java.util.List;

/**
 * An expression of the SysC stage 1 language. The concrete node
 * classes are nested static classes of this abstract base
 * (AGENTS.md forbids records and sealed types in the public API of
 * the lang module).
 *
 * <p>Nodes are produced by {@link SyscParser} and carry no type or
 * position information; the semantic analysis of task T6.2 works on
 * a parallel scope and reports errors with positions from the tokens.
 * For diagnostics the parser additionally stores the source line of
 * every expression via {@link #setLine(int)}.</p>
 */
public abstract class SyscExpression {

    /**
     * Creates the base of a concrete expression node.
     */
    public SyscExpression() {
    }

    private int line;
    private int column;
    private SyscType type;

    /**
     * The type this expression received during semantic analysis, or
     * {@code null} before the analysis ran. The code generator uses
     * it for character loads, pointer scaling and comparison
     * signedness.
     *
     * @return the analysis type, or {@code null} before {@link
     *         SyscAnalyzer#analyze(SyscUnit)} ran
     */
    public SyscType getAnalysisType() {
        return type;
    }

    /**
     * Sets the analysis type; called by {@link SyscAnalyzer} only.
     *
     * @param type the type computed by the semantic analysis
     */
    public void setAnalysisType(SyscType type) {
        this.type = type;
    }

    /**
     * The one-based source line of this expression, set by the parser
     * for error reporting and for the generated listing.
     *
     * @return the source line
     */
    public int getLine() {
        return line;
    }

    /**
     * Sets the source line; called by the parser only.
     *
     * @param line the one-based source line
     */
    public void setLine(int line) {
        this.line = line;
    }

    /**
     * The one-based source column of this expression.
     *
     * @return the source column
     */
    public int getColumn() {
        return column;
    }

    /**
     * Sets the source column; called by the parser only.
     *
     * @param column the one-based source column
     */
    public void setColumn(int column) {
        this.column = column;
    }

    /** An integer literal, value in 0 to 2^32-1. */
    public static final class NumberLiteral extends SyscExpression {
        private final long value;

        /**
         * Creates a number literal.
         *
         * @param value the literal value as an unsigned 32-bit pattern
         *        in a {@code long} (0 to 2^32-1)
         */
        public NumberLiteral(long value) {
            this.value = value;
        }

        /**
         * The value of the literal.
         *
         * @return the value as an unsigned 32-bit pattern in a {@code long}
         */
        public long getValue() {
            return value;
        }
    }

    /** A character literal, value in 0 to 255. */
    public static final class CharLiteral extends SyscExpression {
        private final char value;

        /**
         * Creates a character literal.
         *
         * @param value the character value (0 to 255)
         */
        public CharLiteral(char value) {
            this.value = value;
        }

        /**
         * The value of the literal.
         *
         * @return the character value
         */
        public char getValue() {
            return value;
        }
    }

    /** A string literal; the semantic analysis stores its bytes in .data. */
    public static final class StringLiteral extends SyscExpression {
        private final String value;

        /**
         * Creates a string literal.
         *
         * @param value the string content without the surrounding quotes
         */
        public StringLiteral(String value) {
            this.value = value;
        }

        /**
         * The content of the literal.
         *
         * @return the string content without the surrounding quotes
         */
        public String getValue() {
            return value;
        }
    }

    /** A reference to a variable or parameter by name. */
    public static final class Variable extends SyscExpression {
        private final String name;

        /**
         * Creates a variable reference.
         *
         * @param name the name of the variable or parameter
         */
        public Variable(String name) {
            this.name = name;
        }

        /**
         * The referenced name.
         *
         * @return the variable or parameter name
         */
        public String getName() {
            return name;
        }
    }

    /** A call of a function or of a function pointer variable. */
    public static final class Call extends SyscExpression {
        private final String name;
        private final List<SyscExpression> arguments;

        /**
         * Creates a function call.
         *
         * @param name      the name of the called function
         * @param arguments the argument expressions in source order
         */
        public Call(String name, List<SyscExpression> arguments) {
            this.name = name;
            this.arguments = arguments;
        }

        /**
         * The name of the called function.
         *
         * @return the function name
         */
        public String getName() {
            return name;
        }

        /**
         * The arguments of the call.
         *
         * @return the argument expressions in source order, possibly empty
         */
        public List<SyscExpression> getArguments() {
            return arguments;
        }
    }

    /** The unary operators of the language. */
    public enum UnaryOp {
        /** Logical negation. */
        NOT,
        /** Arithmetic negation. */
        NEG,
        /** Bitwise complement. */
        COMPLEMENT,
        /** Pointer dereference. */
        DEREF,
        /** Address-of. */
        ADDRESS
    }

    /** A unary expression. */
    public static final class Unary extends SyscExpression {
        private final UnaryOp op;
        private final SyscExpression operand;

        /**
         * Creates a unary expression.
         *
         * @param op      the unary operator
         * @param operand the operand expression
         */
        public Unary(UnaryOp op, SyscExpression operand) {
            this.op = op;
            this.operand = operand;
        }

        /**
         * The unary operator of this expression.
         *
         * @return the operator
         */
        public UnaryOp getOp() {
            return op;
        }

        /**
         * The operand of the operator.
         *
         * @return the operand expression
         */
        public SyscExpression getOperand() {
            return operand;
        }
    }

    /** The binary operators of the language. */
    public enum BinaryOp {
        /** Addition. */
        ADD,
        /** Subtraction. */
        SUB,
        /** Multiplication. */
        MUL,
        /** Signed or unsigned division, according to the operand type. */
        DIV,
        /** Signed or unsigned remainder, according to the operand type. */
        MOD,
        /** Equality test. */
        EQ,
        /** Inequality test. */
        NE,
        /** Less-than test. */
        LT,
        /** Less-than-or-equal test. */
        LE,
        /** Greater-than test. */
        GT,
        /** Greater-than-or-equal test. */
        GE,
        /** Logical AND with short-circuit evaluation. */
        LOGIC_AND,
        /** Logical OR with short-circuit evaluation. */
        LOGIC_OR,
        /** Bitwise AND. */
        BIT_AND,
        /** Bitwise OR. */
        BIT_OR,
        /** Bitwise XOR. */
        BIT_XOR
    }

    /** A binary expression. */
    public static final class Binary extends SyscExpression {
        private final BinaryOp op;
        private final SyscExpression left;
        private final SyscExpression right;

        /**
         * Creates a binary expression.
         *
         * @param op    the binary operator
         * @param left  the left operand
         * @param right the right operand
         */
        public Binary(BinaryOp op, SyscExpression left, SyscExpression right) {
            this.op = op;
            this.left = left;
            this.right = right;
        }

        /**
         * The binary operator of this expression.
         *
         * @return the operator
         */
        public BinaryOp getOp() {
            return op;
        }

        /**
         * The left operand.
         *
         * @return the left operand expression
         */
        public SyscExpression getLeft() {
            return left;
        }

        /**
         * The right operand.
         *
         * @return the right operand expression
         */
        public SyscExpression getRight() {
            return right;
        }
    }

    /** An assignment {@code target = value}; the target is an lvalue. */
    public static final class Assign extends SyscExpression {
        private final SyscExpression target;
        private final SyscExpression value;

        /**
         * Creates an assignment.
         *
         * @param target the lvalue target of the assignment
         * @param value  the assigned value expression
         */
        public Assign(SyscExpression target, SyscExpression value) {
            this.target = target;
            this.value = value;
        }

        /**
         * The target of the assignment.
         *
         * @return the lvalue target expression
         */
        public SyscExpression getTarget() {
            return target;
        }

        /**
         * The assigned value.
         *
         * @return the value expression
         */
        public SyscExpression getValue() {
            return value;
        }
    }

    /** A struct field access {@code base.field}. */
    public static final class FieldAccess extends SyscExpression {
        private final SyscExpression base;
        private final String fieldName;

        /**
         * Creates a field access.
         *
         * @param base      the struct value expression
         * @param fieldName the accessed field name
         */
        public FieldAccess(SyscExpression base, String fieldName) {
            this.base = base;
            this.fieldName = fieldName;
        }

        /**
         * The base expression of the field access.
         *
         * @return the struct value expression
         */
        public SyscExpression getBase() {
            return base;
        }

        /**
         * The name of the accessed field.
         *
         * @return the accessed field name
         */
        public String getFieldName() {
            return fieldName;
        }
    }

    /** An index expression {@code base[index]}, used for arrays and pointers. */
    public static final class Index extends SyscExpression {
        private final SyscExpression base;
        private final SyscExpression index;

        /**
         * Creates an index expression.
         *
         * @param base  the array or pointer base expression
         * @param index the index expression
         */
        public Index(SyscExpression base, SyscExpression index) {
            this.base = base;
            this.index = index;
        }

        /**
         * The base of the index expression.
         *
         * @return the array or pointer base expression
         */
        public SyscExpression getBase() {
            return base;
        }

        /**
         * The index of the index expression.
         *
         * @return the index expression
         */
        public SyscExpression getIndex() {
            return index;
        }
    }
}
