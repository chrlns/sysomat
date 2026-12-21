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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Tests for the binary program format of task T4.1 (AGENTS.md section
 * 5): magic, version, segment table and data survive a write/read
 * round trip, and malformed images are rejected.
 */
class BinaryFormatTest {

    private Program sampleProgram() throws AssemblerException {
        return new Assembler().assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 5",
                "    int 0x80",
                "section .data",
                "message:",
                "    db 1, 2, 3"));
    }

    @Test
    void headerCarriesMagicVersionAndEntry() throws Exception {
        Program program = sampleProgram();
        byte[] image = BinaryFormat.write(program);
        assertEquals('S', (char) image[0]);
        assertEquals('Y', (char) image[1]);
        assertEquals('S', (char) image[2]);
        assertEquals('O', (char) image[3]);
        int version = (image[4] & 0xFF) | (image[5] & 0xFF) << 8;
        assertEquals(BinaryFormat.VERSION, version);
        int entry = littleEndian(image, 8);
        assertEquals(program.getEntryAddress(), entry);
        int count = littleEndian(image, 12);
        assertEquals(program.getSegments().size(), count);
    }

    @Test
    void roundTripPreservesSegments() throws Exception {
        Program program = sampleProgram();
        Program again = BinaryFormat.read(BinaryFormat.write(program));
        assertEquals(program.getEntryAddress(), again.getEntryAddress());
        assertEquals(program.getSegments().size(), again.getSegments().size());
        for (int i = 0; i < program.getSegments().size(); i++) {
            Segment before = program.getSegments().get(i);
            Segment after = again.getSegments().get(i);
            assertEquals(before.getVirtualAddress(), after.getVirtualAddress());
            assertEquals(before.getFlags(), after.getFlags());
            assertEquals(before.getSize(), after.getSize());
            assertArrayEquals(before.getData(), after.getData());
        }
        // the binary carries neither symbols nor listing
        assertTrue(again.getSymbols().isEmpty());
        assertEquals(0, again.getListing().size());
    }

    @Test
    void rejectsBadMagic() throws Exception {
        byte[] image = BinaryFormat.write(sampleProgram());
        image[0] = 'X';
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(image));
    }

    @Test
    void rejectsUnsupportedVersion() throws Exception {
        byte[] image = BinaryFormat.write(sampleProgram());
        image[4] = (byte) (BinaryFormat.VERSION + 1);
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(image));
    }

    @Test
    void rejectsTruncatedImages() throws Exception {
        byte[] image = BinaryFormat.write(sampleProgram());
        assertThrows(BinaryFormatException.class,
                () -> BinaryFormat.read(Arrays.copyOf(image, 8)));
        assertThrows(BinaryFormatException.class,
                () -> BinaryFormat.read(Arrays.copyOf(image, image.length - 1)));
        // a segment header claiming more data than present
        byte[] lying = Arrays.copyOf(image, image.length);
        lying[16 + 4] = (byte) 0xFF;
        lying[16 + 5] = (byte) 0xFF;
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(lying));
    }

    @Test
    void rejectsOverflowingSegmentLength() throws Exception {
        byte[] image = BinaryFormat.write(sampleProgram());
        // The first segment size is at offset 20. Integer.MAX_VALUE used
        // to overflow offset + 12 + size and reach new byte[size].
        for (int i = 0; i < 4; i++) {
            image[20 + i] = (byte) 0xFF;
        }
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(image));
    }

    @Test
    void rejectsNullAndEmptyImage() {
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(null));
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(new byte[0]));
    }

    @Test
    void emptyProgramRoundTrips() throws Exception {
        Program program = new Assembler().assemble("section .text\n    nop");
        Program again = BinaryFormat.read(BinaryFormat.write(program));
        assertNotNull(again.getSegment(".segment0"));
        assertEquals(16, again.getSegments().get(0).getSize());
    }

    private static int littleEndian(byte[] image, int offset) {
        return (image[offset] & 0xFF)
                | (image[offset + 1] & 0xFF) << 8
                | (image[offset + 2] & 0xFF) << 16
                | (image[offset + 3] & 0xFF) << 24;
    }
}
