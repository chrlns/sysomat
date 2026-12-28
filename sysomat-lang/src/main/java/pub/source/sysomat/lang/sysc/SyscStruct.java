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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A named SysC struct declaration and its storage layout.
 *
 * <p>The deliberately small struct subset has scalar or pointer fields,
 * no arrays, no nested struct values, and no methods. Fields are aligned
 * to their natural size and the complete struct is aligned to its largest
 * field alignment. This makes offsets deterministic for globals, locals,
 * arrays, and pointers alike.</p>
 */
public final class SyscStruct {

    /** One field declaration of a struct. */
    public static final class Field {
        private final SyscType type;
        private final String name;
        private final int line;
        private final int column;

        /**
         * Creates a field declaration.
         *
         * @param type the field type, scalar or pointer
         * @param name the field name
         * @param line the one-based source line
         * @param column the one-based source column
         */
        public Field(SyscType type, String name, int line, int column) {
            this.type = Objects.requireNonNull(type, "type");
            this.name = Objects.requireNonNull(name, "name");
            this.line = line;
            this.column = column;
        }

        /**
         * The declared type of the field.
         *
         * @return the declared field type
         */
        public SyscType getType() {
            return type;
        }

        /**
         * The declared name of the field.
         *
         * @return the field name
         */
        public String getName() {
            return name;
        }

        /**
         * The one-based source line of the field declaration.
         *
         * @return the one-based source line
         */
        public int getLine() {
            return line;
        }

        /**
         * The one-based source column of the field declaration.
         *
         * @return the one-based source column
         */
        public int getColumn() {
            return column;
        }
    }

    private final String name;
    private final List<Field> fields;
    private final Map<String, Integer> offsets;
    private final int byteSize;
    private final int alignment;
    private final int line;
    private final int column;

    /**
     * Creates a struct declaration and computes its layout.
     *
     * @param name the struct tag
     * @param fields the fields in declaration order, at least one
     * @param line the one-based source line of the declaration
     * @param column the one-based source column of the declaration
     * @throws IllegalArgumentException if a field is invalid or duplicated
     */
    public SyscStruct(String name, List<Field> fields, int line, int column) {
        this.name = Objects.requireNonNull(name, "name");
        if (fields == null || fields.isEmpty()) {
            throw new IllegalArgumentException("struct must contain at least one field");
        }
        this.fields = Collections.unmodifiableList(new ArrayList<>(fields));
        this.line = line;
        this.column = column;
        Map<String, Integer> fieldOffsets = new LinkedHashMap<>();
        int offset = 0;
        int structAlignment = 1;
        for (Field field : this.fields) {
            SyscType type = field.getType();
            if (type.isArray() || type.getKind() == SyscType.Kind.STRUCT
                    || type.getKind() == SyscType.Kind.VOID) {
                throw new IllegalArgumentException(
                        "struct fields must be scalar or pointer values");
            }
            if (fieldOffsets.containsKey(field.getName())) {
                throw new IllegalArgumentException(
                        "duplicate struct field '" + field.getName() + "'");
            }
            int fieldAlignment = type.byteSize();
            offset = align(offset, fieldAlignment);
            fieldOffsets.put(field.getName(), offset);
            offset += type.byteSize();
            structAlignment = Math.max(structAlignment, fieldAlignment);
        }
        this.offsets = Collections.unmodifiableMap(fieldOffsets);
        this.alignment = structAlignment;
        this.byteSize = align(offset, structAlignment);
    }

    /**
     * The tag of the struct declaration.
     *
     * @return the struct tag
     */
    public String getName() {
        return name;
    }

    /**
     * The fields of the struct in declaration order.
     *
     * @return the fields in declaration order
     */
    public List<Field> getFields() {
        return fields;
    }

    /**
     * Looks up a field.
     *
     * @param fieldName the field name
     * @return the field, or {@code null} when it is not declared
     */
    public Field getField(String fieldName) {
        for (Field field : fields) {
            if (field.getName().equals(fieldName)) {
                return field;
            }
        }
        return null;
    }

    /**
     * Returns the byte offset of a field from the struct base.
     *
     * @param fieldName the field name
     * @return the non-negative byte offset
     * @throws IllegalArgumentException if the field is not declared
     */
    public int getOffset(String fieldName) {
        Integer offset = offsets.get(fieldName);
        if (offset == null) {
            throw new IllegalArgumentException("unknown struct field '" + fieldName + "'");
        }
        return offset;
    }

    /**
     * The complete size of the struct, including tail padding.
     *
     * @return the complete struct size in bytes, including tail padding
     */
    public int byteSize() {
        return byteSize;
    }

    /**
     * The alignment of the complete struct.
     *
     * @return the struct alignment in bytes
     */
    public int alignment() {
        return alignment;
    }

    /**
     * The one-based source line of the struct declaration.
     *
     * @return the one-based source line of the declaration
     */
    public int getLine() {
        return line;
    }

    /**
     * The one-based source column of the struct declaration.
     *
     * @return the one-based source column of the declaration
     */
    public int getColumn() {
        return column;
    }

    private static int align(int value, int alignment) {
        return ((value + alignment - 1) / alignment) * alignment;
    }
}
