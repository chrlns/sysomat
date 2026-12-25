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
        int version = littleEndian(image, 4);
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
        // Version 2 carries symbols and relocation metadata, but not listings.
        assertEquals(program.getSymbols(), again.getSymbols());
        assertEquals(program.getAddressSymbols(), again.getAddressSymbols());
        assertEquals(program.getRelocations(), again.getRelocations());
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
        writeInt(image, 4, BinaryFormat.VERSION + 1);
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

    @Test
    void readsLegacyVersionOne() throws Exception {
        Program program = sampleProgram();
        byte[] legacy = legacyV1(program);
        Program again = BinaryFormat.read(legacy);
        assertEquals(program.getEntryAddress(), again.getEntryAddress());
        assertEquals(program.getSegments().size(), again.getSegments().size());
        for (int i = 0; i < program.getSegments().size(); i++) {
            assertEquals(program.getSegments().get(i).getVirtualAddress(),
                    again.getSegments().get(i).getVirtualAddress());
            assertArrayEquals(program.getSegments().get(i).getData(),
                    again.getSegments().get(i).getData());
        }
        assertTrue(again.getSymbols().isEmpty());
        assertTrue(again.getAddressSymbols().isEmpty());
        assertTrue(again.getRelocations().isEmpty());
        assertEquals(0, again.getListing().size());
        Program withTrailingByte = BinaryFormat.read(
                Arrays.copyOf(legacy, legacy.length + 1));
        assertEquals(program.getEntryAddress(), withTrailingByte.getEntryAddress());
    }

    @Test
    void versionTwoRoundTripsRelocationsAndSymbols() throws Exception {
        Program program = new Assembler().assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, start",
                "    jmp start",
                "PTR equ start+4",
                "NUM equ 9",
                "section .data",
                "value: dd PTR",
                "dd NUM"));
        Program again = BinaryFormat.read(BinaryFormat.write(program));
        assertEquals(program.getSymbols(), again.getSymbols());
        assertEquals(program.getAddressSymbols(), again.getAddressSymbols());
        assertEquals(program.getRelocations(), again.getRelocations());
        assertEquals(2, again.getRelocations().size());
        assertEquals(0, again.getListing().size());
        for (int i = 0; i < program.getSegments().size(); i++) {
            assertArrayEquals(program.getSegments().get(i).getData(),
                    again.getSegments().get(i).getData());
        }

        int delta = 0x3000;
        Program relocated = again.relocate(delta);
        assertEquals((int) program.getSymbols().get("PTR") + delta,
                (int) relocated.getSymbols().get("PTR"));
        assertEquals(9, (int) relocated.getSymbols().get("NUM"));
        assertEquals(readInt(program.getSegments().get(0).getData(), 8) + delta,
                readInt(relocated.getSegments().get(0).getData(), 8));
        assertEquals(readInt(program.getSegments().get(0).getData(), 24),
                readInt(relocated.getSegments().get(0).getData(), 24),
                "the direct jump remains relative");
    }

    @Test
    void versionTwoPreservesUnsupportedRelocation() throws Exception {
        Program program = new Assembler().assemble("label: db label");
        Program again = BinaryFormat.read(BinaryFormat.write(program));
        assertEquals(program.getRelocations(), again.getRelocations());
        assertEquals(AddressRelocation.Kind.UNSUPPORTED,
                again.getRelocations().get(0).getKind());
        assertThrows(IllegalArgumentException.class, () -> again.relocate(0x1000));
    }

    @Test
    void rejectsDuplicateAndOverlappingRelocationRecords() throws Exception {
        Program program = new Assembler().assemble(String.join("\n",
                "start:",
                "    mov eax, start",
                "    mov ebx, start"));
        byte[] valid = BinaryFormat.write(program);
        int countOffset = metadataOffset(valid);
        int first = countOffset + Integer.BYTES;
        int second = first + 12;
        assertEquals(2, littleEndian(valid, countOffset));

        byte[] duplicate = valid.clone();
        System.arraycopy(valid, first, duplicate, second, 12);
        assertThrows(BinaryFormatException.class,
                () -> BinaryFormat.read(duplicate));

        byte[] overlap = valid.clone();
        writeInt(overlap, second + 4, littleEndian(valid, first + 4) + 2);
        assertThrows(BinaryFormatException.class,
                () -> BinaryFormat.read(overlap));
    }

    @Test
    void rejectsInvalidRelocationMetadataAndTrailingData() throws Exception {
        Program program = new Assembler().assemble("start: mov eax, start");
        byte[] valid = BinaryFormat.write(program);
        int relocationCount = metadataOffset(valid);
        int firstRelocation = relocationCount + 4;
        assertEquals(1, littleEndian(valid, relocationCount));

        byte[] badSegment = valid.clone();
        writeInt(badSegment, firstRelocation, 99);
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(badSegment));

        byte[] badOffset = valid.clone();
        writeInt(badOffset, firstRelocation + 4, 13);
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(badOffset));

        byte[] badKind = valid.clone();
        writeInt(badKind, firstRelocation + 8, 99);
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(badKind));

        byte[] badCount = valid.clone();
        writeInt(badCount, relocationCount, -1);
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(badCount));

        byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        assertThrows(BinaryFormatException.class, () -> BinaryFormat.read(trailing));
    }

    private static int metadataOffset(byte[] image) {
        int offset = 16;
        int count = littleEndian(image, 12);
        for (int i = 0; i < count; i++) {
            offset += 12 + littleEndian(image, offset + 4);
        }
        return offset;
    }

    private static byte[] legacyV1(Program program) {
        int size = 16;
        for (Segment segment : program.getSegments()) {
            size += 12 + segment.getSize();
        }
        byte[] image = new byte[size];
        image[0] = 'S';
        image[1] = 'Y';
        image[2] = 'S';
        image[3] = 'O';
        writeInt(image, 4, 1);
        writeInt(image, 8, program.getEntryAddress());
        writeInt(image, 12, program.getSegments().size());
        int offset = 16;
        for (Segment segment : program.getSegments()) {
            writeInt(image, offset, segment.getVirtualAddress());
            writeInt(image, offset + 4, segment.getSize());
            writeInt(image, offset + 8, segment.getFlags());
            byte[] data = segment.getData();
            System.arraycopy(data, 0, image, offset + 12, data.length);
            offset += 12 + data.length;
        }
        return image;
    }

    private static int readInt(byte[] image, int offset) {
        return littleEndian(image, offset);
    }

    private static void writeInt(byte[] image, int offset, int value) {
        image[offset] = (byte) value;
        image[offset + 1] = (byte) (value >>> 8);
        image[offset + 2] = (byte) (value >>> 16);
        image[offset + 3] = (byte) (value >>> 24);
    }

    private static int littleEndian(byte[] image, int offset) {
        return (image[offset] & 0xFF)
                | (image[offset + 1] & 0xFF) << 8
                | (image[offset + 2] & 0xFF) << 16
                | (image[offset + 3] & 0xFF) << 24;
    }
}
