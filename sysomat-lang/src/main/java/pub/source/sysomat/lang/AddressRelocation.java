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

import java.util.Objects;

/**
 * Describes one address-dependent field in a program segment.
 *
 * <p>The offset is a byte offset within the segment identified by the
 * segment index, not a virtual address. {@link Kind#ADD_32} fields contain
 * a little-endian 32-bit value to which a relocation delta is added.
 * {@link Kind#UNSUPPORTED} records address-dependent expressions that
 * cannot be relocated safely, for example because their width or algebra
 * does not permit a simple delta adjustment.</p>
 */
public final class AddressRelocation {

    /** The kind of adjustment needed by an address-dependent field. */
    public enum Kind {
        /** Add the relocation delta to a little-endian 32-bit word. */
        ADD_32,
        /** The address-dependent field cannot be relocated safely. */
        UNSUPPORTED
    }

    private final int segmentIndex;
    private final int offset;
    private final Kind kind;

    /**
     * Creates a relocation description.
     *
     * @param segmentIndex the zero-based index in the program segment list
     * @param offset the byte offset within that segment
     * @param kind the required relocation action
     * @throws IllegalArgumentException if {@code kind} is {@code null}
     */
    public AddressRelocation(int segmentIndex, int offset, Kind kind) {
        if (kind == null) {
            throw new IllegalArgumentException("relocation kind must not be null");
        }
        this.segmentIndex = segmentIndex;
        this.offset = offset;
        this.kind = kind;
    }

    /**
     * Returns the zero-based index of the segment containing the field.
     *
     * @return the segment index
     */
    public int getSegmentIndex() {
        return segmentIndex;
    }

    /**
     * Returns the field's byte offset within the indexed segment.
     *
     * @return the byte offset
     */
    public int getOffset() {
        return offset;
    }

    /**
     * Returns the action needed to relocate the field.
     *
     * @return the relocation kind
     */
    public Kind getKind() {
        return kind;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AddressRelocation)) {
            return false;
        }
        AddressRelocation that = (AddressRelocation) other;
        return segmentIndex == that.segmentIndex && offset == that.offset
                && kind == that.kind;
    }

    @Override
    public int hashCode() {
        return Objects.hash(segmentIndex, offset, kind);
    }

    @Override
    public String toString() {
        return "AddressRelocation[segment=" + segmentIndex + ", offset=" + offset
                + ", kind=" + kind + "]";
    }
}
