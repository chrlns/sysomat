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

import java.util.Objects;

/**
 * A SysC type reference: {@code void}, {@code char}, {@code int},
 * the strict 32-bit unsigned {@code u32}, named structs, pointers,
 * and one-dimensional arrays. Structs have scalar or pointer fields;
 * there are no struct methods or floats.
 *
 * <p>An array is a type with a non-negative {@link #getArraySize()};
 * a pointer is a {@link Kind#POINTER} type with an element type. Both
 * are only legal in declarations, {@code void} only as a function
 * return type.</p>
 */
public final class SyscType {

    /** The base kinds of the type system. */
    public enum Kind {
        /** The empty type, only as function return type. */
        VOID,
        /** One byte, values 0 to 255. */
        CHAR,
        /** Four bytes, signed. */
        INT,
        /** Four bytes, strict unsigned arithmetic and comparisons. */
        U32,
        /** A named struct with a {@link SyscStruct} layout. */
        STRUCT,
        /** A pointer; the pointed-to type is {@link SyscType#getElementType()}. */
        POINTER
    }

    private final Kind kind;
    private final SyscType elementType;
    private final int arraySize;
    private final SyscStruct struct;

    private SyscType(Kind kind, SyscType elementType, int arraySize) {
        this(kind, elementType, arraySize, null);
    }

    private SyscType(Kind kind, SyscType elementType, int arraySize, SyscStruct struct) {
        this.kind = kind;
        this.elementType = elementType;
        this.arraySize = arraySize;
        this.struct = struct;
    }

    /**
     * A {@code void}, {@code char}, {@code int} or {@code u32} type.
     *
     * @param kind the base kind, not {@link Kind#POINTER} or {@link Kind#STRUCT}
     * @return the type for the given base kind
     * @throws IllegalArgumentException if {@code kind} is
     *         {@link Kind#POINTER} or {@link Kind#STRUCT}; pointer types are
     *         created with {@link #pointerTo(SyscType)} and struct types with
     *         {@link #ofStruct(SyscStruct)}
     */
    public static SyscType of(Kind kind) {
        if (kind == Kind.POINTER) {
            throw new IllegalArgumentException("pointer type needs an element type");
        }
        if (kind == Kind.STRUCT) {
            throw new IllegalArgumentException("struct type needs declaration metadata");
        }
        return new SyscType(kind, null, -1);
    }

    /**
     * A type referring to a named struct declaration.
     *
     * @param struct the struct declaration and layout
     * @return the struct type
     */
    public static SyscType ofStruct(SyscStruct struct) {
        return new SyscType(Kind.STRUCT, null, -1,
                Objects.requireNonNull(struct, "struct"));
    }

    /**
     * Returns the struct declaration for a struct type.
     *
     * @return the struct metadata, or {@code null} for other types
     */
    public SyscStruct getStruct() {
        return struct;
    }

    /**
     * A pointer to {@code elementType}.
     *
     * @param elementType the pointed-to type, not {@code null}
     * @return a pointer type with the given element type
     */
    public static SyscType pointerTo(SyscType elementType) {
        return new SyscType(Kind.POINTER, elementType, -1);
    }

    /**
     * A copy of this type with an array size; kind and element type
     * stay the same.
     *
     * @param size the number of elements, must not be negative
     * @return an array type based on this type
     * @throws IllegalArgumentException if {@code size} is negative
     */
    public SyscType arrayOf(int size) {
        if (size < 0) {
            throw new IllegalArgumentException("array size must not be negative");
        }
        return new SyscType(kind, elementType, size, struct);
    }

    /**
     * The base kind of this type. An array type reports the kind of
     * its elements.
     *
     * @return the kind of this type
     */
    public Kind getKind() {
        return kind;
    }

    /**
     * The pointed-to type of a pointer, or {@code null} for the base
     * kinds.
     *
     * @return the element type of a pointer type, or {@code null}
     */
    public SyscType getElementType() {
        return elementType;
    }

    /**
     * The array size, or {@code -1} if this is not an array type.
     *
     * @return the number of elements, or {@code -1} for non-arrays
     */
    public int getArraySize() {
        return arraySize;
    }

    /**
     * Whether this is an array type.
     *
     * @return {@code true} when an array size was set
     */
    public boolean isArray() {
        return arraySize >= 0;
    }

    /**
     * The type of the elements of an array. For a non-array this is
     * the type itself.
     *
     * @return the element type of an array, this type otherwise
     */
    public SyscType arrayElement() {
        if (!isArray()) {
            return this;
        }
        if (kind == Kind.POINTER) {
            return new SyscType(Kind.POINTER, elementType, -1);
        }
        if (kind == Kind.STRUCT) {
            return ofStruct(struct);
        }
        return of(kind);
    }

    /**
     * The type an array expression decays to: a pointer to its first
     * element. For a non-array this is the type itself.
     *
     * @return a pointer to the first element for arrays, this type
     *         otherwise
     */
    public SyscType decayed() {
        if (!isArray()) {
            return this;
        }
        return pointerTo(arrayElement());
    }

    /**
     * The size in bytes of one scalar or struct value, or of one element
     * when this is an array type.
     *
     * @return 1 for {@code char}, 4 for {@code int}, {@code u32} and
     *         pointers, the declared size for structs, and 0 for {@code void}
     */
    public int byteSize() {
        switch (kind) {
            case CHAR:
                return 1;
            case INT:
            case U32:
            case POINTER:
                return 4;
            case STRUCT:
                return struct.byteSize();
            case VOID:
            default:
                return 0;
        }
    }

    /**
     * A human-readable type name, for example {@code char*} or
     * {@code int[10]}.
     *
     * @return the type name
     */
    public String describe() {
        if (isArray()) {
            return baseDescribe() + "[" + arraySize + "]";
        }
        return baseDescribe();
    }

    private String baseDescribe() {
        switch (kind) {
            case VOID:
                return "void";
            case CHAR:
                return "char";
            case INT:
                return "int";
            case U32:
                return "u32";
            case STRUCT:
                return "struct " + struct.getName();
            case POINTER:
            default:
                return elementType.baseDescribe() + "*";
        }
    }

    /**
     * The human-readable type name; same as {@link #describe()}.
     *
     * @return the type name
     */
    @Override
    public String toString() {
        return describe();
    }

    /**
     * Two types are equal when kind, array size and element type
     * (recursively) are equal.
     *
     * @param other the object to compare with
     * @return {@code true} when {@code other} is a {@code SyscType}
     *         equal to this one
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SyscType)) {
            return false;
        }
        SyscType that = (SyscType) other;
        return kind == that.kind
                && arraySize == that.arraySize
                && Objects.equals(elementType, that.elementType)
                && Objects.equals(structName(), that.structName());
    }

    /**
     * A hash code consistent with {@link #equals(Object)}.
     *
     * @return the hash code of this type
     */
    @Override
    public int hashCode() {
        return Objects.hash(kind, elementType, arraySize, structName());
    }

    private String structName() {
        return struct == null ? null : struct.getName();
    }
}
