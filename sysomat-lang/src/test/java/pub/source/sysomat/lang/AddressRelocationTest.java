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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tests for assembler relocation metadata and {@link Program} relocation. */
class AddressRelocationTest {

    private final Assembler assembler = new Assembler();

    @Test
    void recordsAndAppliesOnlyAbsoluteAddressFields() throws AssemblerException {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, start",
                "    mov ebx, [start+4]",
                "    mov [start+8], start+12",
                "    jmp start",
                "    je start+4",
                "    call start",
                "    jmp [start+16]",
                "    mov ecx, 42",
                "    mov edx, [ebx+8]",
                "section .data",
                "value:",
                "    dd start+20",
                "    dd 99",
                "    dd value-start",
                "PTR equ start+24",
                "NUM equ 7",
                "DIFF equ value-start",
                "ALIAS equ PTR+4"));

        assertEquals(List.of(
                new AddressRelocation(0, 8, AddressRelocation.Kind.ADD_32),
                new AddressRelocation(0, 20, AddressRelocation.Kind.ADD_32),
                new AddressRelocation(0, 36, AddressRelocation.Kind.ADD_32),
                new AddressRelocation(0, 40, AddressRelocation.Kind.ADD_32),
                new AddressRelocation(0, 100, AddressRelocation.Kind.ADD_32),
                new AddressRelocation(1, 0, AddressRelocation.Kind.ADD_32)),
                program.getRelocations());
        assertEquals(Set.of("start", "value", "PTR", "ALIAS"),
                program.getAddressSymbols());
        assertFalse(program.getAddressSymbols().contains("NUM"));
        assertFalse(program.getAddressSymbols().contains("DIFF"));

        int delta = 0x1000;
        Program relocated = program.relocate(delta);
        byte[] expectedText = program.getSegment(".text").getData();
        for (int offset : new int[] {8, 20, 36, 40, 100}) {
            writeInt(expectedText, offset, readInt(expectedText, offset) + delta);
        }
        assertArrayEquals(expectedText, relocated.getSegment(".text").getData());
        byte[] expectedData = program.getSegment(".data").getData();
        writeInt(expectedData, 0, readInt(expectedData, 0) + delta);
        assertArrayEquals(expectedData, relocated.getSegment(".data").getData());

        // Direct branches carry relative displacements and remain byte-identical.
        for (int instruction : new int[] {3, 4, 5}) {
            int offset = instruction * 16 + 8;
            assertEquals(readInt(program.getSegment(".text").getData(), offset),
                    readInt(relocated.getSegment(".text").getData(), offset));
        }
        assertEquals(program.getEntryAddress() + delta, relocated.getEntryAddress());
        for (int i = 0; i < program.getSegments().size(); i++) {
            assertEquals(program.getSegments().get(i).getVirtualAddress() + delta,
                    relocated.getSegments().get(i).getVirtualAddress());
        }
        assertEquals((int) program.getSymbols().get("start") + delta,
                (int) relocated.getSymbols().get("start"));
        assertEquals((int) program.getSymbols().get("PTR") + delta,
                (int) relocated.getSymbols().get("PTR"));
        assertEquals((int) program.getSymbols().get("ALIAS") + delta,
                (int) relocated.getSymbols().get("ALIAS"));
        assertEquals(7, (int) relocated.getSymbols().get("NUM"));
        assertEquals((int) program.getSymbols().get("DIFF"),
                (int) relocated.getSymbols().get("DIFF"));
        assertEquals(program.getRelocations(), relocated.getRelocations());
        assertEquals(program.getAddressSymbols(), relocated.getAddressSymbols());
        assertEquals(7, program.relocateSymbol("NUM", delta));
        assertEquals((int) program.getSymbols().get("PTR") + delta,
                program.relocateSymbol("PTR", delta));
        assertThrows(IllegalArgumentException.class,
                () -> program.relocateSymbol("missing", delta));
    }

    @Test
    void resolvesEquAddressKindsRecursively() throws AssemblerException {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start: nop",
                "A equ B+4",
                "B equ C+8",
                "C equ start+12",
                "N equ A-B",
                "section .data",
                "dd A",
                "dd N"));

        assertEquals(Set.of("start", "A", "B", "C"), program.getAddressSymbols());
        assertFalse(program.getAddressSymbols().contains("N"));
        assertEquals(List.of(new AddressRelocation(
                1, 0, AddressRelocation.Kind.ADD_32)), program.getRelocations());

        int delta = 0x2000;
        Program relocated = program.relocate(delta);
        byte[] before = program.getSegment(".data").getData();
        byte[] after = relocated.getSegment(".data").getData();
        assertEquals(readInt(before, 0) + delta, readInt(after, 0));
        assertEquals(readInt(before, 4), readInt(after, 4));
        assertEquals((int) program.getSymbols().get("A") + delta,
                (int) relocated.getSymbols().get("A"));
        assertEquals((int) program.getSymbols().get("N"),
                (int) relocated.getSymbols().get("N"));
    }

    @Test
    void marksUnsupportedWidthsAndAlgebra() throws AssemblerException {
        List<String> sources = List.of(
                "label: db label",
                "label: dw label+2",
                "label: dd label*2",
                "label: dd -label",
                "label: dd 2-label",
                "label: dd label+other\nother: nop",
                "label: jmp label*2",
                "label: call 4",
                "label: jmp label-label",
                "label: nop\nBAD equ label*2\nsection .data\ndd BAD",
                "org 0\nlabel: int label");
        for (String source : sources) {
            Program program = assembler.assemble(source);
            assertEquals(1, program.getRelocations().size(), source);
            assertEquals(AddressRelocation.Kind.UNSUPPORTED,
                    program.getRelocations().get(0).getKind(), source);
            assertThrows(IllegalArgumentException.class,
                    () -> program.relocate(0x1000), source);
        }
    }

    @Test
    void programCopiesMetadataAndRejectsInvalidRelocationAtConstruction() {
        byte[] bytes = new byte[16];
        writeInt(bytes, 4, 0x123456);
        Segment segment = new Segment(".text", 0x1000,
                Segment.FLAG_EXECUTABLE, bytes);
        Map<String, Integer> symbols = new HashMap<>();
        symbols.put("start", 0x1000);
        symbols.put("N", 7);
        List<AddressRelocation> relocations = new ArrayList<>();
        relocations.add(new AddressRelocation(0, 4, AddressRelocation.Kind.ADD_32));
        Set<String> addressSymbols = new LinkedHashSet<>();
        addressSymbols.add("start");
        Program program = new Program(List.of(segment), 0x1000, symbols, null,
                relocations, addressSymbols);

        relocations.clear();
        addressSymbols.clear();
        symbols.put("start", 0);
        assertEquals(1, program.getRelocations().size());
        assertEquals(Set.of("start"), program.getAddressSymbols());
        assertEquals(0x1000, (int) program.getSymbols().get("start"));
        assertThrows(UnsupportedOperationException.class,
                () -> program.getRelocations().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> program.getAddressSymbols().clear());

        Program relocated = program.relocate(0x100);
        assertEquals(0x123556, readInt(relocated.getSegments().get(0).getData(), 4));
        assertEquals(0x1100, relocated.getEntryAddress());
        assertEquals(0x1100, (int) relocated.getSymbols().get("start"));
        assertEquals(7, (int) relocated.getSymbols().get("N"));

        // Invalid bounds fail at construction, before a relocate call exists.
        assertThrows(IllegalArgumentException.class,
                () -> manualProgram(new AddressRelocation(
                        0, 13, AddressRelocation.Kind.ADD_32)));
        assertThrows(IllegalArgumentException.class,
                () -> manualProgram(new AddressRelocation(
                        1, 0, AddressRelocation.Kind.ADD_32)));
        assertThrows(IllegalArgumentException.class,
                () -> manualProgram(new AddressRelocation(
                        0, -1, AddressRelocation.Kind.ADD_32)));
        Program unsupported = manualProgram(new AddressRelocation(
                0, 0, AddressRelocation.Kind.UNSUPPORTED));
        assertThrows(IllegalArgumentException.class,
                () -> unsupported.relocate(1));
        assertThrows(IllegalArgumentException.class, () -> new Program(
                List.of(segment), 0x1000, Map.of("N", 7), null,
                List.of(), Set.of("missing")));
    }

    @Test
    void duplicateAndOverlappingRelocationsAreRejected() {
        Segment segment = new Segment(".text", 0x1000,
                Segment.FLAG_EXECUTABLE, new byte[16]);
        Program adjacent = new Program(List.of(segment), 0x1000, Map.of(), null,
                List.of(new AddressRelocation(0, 0, AddressRelocation.Kind.ADD_32),
                        new AddressRelocation(0, 4, AddressRelocation.Kind.ADD_32)),
                Set.of());
        Program relocated = adjacent.relocate(0x100);
        assertEquals(0x100, readInt(relocated.getSegments().get(0).getData(), 0));
        assertEquals(0x100, readInt(relocated.getSegments().get(0).getData(), 4));

        for (List<AddressRelocation> relocations : List.of(
                List.of(new AddressRelocation(0, 0, AddressRelocation.Kind.ADD_32),
                        new AddressRelocation(0, 0, AddressRelocation.Kind.ADD_32)),
                List.of(new AddressRelocation(0, 0, AddressRelocation.Kind.ADD_32),
                        new AddressRelocation(0, 2, AddressRelocation.Kind.ADD_32)),
                List.of(new AddressRelocation(0, 12, AddressRelocation.Kind.ADD_32),
                        new AddressRelocation(0, 15, AddressRelocation.Kind.UNSUPPORTED)))) {
            assertThrows(IllegalArgumentException.class, () -> new Program(
                    List.of(segment), 0x1000, Map.of(), null, relocations, Set.of()));
        }
    }

    @Test
    void unsupportedEquKindSurvivesBinaryAndModuleHandles() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "org 0xE0000000",
                "start:",
                "    mov eax, start",
                "BAD equ start*2"));
        assertEquals(Set.of("BAD"), program.getUnsupportedSymbols());
        assertFalse(program.getAddressSymbols().contains("BAD"));
        Program restored = BinaryFormat.read(BinaryFormat.write(program));
        assertEquals(Set.of("BAD"), restored.getUnsupportedSymbols());
        byte[] before = restored.getSegments().get(0).getData();

        assertThrows(IllegalArgumentException.class,
                () -> restored.relocate(0x1000));
        assertThrows(IllegalArgumentException.class,
                () -> restored.relocateSymbol("BAD", 0x1000));
        assertArrayEquals(before, restored.getSegments().get(0).getData());
        LoadedKernelModule handle = new LoadedKernelModule(1, restored, 0x1000,
                0xE0001000, 0xE0002000, List.of(0xE0001000), List.of(0x2000));
        assertThrows(IllegalArgumentException.class,
                () -> handle.getSymbolAddress("BAD"));
        assertEquals(0xE0001000, handle.getSymbolAddress("start"));
    }

    @Test
    void relocatesAssemblerListingButNotNumericEqu() throws AssemblerException {
        Program program = assembler.assemble(String.join("\n",
                "start: mov eax, start",
                "N equ 5",
                "PTR equ start+4",
                "section .data",
                "dd PTR"));
        int delta = 0x1000;
        Program relocated = program.relocate(delta);
        boolean sawNumeric = false;
        boolean sawAddressEqu = false;
        boolean sawInstruction = false;
        boolean sawData = false;
        for (int i = 0; i < program.getListing().size(); i++) {
            ListingLine before = program.getListing().get(i);
            ListingLine after = relocated.getListing().get(i);
            boolean numeric = before.getText().startsWith("N = ");
            boolean addressEqu = before.getText().startsWith("PTR = ");
            if (numeric) {
                sawNumeric = true;
                assertEquals(before.getAddress(), after.getAddress());
                assertEquals(before.getText(), after.getText());
            } else {
                assertEquals(before.getAddress() + delta, after.getAddress());
            }
            if (addressEqu) {
                sawAddressEqu = true;
                assertEquals("PTR = " + hex((int) program.getSymbols().get("PTR") + delta),
                        after.getText());
            }
            if (before.getBytes() != null && before.getBytes().length == 16) {
                sawInstruction = true;
                assertEquals(readInt(before.getBytes(), 8) + delta,
                        readInt(after.getBytes(), 8));
            }
            if (before.getBytes() != null && before.getBytes().length == 4) {
                sawData = true;
                assertEquals(readInt(before.getBytes(), 0) + delta,
                        readInt(after.getBytes(), 0));
                assertEquals("dd" + hex(readInt(after.getBytes(), 0)), after.getText());
            }
        }
        assertTrue(sawNumeric);
        assertTrue(sawAddressEqu);
        assertTrue(sawInstruction);
        assertTrue(sawData);
    }

    private static Program manualProgram(AddressRelocation relocation) {
        return new Program(List.of(new Segment(".text", 0,
                Segment.FLAG_EXECUTABLE, new byte[16])), 0, Map.of(), null,
                List.of(relocation), Set.of());
    }

    private static String hex(int value) {
        return "0x" + Integer.toHexString(value);
    }

    private static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF)
                | (bytes[offset + 1] & 0xFF) << 8
                | (bytes[offset + 2] & 0xFF) << 16
                | (bytes[offset + 3] & 0xFF) << 24;
    }

    private static void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) value;
        bytes[offset + 1] = (byte) (value >>> 8);
        bytes[offset + 2] = (byte) (value >>> 16);
        bytes[offset + 3] = (byte) (value >>> 24);
    }
}
