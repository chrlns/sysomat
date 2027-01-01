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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests for the assembler of task T4.1 (AGENTS.md section 5): encoding
 * of every instruction family, all directives, forward and backward
 * references, error diagnostics with line numbers and the symbolic
 * listing.
 */
class AssemblerTest {

    private final Assembler assembler = new Assembler();

    private byte[] textOf(String source) throws AssemblerException {
        Program program = assembler.assemble(source);
        Segment text = program.getSegment(".text");
        assertNotNull(text, "the program has a .text segment");
        return text.getData();
    }

    private int instructionAt(byte[] text, int index) {
        return (text[index * 16] & 0xFF);
    }

    // --- encoding of the instruction families ---

    @Test
    void encodesNoOperandInstructions() throws AssemblerException {
        byte[] text = textOf("nop\ncdq\nhlt\ncli\nsti\niret\nret");
        assertEquals(7 * 16, text.length);
        int[] opcodes = {0x00, 0x1E, 0x52, 0x53, 0x54, 0x51, 0x41};
        for (int i = 0; i < opcodes.length; i++) {
            assertEquals(opcodes[i], instructionAt(text, i), "opcode " + i);
        }
    }

    @Test
    void encodesMovForms() throws AssemblerException {
        byte[] text = textOf("mov eax, 5\n"
                + "mov eax, [ebx+4]\n"
                + "mov [0x401000], eax\n"
                + "mov [0x401000], 7\n"
                + "mov [ebx+4], al\n"
                + "mov eax, ebx\n"
                + "mov eax, cr3\n"
                + "mov cr3, eax");
        // mov eax, 5: opcode 0x02, reg 0, IMM bit set, imm 5
        assertEquals(0x02, text[0] & 0xFF);
        assertEquals(0x00, text[1] & 0xFF);
        assertEquals(0x10, text[3] & 0xFF);
        assertEquals(5, readInt(text, 8));
        // mov eax, [ebx+4]: mode BASE_DISP, base ebx (byte1: reg | mode<<4)
        assertEquals(0x02, text[16] & 0xFF);
        assertEquals(0x30, text[17] & 0xFF);
        assertEquals(1, text[18] & 0xF);
        assertEquals(4, readInt(text, 20));
        // mov [0x401000], eax: opcode 0x01, mode ABS
        assertEquals(0x01, text[32] & 0xFF);
        assertEquals(0x10, text[33] & 0xFF);
        assertEquals(0x401000, readInt(text, 36));
        // mov [0x401000], 7: IMM bit set
        assertEquals(0x10, text[48 + 3] & 0xFF);
        assertEquals(7, readInt(text, 48 + 8));
        // mov [ebx+4], al: 8-bit source register
        assertEquals(0x01, text[64] & 0xFF);
        assertEquals(8, text[65] & 0xF);
        // mov eax, ebx: mode REG, the source travels in the base field
        assertEquals(0x02, text[80] & 0xFF);
        assertEquals(1, text[82] & 0xF);
        // control registers travel with mov
        assertEquals(14, text[98] & 0xF, "mov eax, cr3 keeps cr3 in the base field");
        assertEquals(14, text[113] & 0xF, "mov cr3, eax keeps cr3 in the reg field");
        assertEquals(0, text[114] & 0xF, "mov cr3, eax reads eax from the base field");
    }

    @Test
    void encodesAllMemoryAddressingModes() throws AssemblerException {
        byte[] text = textOf("mov eax, [0x100]\n"
                + "mov eax, [ebx]\n"
                + "mov eax, [ebx-8]\n"
                + "mov eax, [ebx+ecx*4+16]\n"
                + "mov eax, [ebx+ecx*1]\n"
                + "mov eax, [ebx+ecx*2-4]");
        assertEquals(1, (text[1] >> 4) & 0xF, "ABS");
        assertEquals(2, (text[16 + 1] >> 4) & 0xF, "BASE");
        assertEquals(3, (text[32 + 1] >> 4) & 0xF, "BASE_DISP");
        assertEquals(-8, readInt(text, 36), "negative displacement");
        assertEquals(4, (text[48 + 1] >> 4) & 0xF, "INDEX");
        assertEquals(1, text[48 + 2] & 0xF, "base code ebx");
        assertEquals(2, text[48 + 2] >> 4, "index code ecx");
        assertEquals(2, text[48 + 3] & 0x3, "scale code 4");
        assertEquals(16, readInt(text, 52));
        assertEquals(0, text[64 + 3] & 0x3, "scale code 1");
        assertEquals(1, text[80 + 3] & 0x3, "scale code 2");
    }

    @Test
    void encodesAluFamily() throws AssemblerException {
        byte[] text = textOf("add eax, ebx\n"
                + "add eax, 5\n"
                + "add [0x200], ebx\n"
                + "add [0x200], 6\n"
                + "sub ecx, edx\n"
                + "cmp eax, 1\n"
                + "and ebx, ecx\n"
                + "or eax, 0xFF\n"
                + "xor edx, edx\n"
                + "test eax, eax");
        // add eax, ebx: dir 0, dest in the base field, source in the reg field
        assertEquals(0x10, text[0] & 0xFF);
        assertEquals(1, text[1] & 0xF, "reg field is the source ebx");
        assertEquals(0, text[1] >> 4, "mode REG");
        assertEquals(0, text[2] & 0xF, "base field is the rm eax");
        assertEquals(0, text[3] & 0x20, "dir clear");
        // add eax, 5: dir 1 with IMM, destination in reg
        assertEquals(0x30, text[16 + 3] & 0xFF, "IMM | DIR");
        assertEquals(5, readInt(text, 16 + 8));
        // add [0x200], ebx: memory rm, dir 0
        assertEquals(0x10, text[32] & 0xFF);
        assertEquals(1, (text[33] >> 4) & 0xF, "mode ABS");
        // add [0x200], 6: IMM without DIR
        assertEquals(0x10, text[48 + 3] & 0xFF, "IMM only");
        assertEquals(6, readInt(text, 48 + 8));
        // cmp eax, 1
        assertEquals(0x12, text[80] & 0xFF);
        assertEquals(0x30, text[83] & 0xFF);
        // test eax, eax: dir 0, both fields eax
        assertEquals(0x16, text[144] & 0xFF);
        assertEquals(0, text[145] & 0xF);
        assertEquals(0, text[146] & 0xF);
    }

    @Test
    void encodesSingleOperandAndShifts() throws AssemblerException {
        byte[] text = textOf("inc eax\ndec [0x300]\nneg ebx\nnot [eax]\n"
                + "div ecx\nidiv [ebp]\npush eax\npop [esp]\n"
                + "shl eax, 3\nshr ebx, cl\nsar [0x400], 1");
        // inc eax: single operand through the reg field
        assertEquals(0x17, text[0] & 0xFF);
        assertEquals(0, text[1] & 0xF);
        assertEquals(0, (text[1] >> 4) & 0xF, "mode REG");
        // dec [0x300]: memory operand
        assertEquals(0x18, text[16] & 0xFF);
        assertEquals(1, (text[17] >> 4) & 0xF);
        // shl eax, 3: count from imm, no IMM bit
        assertEquals(0x20, text[128] & 0xFF);
        assertEquals(0, text[131] & 0x50, "no IMM, no CL bit");
        assertEquals(3, readInt(text, 136));
        // shr ebx, cl: count from CL
        assertEquals(0x21, text[144] & 0xFF);
        assertEquals(0x40, text[147] & 0xFF, "count from CL bit");
        // sar [0x400], 1
        assertEquals(0x22, text[160] & 0xFF);
        assertEquals(1, readInt(text, 168));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "inc al", "dec bl", "neg cl", "not dl", "div al", "idiv bl", "push cl", "pop dl",
        "inc cr0", "pop ksp",
        "movzx eax, word ebx", "movsx edx, word ecx", "movzx eax, word al", "movsx edx, word bl"
    })
    void rejectsUnsupportedRegisterWidths(String instruction) {
        AssemblerException error = assertThrows(AssemblerException.class,
                () -> assembler.assemble("nop\n" + instruction));
        assertEquals(AssemblerException.Reason.INVALID_OPERANDS, error.getReason());
        assertEquals(2, error.getLine());
    }

    @Test
    void encodesMovzxMovsxLeaXchgImul() throws AssemblerException {
        byte[] text = textOf("movzx eax, byte [0x100]\n"
                + "movzx eax, word [0x100]\n"
                + "movsx edx, byte al\n"
                + "movsx ecx, word [ebx+2]\n"
                + "lea eax, [ebx+8]\n"
                + "xchg eax, ebx\n"
                + "xchg eax, [0x500]\n"
                + "imul eax, ebx\n"
                + "imul ecx, [0x600]");
        assertEquals(0x04, text[0] & 0xFF);
        assertEquals(0, text[3] & 0xC, "8-bit width code 0");
        assertEquals(0x04, text[16] & 0xFF);
        assertEquals(1, (text[16 + 3] >> 2) & 0x3, "16-bit width code 1");
        assertEquals(0x05, text[32] & 0xFF, "movsx opcode");
        assertEquals(3, text[33] & 0xF, "destination edx in the reg field");
        assertEquals(8, text[34] & 0xF, "source al in the base field");
        assertEquals(0x05, text[48] & 0xFF);
        assertEquals(1, (text[48 + 3] >> 2) & 0x3);
        assertEquals(0x06, text[64] & 0xFF, "lea");
        assertEquals(3, (text[65] >> 4) & 0xF, "lea memory mode");
        assertEquals(0x07, text[80] & 0xFF, "xchg");
        assertEquals(1, text[82] & 0xF);
        assertEquals(0x07, text[96] & 0xFF);
        assertEquals(0x1B, text[112] & 0xFF, "imul");
        assertEquals(0x1B, text[128] & 0xFF);
        assertEquals(1, (text[129] >> 4) & 0xF);
    }

    @Test
    void encodesJumpsCallsAndSystem() throws AssemblerException {
        byte[] text = textOf("jmp 0x400020\n"
                + "je loop\n"
                + "loop: nop\n"
                + "call 0x400000\n"
                + "jmp eax\n"
                + "jmp [0x700]\n"
                + "int 0x80\n"
                + "in eax, 0x60\n"
                + "out 0x61, eax\n"
                + "in eax, edx\n"
                + "out edx, eax\n"
                + "lidt [0x800]");
        // jmp 0x400020 at 0x400000: relative 0x400020 - 0x400010 = 0x10
        assertEquals(0x30, text[0] & 0xFF);
        assertEquals(0x10, text[3] & 0xFF, "IMM bit");
        assertEquals(0x10, readInt(text, 8), "PC-relative displacement");
        // je loop: forward reference, loop is at 0x400020
        assertEquals(0x31, text[16] & 0xFF);
        assertEquals(0x400020 - (0x400010 + 16), readInt(text, 24));
        // call 0x400000 at 0x400030: relative 0x400000 - 0x400040 = -0x40
        assertEquals(0x40, text[48] & 0xFF);
        assertEquals(-0x40, readInt(text, 56));
        // jmp eax: indirect through the register
        assertEquals(0x30, text[64] & 0xFF);
        assertEquals(0, text[64 + 1] & 0xF);
        assertEquals(0, (text[65] >> 4) & 0xF, "mode REG");
        // jmp [0x700]: memory indirect
        assertEquals(1, (text[80 + 1] >> 4) & 0xF);
        // int 0x80
        assertEquals(0x50, text[96] & 0xFF);
        assertEquals(0x80, readInt(text, 104));
        // in/out
        assertEquals(0x56, text[112] & 0xFF);
        assertEquals(0x10, text[115] & 0xFF);
        assertEquals(0x60, readInt(text, 120));
        assertEquals(0x57, text[128] & 0xFF);
        assertEquals(0x61, readInt(text, 136));
        assertEquals(0, text[144 + 3] & 0x10, "port from edx: no IMM bit");
        assertEquals(0x55, text[176] & 0xFF, "lidt");
    }

    // --- directives ---

    @Test
    void allDirectivesWork() throws AssemblerException {
        Program program = assembler.assemble(
                "section .text\n"
                + "start:\n"
                + "    nop\n"
                + "section .data\n"
                + "message:\n"
                + "    db 1, 2, 0xFF\n"
                + "    dw 0x1234\n"
                + "    dd 0xDEADBEEF\n"
                + "SIZE equ 3\n"
                + "    db SIZE * 2\n");
        Segment text = program.getSegment(".text");
        Segment data = program.getSegment(".data");
        assertEquals(Assembler.DEFAULT_TEXT_VA, text.getVirtualAddress());
        assertEquals(16, text.getSize());
        assertEquals(0x401000, data.getVirtualAddress(),
                "data starts at the next page boundary");
        assertEquals(Segment.FLAG_WRITABLE, data.getFlags());
        assertEquals(Segment.FLAG_EXECUTABLE, text.getFlags());
        byte[] bytes = data.getData();
        assertEquals(1, bytes[0] & 0xFF);
        assertEquals(2, bytes[1] & 0xFF);
        assertEquals(0xFF, bytes[2] & 0xFF);
        assertEquals(0x34, bytes[3] & 0xFF, "dw little endian");
        assertEquals(0x12, bytes[4] & 0xFF);
        assertEquals((byte) 0xEF, bytes[5]);
        assertEquals((byte) 0xBE, bytes[6]);
        assertEquals((byte) 0xAD, bytes[7]);
        assertEquals((byte) 0xDE, bytes[8]);
        assertEquals(6, bytes[9] & 0xFF, "equ in an expression");
        assertEquals(0x401000, (int) program.getSymbols().get("message"));
        assertEquals(0x400000, (int) program.getSymbols().get("start"));
        assertEquals(Assembler.DEFAULT_TEXT_VA, program.getEntryAddress());
    }

    @Test
    void bareEquIsRejectedWithNameRequiredMessage() {
        AssemblerException error = assertThrows(AssemblerException.class,
                () -> assembler.assemble("equ 3\n"));
        assertEquals(AssemblerException.Reason.INVALID_DIRECTIVE, error.getReason());
        assertEquals(1, error.getLine());
        assertTrue(error.getMessage().contains("name"),
                "error message should mention that a name is required");
    }

    @Test
    void omitsEmptyDataSegment() throws AssemblerException {
        // A program with no .data content must not get a phantom .data
        // segment at VA 0. An unwritten segment has no base of its own;
        // appending one at VA 0 would break kernel modules, whose
        // segments must stay in kernel space (task T6.6).
        Program program = assembler.assemble(
                "section .text\n"
                + "start:\n"
                + "    nop\n");
        assertNotNull(program.getSegment(".text"),
                "the .text segment is present");
        assertNull(program.getSegment(".data"),
                "no .data segment without content");
        assertEquals(1, program.getSegments().size(),
                "only the .text segment joins the program");
        assertEquals(Assembler.DEFAULT_TEXT_VA, program.getEntryAddress());
    }

    @Test
    void orgMovesTheLocationCounter() throws AssemblerException {
        Program program = assembler.assemble(
                "section .text\n"
                + "    org 0x00500000\n"
                + "here:\n"
                + "    nop\n");
        Segment text = program.getSegment(".text");
        assertEquals(0x500000, text.getVirtualAddress());
        assertEquals(0x500000, (int) program.getSymbols().get("here"));
        assertEquals(0x500000, program.getEntryAddress());
    }

    @Test
    void symbolicKernelOrgAndUnsignedLayoutWork() throws AssemblerException {
        Program high = assembler.assemble(String.join("\n",
                "org 0xE0000000",
                "base:",
                "    nop",
                "org base+16",
                "start:",
                "    nop"));
        assertEquals(0xE0000000, high.getEntryAddress());
        assertEquals(0xE0000010, (int) high.getSymbols().get("start"));

        Program crossing = assembler.assemble(String.join("\n",
                "section .text",
                "org 0x7FFFF000",
                "first:",
                "    nop",
                "org 0x80000000",
                "second:",
                "    mov eax, second"));
        Segment text = crossing.getSegment(".text");
        assertEquals(0x7FFFF000, text.getVirtualAddress());
        assertEquals(0x1010, text.getSize());
        assertEquals(0x80000000, (int) crossing.getSymbols().get("second"));
        assertEquals(0x80000000, readInt(text.getData(), 0x1008));
        assertTrue(crossing.getRelocations().contains(new AddressRelocation(
                0, 0x1008, AddressRelocation.Kind.ADD_32)));

        Program relocated = crossing.relocate(0x1000);
        assertEquals(0x80001000,
                readInt(relocated.getSegments().get(0).getData(), 0x1008));
        ListingLine last = relocated.getListing().get(
                relocated.getListing().size() - 1);
        assertEquals("mov eax, second", last.getText());
        assertEquals(0x80001000, last.getAddress());
        assertEquals(0x80001000, readInt(last.getBytes(), 8));

        assertThrows(AssemblerException.class, () -> assembler.assemble(
                "org 0xE0000000\nnop\norg 0x1000\nnop"));
    }

    @Test
    void automaticDataBaseOverflowIsRejectedOnlyWhenUsed() throws AssemblerException {
        Program textOnly = assembler.assemble(
                "section .text\norg 0xFFFFF000\nnop");
        assertEquals(0xFFFFF000, textOnly.getEntryAddress());
        Program explicitOrigin = assembler.assemble(String.join("\n",
                "section .text",
                "org 0xFFFFF000",
                "nop",
                "section .data",
                "org 0x1000",
                "dd 1"));
        assertEquals(0x1000,
                explicitOrigin.getSegment(".data").getVirtualAddress());

        assertThrows(AssemblerException.class, () -> assembler.assemble(
                "section .text\norg 0xFFFFF000\nnop\nsection .data\ndd 1"));
    }

    @Test
    void overlappingOrgWritesAreRejected() {
        assertThrows(AssemblerException.class, () -> assembler.assemble(
                "start: mov eax, start\norg start\nmov ebx, start"));
    }

    @Test
    void dataOnlyImageOmitsEmptyTextSegment() throws AssemblerException {
        Program program = assembler.assemble(String.join("\n",
                "section .data",
                "org 0xE0000000",
                "value:",
                "    dd 1"));

        assertNull(program.getSegment(".text"));
        assertNotNull(program.getSegment(".data"));
        assertEquals(1, program.getSegments().size());
    }

    @Test
    void forwardAndBackwardReferencesResolve() throws AssemblerException {
        Program program = assembler.assemble(
                "section .text\n"
                + "    jmp later\n"
                + "back:\n"
                + "    nop\n"
                + "    jmp back\n"
                + "later:\n"
                + "    mov eax, [value]\n"
                + "section .data\n"
                + "value:\n"
                + "    dd 7\n");
        byte[] text = program.getSegment(".text").getData();
        assertEquals(0x400030 - 0x400010, readInt(text, 8), "forward jump");
        assertEquals(0x400000 - 0x400020, readInt(text, 32 + 8), "backward jump");
        assertEquals(0x401000, readInt(text, 48 + 4), "data label in disp");
        assertEquals(0x401000, (int) program.getSymbols().get("value"));
    }

    // --- error diagnostics ---

    @Test
    void errorsCarryTheLine() {
        AssemblerException unknown = assertThrows(AssemblerException.class,
                () -> assembler.assemble("nop\nbogus\nnop"));
        assertEquals(2, unknown.getLine());
        assertEquals(AssemblerException.Reason.UNKNOWN_MNEMONIC, unknown.getReason());

        AssemblerException symbol = assertThrows(AssemblerException.class,
                () -> assembler.assemble("nop\njmp nowhere"));
        assertEquals(2, symbol.getLine());
        assertEquals(AssemblerException.Reason.UNKNOWN_SYMBOL, symbol.getReason());

        AssemblerException duplicate = assertThrows(AssemblerException.class,
                () -> assembler.assemble("x: nop\nx: nop"));
        assertEquals(2, duplicate.getLine());
        assertEquals(AssemblerException.Reason.DUPLICATE_SYMBOL, duplicate.getReason());

        AssemblerException operands = assertThrows(AssemblerException.class,
                () -> assembler.assemble("nop\nmov al, [0x100]"));
        assertEquals(2, operands.getLine());
        assertEquals(AssemblerException.Reason.INVALID_OPERANDS, operands.getReason());

        AssemblerException expression = assertThrows(AssemblerException.class,
                () -> assembler.assemble("nop\nmov eax, 1/0"));
        assertEquals(2, expression.getLine());
        assertEquals(AssemblerException.Reason.INVALID_EXPRESSION,
                expression.getReason(), "division by zero");

        AssemblerException section = assertThrows(AssemblerException.class,
                () -> assembler.assemble("section .stack\nnop"));
        assertEquals(1, section.getLine());
        assertEquals(AssemblerException.Reason.INVALID_SECTION, section.getReason());

        AssemblerException circular = assertThrows(AssemblerException.class,
                () -> assembler.assemble("A equ B\nB equ A"));
        assertEquals(AssemblerException.Reason.CIRCULAR_EXPRESSION, circular.getReason());

        AssemblerException character = assertThrows(AssemblerException.class,
                () -> assembler.assemble("nop\nmov eax, $"));
        assertEquals(2, character.getLine());
        assertEquals(AssemblerException.Reason.UNEXPECTED_TOKEN, character.getReason());
    }

    // --- listing ---

    @Test
    void listingTracesEveryLineToItsSource() throws AssemblerException {
        Program program = assembler.assemble(
                "section .text\n"      // line 1
                + "start:              \n" // line 2 (label only)
                + "    nop             ; step one\n" // line 3
                + "    mov eax, 5      \n" // line 4
                + "section .data       \n" // line 5
                + "value: dd 7         \n"); // line 6
        Listing listing = program.getListing();
        assertNotNull(listing);
        assertEquals(7, listing.size(),
                "section lines and the label+data line each appear once");
        assertEquals(1, listing.get(0).getSourceLine());
        assertEquals(2, listing.get(1).getSourceLine());
        assertEquals(3, listing.get(2).getSourceLine());
        assertEquals(4, listing.get(3).getSourceLine());
        assertEquals(6, listing.get(5).getSourceLine());
        assertEquals(6, listing.get(6).getSourceLine());
        assertEquals("start:", listing.get(1).getText());
        assertArrayEquals(new byte[16], listing.get(2).getBytes());
        String described = listing.describe();
        assertTrue(described.contains("; line 3"), described);
        assertTrue(described.contains("mov eax, 5"), described);
    }

    // --- helper ---

    private static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF)
                | (bytes[offset + 1] & 0xFF) << 8
                | (bytes[offset + 2] & 0xFF) << 16
                | (bytes[offset + 3] & 0xFF) << 24;
    }
}