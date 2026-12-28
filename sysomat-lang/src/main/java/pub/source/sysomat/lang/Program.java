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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The result of the assembler (task T4.1): the segments of a program,
 * the entry address, the symbol table, relocation metadata and the
 * symbolic listing.
 */
public final class Program {

    private final List<Segment> segments;
    private final int entryAddress;
    private final Map<String, Integer> symbols;
    private final Listing listing;
    private final List<AddressRelocation> relocations;
    private final Set<String> addressSymbols;
    private final Set<String> unsupportedSymbols;

    /**
     * Creates a new program without relocation metadata.
     *
     * <p>This compatibility constructor delegates to the full constructor
     * with empty relocation and symbol-kind collections.</p>
     *
     * @param segments the program segments, in layout order
     * @param entryAddress the virtual address the machine starts at
     * @param symbols label and constant names to virtual addresses;
     *            the map is copied
     * @param listing the symbolic listing; may be {@code null} for a
     *            program that was read from a binary
     * @throws IllegalArgumentException if the arguments are invalid
     */
    public Program(List<Segment> segments, int entryAddress,
            Map<String, Integer> symbols, Listing listing) {
        this(segments, entryAddress, symbols, listing,
                Collections.emptyList(), Collections.emptySet());
    }

    /**
     * Creates a new program with relocation metadata and no unsupported
     * address-symbol kinds.
     *
     * <p>All collections are defensively copied. Address symbols must name
     * entries in {@code symbols}. Relocation bounds and the complete set of
     * ranges are checked immediately; duplicate and overlapping fields are
     * rejected because applying them would be order-dependent.</p>
     *
     * @param segments the program segments, in layout order
     * @param entryAddress the virtual address the machine starts at
     * @param symbols label and constant names to values; the map is copied
     * @param listing the symbolic listing; may be {@code null}
     * @param relocations address-dependent fields, in assembly order
     * @param addressSymbols labels and address-valued {@code equ} symbols
     * @throws IllegalArgumentException if an argument or collection element
     *         is invalid
     */
    public Program(List<Segment> segments, int entryAddress,
            Map<String, Integer> symbols, Listing listing,
            List<AddressRelocation> relocations, Set<String> addressSymbols) {
        this(segments, entryAddress, symbols, listing, relocations,
                addressSymbols, Collections.emptySet());
    }

    /**
     * Creates a program with complete address-symbol metadata.
     *
     * @param segments the program segments, in layout order
     * @param entryAddress the virtual address the machine starts at
     * @param symbols label and constant names to values; the map is copied
     * @param listing the symbolic listing; may be {@code null}
     * @param relocations address-dependent fields, in assembly order
     * @param addressSymbols labels and linearly address-valued symbols
     * @param unsupportedSymbols symbols with non-linear address algebra
     * @throws IllegalArgumentException if an argument or collection element
     *         is invalid
     */
    public Program(List<Segment> segments, int entryAddress,
            Map<String, Integer> symbols, Listing listing,
            List<AddressRelocation> relocations, Set<String> addressSymbols,
            Set<String> unsupportedSymbols) {
        if (segments == null || segments.isEmpty()) {
            throw new IllegalArgumentException("a program needs at least one segment");
        }
        if (symbols == null) {
            throw new IllegalArgumentException("symbols must not be null");
        }
        if (relocations == null) {
            throw new IllegalArgumentException("relocations must not be null");
        }
        if (addressSymbols == null) {
            throw new IllegalArgumentException("address symbols must not be null");
        }
        if (unsupportedSymbols == null) {
            throw new IllegalArgumentException("unsupported symbols must not be null");
        }
        List<Segment> segmentCopy = new ArrayList<>(segments.size());
        for (Segment segment : segments) {
            if (segment == null) {
                throw new IllegalArgumentException("segments must not contain null");
            }
            segmentCopy.add(segment);
        }
        Map<String, Integer> symbolCopy = new HashMap<>();
        for (Map.Entry<String, Integer> symbol : symbols.entrySet()) {
            if (symbol.getKey() == null || symbol.getKey().isEmpty()
                    || symbol.getValue() == null) {
                throw new IllegalArgumentException("symbol names and values must be present");
            }
            symbolCopy.put(symbol.getKey(), symbol.getValue());
        }
        List<AddressRelocation> relocationCopy = new ArrayList<>(relocations.size());
        for (AddressRelocation relocation : relocations) {
            if (relocation == null) {
                throw new IllegalArgumentException("relocations must not contain null");
            }
            relocationCopy.add(relocation);
        }
        validateRelocations(segmentCopy, relocationCopy);
        Set<String> addressSymbolCopy = new LinkedHashSet<>();
        for (String name : addressSymbols) {
            if (name == null || !symbolCopy.containsKey(name)) {
                throw new IllegalArgumentException(
                        "address symbol is not present in the symbol table: " + name);
            }
            addressSymbolCopy.add(name);
        }
        Set<String> unsupportedSymbolCopy = new LinkedHashSet<>();
        for (String name : unsupportedSymbols) {
            if (name == null || !symbolCopy.containsKey(name)
                    || addressSymbolCopy.contains(name)) {
                throw new IllegalArgumentException(
                        "invalid unsupported address symbol: " + name);
            }
            unsupportedSymbolCopy.add(name);
        }
        this.segments = Collections.unmodifiableList(segmentCopy);
        this.entryAddress = entryAddress;
        this.symbols = Collections.unmodifiableMap(symbolCopy);
        this.listing = listing;
        this.relocations = Collections.unmodifiableList(relocationCopy);
        this.addressSymbols = Collections.unmodifiableSet(addressSymbolCopy);
        this.unsupportedSymbols = Collections.unmodifiableSet(unsupportedSymbolCopy);
    }

    /**
     * Returns the segments of the program.
     *
     * @return the segments, in layout order
     */
    public List<Segment> getSegments() {
        return segments;
    }

    /**
     * Returns the address the machine starts executing at.
     *
     * @return the virtual address the machine starts at
     */
    public int getEntryAddress() {
        return entryAddress;
    }

    /**
     * Returns the symbol table of the program.
     *
     * @return the symbol table, an unmodifiable view
     */
    public Map<String, Integer> getSymbols() {
        return symbols;
    }

    /**
     * Returns the symbolic listing of the program.
     *
     * @return the symbolic listing, or {@code null} when the program
     *         was read from a binary
     */
    public Listing getListing() {
        return listing;
    }

    /**
     * Returns the address-dependent fields in the program segments.
     *
     * @return an unmodifiable list of relocations, in assembly order
     */
    public List<AddressRelocation> getRelocations() {
        return relocations;
    }

    /**
     * Returns labels and {@code equ} symbols whose values move linearly with
     * the image base.
     *
     * @return an unmodifiable set of linearly address-valued symbol names
     */
    public Set<String> getAddressSymbols() {
        return addressSymbols;
    }

    /**
     * Returns symbols whose address algebra cannot be adjusted by one delta.
     * They remain valid in a fixed-address image but dynamic relocation and
     * symbol resolution through a module handle reject them.
     *
     * @return an unmodifiable set of unsupported address-symbol names
     */
    public Set<String> getUnsupportedSymbols() {
        return unsupportedSymbols;
    }

    /**
     * Finds a segment of the program by its name.
     *
     * @param name the segment name
     * @return the segment with that name, or {@code null}
     */
    public Segment getSegment(String name) {
        for (Segment segment : segments) {
            if (segment.getName().equals(name)) {
                return segment;
            }
        }
        return null;
    }

    /**
     * Returns a copy of this program relocated by a uniform address delta.
     *
     * <p>Segment addresses, the entry point, address-valued symbols and all
     * {@link AddressRelocation.Kind#ADD_32} words are adjusted. Relative
     * displacements and numeric constants have no relocation entries and
     * therefore remain unchanged. The relocation metadata itself is
     * preserved. Assembler-generated listings are relocated along with
     * their bytes where a listing line can be mapped to a segment.</p>
     *
     * @param delta the amount added to every virtual address
     * @return the relocated program
     * @throws IllegalArgumentException if any relocation is unsupported,
     *         its segment index or byte range is out of bounds, or the
     *         program contains a fixed user-shared segment
     */
    Program relocate(int delta) {
        for (Segment segment : segments) {
            if ((segment.getFlags() & Segment.FLAG_SHARED) != 0) {
                throw new IllegalArgumentException(
                        "a user-shared segment cannot be relocated");
            }
        }
        validateRelocations(segments, relocations);
        for (AddressRelocation relocation : relocations) {
            if (relocation.getKind() == AddressRelocation.Kind.UNSUPPORTED) {
                throw new IllegalArgumentException(
                        "program contains an unsupported address relocation at segment "
                                + relocation.getSegmentIndex() + ", offset "
                                + relocation.getOffset());
            }
        }

        List<byte[]> segmentData = new ArrayList<>(segments.size());
        for (Segment segment : segments) {
            segmentData.add(segment.getData());
        }
        for (AddressRelocation relocation : relocations) {
            byte[] data = segmentData.get(relocation.getSegmentIndex());
            int offset = relocation.getOffset();
            putInt(data, offset, getInt(data, offset) + delta);
        }

        List<Segment> relocatedSegments = new ArrayList<>(segments.size());
        for (int i = 0; i < segments.size(); i++) {
            Segment segment = segments.get(i);
            relocatedSegments.add(new Segment(segment.getName(),
                    segment.getVirtualAddress() + delta, segment.getFlags(),
                    segmentData.get(i)));
        }
        Map<String, Integer> relocatedSymbols = new HashMap<>();
        for (String name : symbols.keySet()) {
            relocatedSymbols.put(name, relocateSymbol(name, delta));
        }
        return new Program(relocatedSegments, entryAddress + delta, relocatedSymbols,
                relocateListing(delta), relocations, addressSymbols,
                unsupportedSymbols);
    }

    /**
     * Resolves a symbol after a uniform relocation without changing this
     * program. Numeric constants are returned unchanged.
     *
     * @param name the symbol name
     * @param delta the amount added to an address-valued symbol
     * @return the relocated address or the unchanged numeric value
     * @throws IllegalArgumentException if the symbol is unknown or uses
     *         unsupported address algebra
     */
    int relocateSymbol(String name, int delta) {
        if (name == null || !symbols.containsKey(name)) {
            throw new IllegalArgumentException("unknown symbol '" + name + "'");
        }
        if (unsupportedSymbols.contains(name)) {
            throw new IllegalArgumentException(
                    "symbol uses unsupported address algebra: " + name);
        }
        int value = symbols.get(name);
        return addressSymbols.contains(name) ? value + delta : value;
    }

    /**
     * Validates bounds and proves that no two fields share a byte. The check
     * is shared by program construction, relocation and binary persistence.
     */
    static void validateRelocations(List<Segment> segments,
            List<AddressRelocation> relocations) {
        for (AddressRelocation relocation : relocations) {
            if (relocation == null) {
                throw new IllegalArgumentException(
                        "relocations must not contain null");
            }
            int segmentIndex = relocation.getSegmentIndex();
            int offset = relocation.getOffset();
            if (segmentIndex < 0 || segmentIndex >= segments.size()) {
                throw new IllegalArgumentException(
                        "relocation segment index out of bounds: " + segmentIndex);
            }
            long end = (long) offset + relocationWidth(relocation);
            if (offset < 0 || end > segments.get(segmentIndex).getSize()) {
                throw new IllegalArgumentException(
                        "relocation offset out of bounds: "
                                + segmentIndex + ":" + offset);
            }
        }
        List<AddressRelocation> ordered = new ArrayList<>(relocations);
        ordered.sort((left, right) -> {
            int segment = Integer.compare(left.getSegmentIndex(),
                    right.getSegmentIndex());
            return segment != 0 ? segment
                    : Integer.compare(left.getOffset(), right.getOffset());
        });
        AddressRelocation previous = null;
        long previousEnd = -1;
        for (AddressRelocation relocation : ordered) {
            if (previous != null
                    && previous.getSegmentIndex() == relocation.getSegmentIndex()
                    && previousEnd > relocation.getOffset()) {
                throw new IllegalArgumentException(
                        "duplicate or overlapping relocations at segment "
                                + relocation.getSegmentIndex() + ", offset "
                                + relocation.getOffset());
            }
            previous = relocation;
            previousEnd = (long) relocation.getOffset()
                    + relocationWidth(relocation);
        }
    }

    /** Returns the number of bytes occupied by one relocation record. */
    private static int relocationWidth(AddressRelocation relocation) {
        return relocation.getKind() == AddressRelocation.Kind.ADD_32
                ? Integer.BYTES : 1;
    }

    private Listing relocateListing(int delta) {
        if (listing == null) {
            return null;
        }
        List<ListingLine> relocated = new ArrayList<>(listing.size());
        for (ListingLine line : listing.getLines()) {
            String text = line.getText();
            String equName = equName(text);
            boolean numericEqu = equName != null && !addressSymbols.contains(equName);
            int address = numericEqu ? line.getAddress() : line.getAddress() + delta;
            byte[] bytes = line.getBytes();
            boolean relocatedData = false;
            if (bytes != null) {
                int segmentIndex = findLineSegment(line.getAddress(), bytes.length);
                if (segmentIndex >= 0) {
                    int lineOffset = (int) (Integer.toUnsignedLong(line.getAddress())
                            - Integer.toUnsignedLong(
                                    segments.get(segmentIndex).getVirtualAddress()));
                    for (AddressRelocation relocation : relocations) {
                        if (relocation.getSegmentIndex() != segmentIndex) {
                            continue;
                        }
                        int fieldOffset = relocation.getOffset() - lineOffset;
                        if (fieldOffset >= 0 && fieldOffset <= bytes.length - Integer.BYTES) {
                            putInt(bytes, fieldOffset, getInt(bytes, fieldOffset) + delta);
                            relocatedData = true;
                        }
                    }
                }
            }
            if (equName != null && !numericEqu) {
                text = equName + " = " + hex(relocateSymbol(equName, delta));
            } else if (text.startsWith("org ")) {
                text = "org " + hex(address);
            } else if (relocatedData && isDdText(text)) {
                text = dataText(bytes);
            }
            relocated.add(new ListingLine(line.getSourceLine(), address, text, bytes));
        }
        return new Listing(relocated);
    }

    private int findLineSegment(int address, int length) {
        long unsignedAddress = Integer.toUnsignedLong(address);
        for (int i = 0; i < segments.size(); i++) {
            Segment segment = segments.get(i);
            long offset = unsignedAddress
                    - Integer.toUnsignedLong(segment.getVirtualAddress());
            if (offset >= 0 && offset + length <= segment.getSize()) {
                return i;
            }
        }
        return -1;
    }

    private String equName(String text) {
        int separator = text.indexOf(" = ");
        if (separator <= 0) {
            return null;
        }
        String name = text.substring(0, separator);
        return symbols.containsKey(name) ? name : null;
    }

    private static boolean isDdText(String text) {
        return text.matches("dd0x[0-9a-f]+(, 0x[0-9a-f]+)*");
    }

    private static String dataText(byte[] bytes) {
        StringBuilder text = new StringBuilder("dd");
        for (int offset = 0; offset < bytes.length; offset += Integer.BYTES) {
            if (offset > 0) {
                text.append(", ");
            }
            text.append(hex(getInt(bytes, offset)));
        }
        return text.toString();
    }

    private static String hex(int value) {
        return "0x" + Integer.toHexString(value);
    }

    private static int getInt(byte[] source, int offset) {
        return (source[offset] & 0xFF)
                | (source[offset + 1] & 0xFF) << 8
                | (source[offset + 2] & 0xFF) << 16
                | (source[offset + 3] & 0xFF) << 24;
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
        target[offset + 3] = (byte) (value >>> 24);
    }
}
