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
import java.util.List;

/**
 * The binary program format of AGENTS.md section 5: magic {@code SYSO},
 * version, entry address and a segment list of virtual address, size,
 * flags and data. All multi-byte values are little endian.
 *
 * <pre>
 * Offset  Size  Content
 * 0       4     magic 'S' 'Y' 'S' 'O'
 * 4       4     format version (1)
 * 8       4     entry address
 * 12      4     segment count
 * then per segment:
 *         4     virtual address
 *         4     size in bytes
 *         4     flags (Segment.FLAG_*)
 *         size  data
 * </pre>
 */
public final class BinaryFormat {

    /** The current format version. */
    public static final int VERSION = 1;

    // stored little endian, so the image starts with the bytes S Y S O
    private static final int MAGIC = ('O' << 24) | ('S' << 16) | ('Y' << 8) | 'S';
    private static final int HEADER_SIZE = 16;

    private BinaryFormat() {
    }

    /**
     * Serialises a program.
     *
     * @param program the program
     * @return the binary image
     */
    public static byte[] write(Program program) {
        List<Segment> segments = program.getSegments();
        int size = HEADER_SIZE;
        for (Segment segment : segments) {
            size += 12 + segment.getSize();
        }
        byte[] image = new byte[size];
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
            System.arraycopy(data, 0, image, offset + 12, data.length);
            offset += 12 + data.length;
        }
        return image;
    }

    /**
     * Reads a binary image.
     *
     * @param image the bytes produced by {@link #write}
     * @return the program; the symbol table is empty and the listing
     *         empty, because the binary carries neither
     * @throws BinaryFormatException if the image is malformed
     */
    public static Program read(byte[] image) {
        if (image == null || image.length < HEADER_SIZE) {
            throw new BinaryFormatException("binary too short");
        }
        if (getInt(image, 0) != MAGIC) {
            throw new BinaryFormatException("bad magic, expected SYSO");
        }
        int version = getInt(image, 4);
        if (version != VERSION) {
            throw new BinaryFormatException("unsupported version: " + version);
        }
        int entry = getInt(image, 8);
        int count = getInt(image, 12);
        if (count < 1 || count > 64) {
            throw new BinaryFormatException("implausible segment count: " + count);
        }
        List<Segment> segments = new ArrayList<>();
        int offset = HEADER_SIZE;
        for (int i = 0; i < count; i++) {
            if (offset > image.length - 12) {
                throw new BinaryFormatException("truncated segment header");
            }
            int address = getInt(image, offset);
            int size = getInt(image, offset + 4);
            int flags = getInt(image, offset + 8);
            // Compare against the remaining length instead of adding size
            // to offset: a malicious size must not overflow into a negative
            // value and bypass the check before new byte[size].
            if (size < 0 || size > image.length - offset - 12) {
                throw new BinaryFormatException("truncated segment data");
            }
            byte[] data = new byte[size];
            System.arraycopy(image, offset + 12, data, 0, size);
            segments.add(new Segment(".segment" + i, address, flags, data));
            offset += 12 + size;
        }
        return new Program(segments, entry, java.util.Collections.emptyMap(),
                Listing.empty());
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
        target[offset + 3] = (byte) (value >>> 24);
    }

    private static int getInt(byte[] source, int offset) {
        return (source[offset] & 0xFF)
                | (source[offset + 1] & 0xFF) << 8
                | (source[offset + 2] & 0xFF) << 16
                | (source[offset + 3] & 0xFF) << 24;
    }
}