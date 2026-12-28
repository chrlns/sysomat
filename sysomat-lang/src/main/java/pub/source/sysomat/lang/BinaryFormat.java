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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The binary program format: magic {@code SYSO}, version, entry address,
 * a segment list and, in version 2, relocation and symbol metadata. All
 * multi-byte values are little endian and all strings are UTF-8.
 *
 * <pre>
 * Offset  Size  Content
 * 0       4     magic 'S' 'Y' 'S' 'O'
 * 4       4     format version (2)
 * 8       4     entry address
 * 12      4     segment count
 * then per segment:
 *         4     virtual address
 *         4     size in bytes
 *         4     flags (Segment.FLAG_*)
 *         size  data
 * then, for version 2 only:
 *         4     relocation count
 * then per relocation:
 *         4     segment index
 *         4     byte offset within the segment
 *         4     kind (0 = ADD_32, 1 = UNSUPPORTED)
 * then:
 *         4     symbol count
 * then per symbol:
 *         4     UTF-8 name length
 *         length name bytes
 *         4     symbol value
 * then:
 *         4     address-symbol count
 * then per address symbol:
 *         4     UTF-8 name length
 *         length name bytes
 * then:
 *         4     unsupported-symbol count
 * then per unsupported symbol:
 *         4     UTF-8 name length
 *         length name bytes
 * </pre>
 *
 * <p>{@link #write} always emits version 2, including for programs without
 * metadata, so symbol tables survive snapshot round trips consistently.
 * {@link #read} accepts both version 2 and legacy version 1. Version 1 ends
 * after the segment list and retains its original behavior: empty symbols,
 * empty relocation metadata, an empty listing, and ignored trailing bytes.
 * Version 2 rejects trailing bytes. Segment names and listings are not
 * persisted; segments read from either version are named
 * {@code .segment0}, {@code .segment1}, and so on. Segment flags are
 * persisted, so {@link Segment#FLAG_SHARED} preserves the user-shared
 * identity independently of the generic restored name.</p>
 */
public final class BinaryFormat {

    /** The current format version. */
    public static final int VERSION = 2;

    private static final int LEGACY_VERSION = 1;
    private static final int MAX_SEGMENTS = 64;
    private static final int SEGMENT_HEADER_SIZE = 12;
    private static final int RELOCATION_SIZE = 12;
    private static final int KIND_ADD_32 = 0;
    private static final int KIND_UNSUPPORTED = 1;

    // stored little endian, so the image starts with the bytes S Y S O
    private static final int MAGIC = ('O' << 24) | ('S' << 16) | ('Y' << 8) | 'S';
    private static final int HEADER_SIZE = 16;

    private BinaryFormat() {
    }

    /**
     * Serialises a program as a version 2 image.
     *
     * @param program the program
     * @return the binary image
     * @throws IllegalArgumentException if the program is {@code null}, its
     *         metadata is invalid, or the image would exceed the array size
     */
    public static byte[] write(Program program) {
        if (program == null) {
            throw new IllegalArgumentException("program must not be null");
        }
        List<Segment> segments = program.getSegments();
        if (segments.size() > MAX_SEGMENTS) {
            throw new IllegalArgumentException("implausible segment count: "
                    + segments.size());
        }
        List<AddressRelocation> relocations = program.getRelocations();
        Program.validateRelocations(segments, relocations);
        List<String> symbolNames = new ArrayList<>(program.getSymbols().keySet());
        Collections.sort(symbolNames);
        List<String> addressSymbolNames = new ArrayList<>(program.getAddressSymbols());
        Collections.sort(addressSymbolNames);
        List<String> unsupportedSymbolNames = new ArrayList<>(
                program.getUnsupportedSymbols());
        Collections.sort(unsupportedSymbolNames);

        long size = HEADER_SIZE;
        for (Segment segment : segments) {
            size += SEGMENT_HEADER_SIZE + (long) segment.getSize();
        }
        size += Integer.BYTES + (long) relocations.size() * RELOCATION_SIZE;
        size += Integer.BYTES;
        for (String name : symbolNames) {
            size += 2L * Integer.BYTES + utf8Length(name);
        }
        size += Integer.BYTES;
        for (String name : addressSymbolNames) {
            size += Integer.BYTES + utf8Length(name);
        }
        size += Integer.BYTES;
        for (String name : unsupportedSymbolNames) {
            size += Integer.BYTES + utf8Length(name);
        }
        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("program image is too large: " + size);
        }

        byte[] image = new byte[(int) size];
        putInt(image, 0, MAGIC);
        putInt(image, 4, VERSION);
        putInt(image, 8, program.getEntryAddress());
        putInt(image, 12, segments.size());
        int offset = HEADER_SIZE;
        for (Segment segment : segments) {
            putInt(image, offset, segment.getVirtualAddress());
            putInt(image, offset + 4, segment.getSize());
            putInt(image, offset + 8, segment.getFlags());
            byte[] data = segment.getData();
            System.arraycopy(data, 0, image, offset + SEGMENT_HEADER_SIZE, data.length);
            offset += SEGMENT_HEADER_SIZE + data.length;
        }

        putInt(image, offset, relocations.size());
        offset += Integer.BYTES;
        for (AddressRelocation relocation : relocations) {
            putInt(image, offset, relocation.getSegmentIndex());
            putInt(image, offset + 4, relocation.getOffset());
            putInt(image, offset + 8, relocation.getKind()
                    == AddressRelocation.Kind.ADD_32 ? KIND_ADD_32 : KIND_UNSUPPORTED);
            offset += RELOCATION_SIZE;
        }

        putInt(image, offset, symbolNames.size());
        offset += Integer.BYTES;
        for (String name : symbolNames) {
            offset = putString(image, offset, name);
            putInt(image, offset, program.getSymbols().get(name));
            offset += Integer.BYTES;
        }

        putInt(image, offset, addressSymbolNames.size());
        offset += Integer.BYTES;
        for (String name : addressSymbolNames) {
            offset = putString(image, offset, name);
        }
        putInt(image, offset, unsupportedSymbolNames.size());
        offset += Integer.BYTES;
        for (String name : unsupportedSymbolNames) {
            offset = putString(image, offset, name);
        }
        return image;
    }

    /**
     * Reads a version 1 or version 2 binary image.
     *
     * @param image the bytes produced by {@link #write}, or a legacy v1 image
     * @return the program; the listing is empty because it is not persisted
     * @throws BinaryFormatException if the image is malformed, truncated,
     *         has invalid metadata bounds, or a v2 image has trailing bytes
     */
    public static Program read(byte[] image) {
        if (image == null || image.length < HEADER_SIZE) {
            throw new BinaryFormatException("binary too short");
        }
        Reader reader = new Reader(image);
        if (reader.readInt("magic") != MAGIC) {
            throw new BinaryFormatException("bad magic, expected SYSO");
        }
        int version = reader.readInt("version");
        if (version != LEGACY_VERSION && version != VERSION) {
            throw new BinaryFormatException("unsupported version: " + version);
        }
        int entry = reader.readInt("entry address");
        int count = reader.readInt("segment count");
        if (count < 1 || count > MAX_SEGMENTS) {
            throw new BinaryFormatException("implausible segment count: " + count);
        }
        List<Segment> segments = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int address = reader.readInt("segment header");
            int segmentSize = reader.readInt("segment header");
            int flags = reader.readInt("segment header");
            if (segmentSize < 0) {
                throw new BinaryFormatException("negative segment size: " + segmentSize);
            }
            byte[] data = reader.readBytes(segmentSize, "segment data");
            segments.add(new Segment(".segment" + i, address, flags, data));
        }
        if (version == LEGACY_VERSION) {
            // The v1 reader historically ignored bytes after the last segment.
            return new Program(segments, entry, Collections.emptyMap(), Listing.empty());
        }

        int relocationCount = readCount(reader, RELOCATION_SIZE, "relocation");
        List<AddressRelocation> relocations = new ArrayList<>();
        for (int i = 0; i < relocationCount; i++) {
            int segmentIndex = reader.readInt("relocation");
            int relocationOffset = reader.readInt("relocation");
            int kindCode = reader.readInt("relocation");
            AddressRelocation.Kind kind;
            if (kindCode == KIND_ADD_32) {
                kind = AddressRelocation.Kind.ADD_32;
            } else if (kindCode == KIND_UNSUPPORTED) {
                kind = AddressRelocation.Kind.UNSUPPORTED;
            } else {
                throw new BinaryFormatException("unknown relocation kind: " + kindCode);
            }
            AddressRelocation relocation = new AddressRelocation(
                    segmentIndex, relocationOffset, kind);
            String error = relocationBoundsError(segments, relocation);
            if (error != null) {
                throw new BinaryFormatException(error);
            }
            relocations.add(relocation);
        }

        int symbolCount = readCount(reader, 2 * Integer.BYTES, "symbol");
        Map<String, Integer> symbols = new LinkedHashMap<>();
        for (int i = 0; i < symbolCount; i++) {
            String name = readSymbolName(reader);
            if (symbols.containsKey(name)) {
                throw new BinaryFormatException("duplicate symbol: " + name);
            }
            int value = reader.readInt("symbol value");
            symbols.put(name, value);
        }

        int addressSymbolCount = readCount(reader, Integer.BYTES, "address symbol");
        Set<String> addressSymbols = new LinkedHashSet<>();
        for (int i = 0; i < addressSymbolCount; i++) {
            String name = readSymbolName(reader);
            if (!addressSymbols.add(name)) {
                throw new BinaryFormatException("duplicate address symbol: " + name);
            }
            if (!symbols.containsKey(name)) {
                throw new BinaryFormatException("address symbol has no value: " + name);
            }
        }
        int unsupportedSymbolCount = readCount(reader, Integer.BYTES,
                "unsupported symbol");
        Set<String> unsupportedSymbols = new LinkedHashSet<>();
        for (int i = 0; i < unsupportedSymbolCount; i++) {
            String name = readSymbolName(reader);
            if (!unsupportedSymbols.add(name)) {
                throw new BinaryFormatException(
                        "duplicate unsupported symbol: " + name);
            }
            if (!symbols.containsKey(name) || addressSymbols.contains(name)) {
                throw new BinaryFormatException(
                        "invalid unsupported symbol: " + name);
            }
        }
        reader.finish();
        try {
            return new Program(segments, entry, symbols, Listing.empty(),
                    relocations, addressSymbols, unsupportedSymbols);
        } catch (IllegalArgumentException exception) {
            throw new BinaryFormatException("invalid program metadata: "
                    + exception.getMessage());
        }
    }

    private static int readCount(Reader reader, int minimumRecordSize, String description) {
        int count = reader.readInt(description + " count");
        long required = (long) count * minimumRecordSize;
        if (count < 0 || required > reader.remaining()) {
            throw new BinaryFormatException("invalid " + description + " count: " + count);
        }
        return count;
    }

    private static String readSymbolName(Reader reader) {
        String name = reader.readString("symbol name");
        if (name.isEmpty()) {
            throw new BinaryFormatException("empty symbol name");
        }
        return name;
    }

    private static String relocationBoundsError(List<Segment> segments,
            AddressRelocation relocation) {
        int segmentIndex = relocation.getSegmentIndex();
        int offset = relocation.getOffset();
        if (segmentIndex < 0 || segmentIndex >= segments.size()) {
            return "relocation segment index out of bounds: " + segmentIndex;
        }
        int width = relocation.getKind() == AddressRelocation.Kind.ADD_32
                ? Integer.BYTES : 1;
        long end = (long) offset + width;
        if (offset < 0 || end > segments.get(segmentIndex).getSize()) {
            return "relocation offset out of bounds: " + segmentIndex + ":" + offset;
        }
        return null;
    }

    private static int utf8Length(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static int putString(byte[] target, int offset, String value) {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        putInt(target, offset, encoded.length);
        System.arraycopy(encoded, 0, target, offset + Integer.BYTES, encoded.length);
        return offset + Integer.BYTES + encoded.length;
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
        target[offset + 3] = (byte) (value >>> 24);
    }

    /** A bounds-checked little-endian cursor over an input image. */
    private static final class Reader {
        private final byte[] image;
        private int offset;

        Reader(byte[] image) {
            this.image = image;
        }

        int readInt(String description) {
            require(Integer.BYTES, description);
            int value = (image[offset] & 0xFF)
                    | (image[offset + 1] & 0xFF) << 8
                    | (image[offset + 2] & 0xFF) << 16
                    | (image[offset + 3] & 0xFF) << 24;
            offset += Integer.BYTES;
            return value;
        }

        byte[] readBytes(int length, String description) {
            require(length, description);
            byte[] result = new byte[length];
            System.arraycopy(image, offset, result, 0, length);
            offset += length;
            return result;
        }

        String readString(String description) {
            int length = readInt(description + " length");
            if (length < 0) {
                throw new BinaryFormatException("negative " + description + " length: "
                        + length);
            }
            require(length, description);
            String result = new String(image, offset, length, StandardCharsets.UTF_8);
            offset += length;
            return result;
        }

        int remaining() {
            return image.length - offset;
        }

        void finish() {
            if (remaining() != 0) {
                throw new BinaryFormatException("trailing data after program image");
            }
        }

        private void require(int length, String description) {
            if (length < 0 || offset < 0 || offset > image.length
                    || length > image.length - offset) {
                throw new BinaryFormatException("truncated " + description);
            }
        }
    }
}
