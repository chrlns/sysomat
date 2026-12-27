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

import pub.source.sysomat.machine.cpu.Decoder;
import pub.source.sysomat.machine.cpu.DecodedInstruction;
import pub.source.sysomat.machine.cpu.OpCodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The disassembler of task T4.1 (AGENTS.md section 5): Teneon T386-SX machine
 * code back to assembly text. The output uses the same surface syntax
 * as the {@link Assembler} accepts, so a disassembled code segment
 * assembles back to the same bytes (round trip).
 *
 * <p>Jump targets and displacements are rendered symbolically when the
 * symbol table names the address; otherwise they appear as hexadecimal
 * numbers. Instruction bytes of an unknown opcode are rendered as
 * {@code db} data so that no byte is lost.</p>
 */
public final class Disassembler {

    private static final String[] REG_NAMES = {
            "eax", "ebx", "ecx", "edx", "ebp", "esp",
            "reserved6", "reserved7", "al", "bl", "cl", "dl",
            "cr0", "cr2", "cr3", "ksp"};

    private Disassembler() {
    }

    /**
     * Disassembles one instruction.
     *
     * @param bytes   exactly {@link Decoder#LENGTH} bytes
     * @param address the address used as the base for PC-relative jumps:
     *            normally the virtual instruction address, or the physical
     *            address for a raw physical listing
     * @param symbols the symbol table in the same address space (name to
     *            address), may be empty
     * @return the assembly text, or {@code null} when the opcode is
     *         unknown
     * @throws IllegalArgumentException if the array has the wrong length
     */
    public static String disassembleInstruction(byte[] bytes, int address,
            Map<String, Integer> symbols) {
        DecodedInstruction ins = Decoder.decode(bytes);
        Map<Integer, String> reverse = reverseSymbols(symbols);
        String mem = memoryOperand(ins, reverse);
        switch (ins.getOpcode()) {
            case OpCodes.NOP:
                return "nop";
            case OpCodes.MOV_RM_R:
                if (ins.isImmFlag()) {
                    return "mov " + mem + ", " + imm(ins, reverse);
                }
                return "mov " + mem + ", " + reg(ins.getReg());
            case OpCodes.MOV_R_RM:
                if (ins.isImmFlag()) {
                    return "mov " + reg(ins.getReg()) + ", " + imm(ins, reverse);
                }
                return "mov " + reg(ins.getReg()) + ", "
                        + (ins.getMode() == DecodedInstruction.MODE_REG
                        ? reg(ins.getBase()) : mem);
            case OpCodes.MOVZX:
            case OpCodes.MOVSX: {
                String mnemonic = ins.getOpcode() == OpCodes.MOVZX ? "movzx" : "movsx";
                String width = ins.getWidth() == 16 ? "word " : "byte ";
                String source = ins.getMode() == DecodedInstruction.MODE_REG
                        ? reg(ins.getBase()) : width + mem;
                return mnemonic + " " + reg(ins.getReg()) + ", "
                        + (ins.getMode() == DecodedInstruction.MODE_REG
                        ? width + source : source);
            }
            case OpCodes.LEA:
                return "lea " + reg(ins.getReg()) + ", " + mem;
            case OpCodes.XCHG:
                return "xchg " + reg(ins.getReg()) + ", "
                        + (ins.getMode() == DecodedInstruction.MODE_REG
                        ? reg(ins.getBase()) : mem);
            case OpCodes.PUSH:
            case OpCodes.POP: {
                String mnemonic = ins.getOpcode() == OpCodes.PUSH ? "push" : "pop";
                return mnemonic + " "
                        + (ins.getMode() == DecodedInstruction.MODE_REG
                        ? reg(ins.getReg()) : mem);
            }
            case OpCodes.ADD:
            case OpCodes.SUB:
            case OpCodes.CMP:
            case OpCodes.AND:
            case OpCodes.OR:
            case OpCodes.XOR:
            case OpCodes.TEST: {
                String mnemonic = aluName(ins.getOpcode());
                if (ins.isImmFlag()) {
                    if (ins.isDirFlag()) {
                        return mnemonic + " " + reg(ins.getReg()) + ", " + imm(ins, reverse);
                    }
                    return mnemonic + " " + rm(ins) + ", " + imm(ins, reverse);
                }
                if (ins.isDirFlag()) {
                    return mnemonic + " " + reg(ins.getReg()) + ", " + rm(ins);
                }
                return mnemonic + " " + rm(ins) + ", " + reg(ins.getReg());
            }
            case OpCodes.INC:
            case OpCodes.DEC:
            case OpCodes.NEG:
            case OpCodes.NOT:
            case OpCodes.DIV:
            case OpCodes.IDIV: {
                String mnemonic = singleName(ins.getOpcode());
                return mnemonic + " "
                        + (ins.getMode() == DecodedInstruction.MODE_REG
                        ? reg(ins.getReg()) : mem);
            }
            case OpCodes.CDQ:
                return "cdq";
            case OpCodes.SHL:
            case OpCodes.SHR:
            case OpCodes.SAR: {
                String mnemonic = shiftName(ins.getOpcode());
                String count = ins.isCountFromCl() ? "cl" : "0x"
                        + Integer.toHexString(ins.getImm() & 0xFF);
                return mnemonic + " "
                        + (ins.getMode() == DecodedInstruction.MODE_REG
                        ? reg(ins.getReg()) : mem) + ", " + count;
            }
            case OpCodes.JMP:
            case OpCodes.JE:
            case OpCodes.JNE:
            case OpCodes.JL:
            case OpCodes.JG:
            case OpCodes.JLE:
            case OpCodes.JGE:
            case OpCodes.JA:
            case OpCodes.JAE:
            case OpCodes.JB:
            case OpCodes.JBE:
            case OpCodes.CALL:
                return jumpName(ins.getOpcode()) + " " + jumpTarget(ins, address, reverse);
            case OpCodes.RET:
                return "ret";
            case OpCodes.INT:
                return "int 0x" + Integer.toHexString(ins.getImm() & 0xFF);
            case OpCodes.IRET:
                return "iret";
            case OpCodes.HLT:
                return "hlt";
            case OpCodes.CLI:
                return "cli";
            case OpCodes.STI:
                return "sti";
            case OpCodes.LIDT:
                return "lidt " + mem;
            case OpCodes.IN:
                return ins.isImmFlag()
                        ? "in eax, 0x" + Integer.toHexString(ins.getImm() & 0xFF)
                        : "in eax, edx";
            case OpCodes.OUT:
                return ins.isImmFlag()
                        ? "out 0x" + Integer.toHexString(ins.getImm() & 0xFF) + ", eax"
                        : "out edx, eax";
            default:
                return null;
        }
    }

    /**
     * Disassembles a code segment: one listing line per instruction,
     * unknown opcodes as {@code db} data.
     *
     * @param segment the segment to disassemble
     * @param symbols the symbol table for symbolic output
     * @return the listing lines
     */
    public static Listing disassembleCode(Segment segment, Map<String, Integer> symbols) {
        List<ListingLine> lines = new ArrayList<>();
        byte[] data = segment.getData();
        int base = segment.getVirtualAddress();
        int offset = 0;
        while (offset < data.length) {
            int address = base + offset;
            if (offset + Decoder.LENGTH > data.length) {
                byte[] tail = new byte[data.length - offset];
                System.arraycopy(data, offset, tail, 0, tail.length);
                lines.add(new ListingLine(-1, address, dataText(tail), tail));
                break;
            }
            byte[] instruction = new byte[Decoder.LENGTH];
            System.arraycopy(data, offset, instruction, 0, Decoder.LENGTH);
            String text = disassembleInstruction(instruction, address, symbols);
            if (text == null) {
                lines.add(new ListingLine(-1, address, dataText(instruction), instruction));
            } else {
                lines.add(new ListingLine(-1, address, text, instruction));
            }
            offset += Decoder.LENGTH;
        }
        return new Listing(lines);
    }

    /**
     * Disassembles a data segment as {@code dd} words, the tail as
     * {@code db} bytes.
     *
     * @param segment the segment to disassemble
     * @return the listing lines
     */
    public static Listing disassembleData(Segment segment) {
        List<ListingLine> lines = new ArrayList<>();
        byte[] data = segment.getData();
        int base = segment.getVirtualAddress();
        int offset = 0;
        while (offset < data.length) {
            int address = base + offset;
            int count = Math.min(4, data.length - offset);
            int value = 0;
            for (int i = 0; i < count; i++) {
                value |= (data[offset + i] & 0xFF) << (8 * i);
            }
            byte[] raw = new byte[count];
            System.arraycopy(data, offset, raw, 0, count);
            String text = count == 4
                    ? "dd 0x" + Integer.toHexString(value)
                    : dataText(raw);
            lines.add(new ListingLine(-1, address, text, raw));
            offset += count;
        }
        return new Listing(lines);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static String rm(DecodedInstruction ins) {
        return ins.getMode() == DecodedInstruction.MODE_REG ? reg(ins.getBase())
                : memoryOperand(ins, reverseEmpty());
    }

    private static String memoryOperand(DecodedInstruction ins, Map<Integer, String> reverse) {
        switch (ins.getMode()) {
            case DecodedInstruction.MODE_ABS:
                return "[" + number(ins.getDisp(), reverse) + "]";
            case DecodedInstruction.MODE_BASE:
                return "[" + reg(ins.getBase()) + "]";
            case DecodedInstruction.MODE_BASE_DISP:
                return "[" + reg(ins.getBase()) + (ins.getDisp() == 0
                        ? "+0x0" : signed(ins.getDisp(), reverse)) + "]";
            case DecodedInstruction.MODE_INDEX: {
                return "[" + reg(ins.getBase()) + "+" + reg(ins.getIndex())
                        + "*" + ins.getScale()
                        + signed(ins.getDisp(), reverse) + "]";
            }
            default:
                return "[?]";
        }
    }

    private static String jumpTarget(DecodedInstruction ins, int address,
            Map<Integer, String> reverse) {
        if (ins.isImmFlag()) {
            int target = address + Decoder.LENGTH + ins.getImm();
            return number(target, reverse);
        }
        return ins.getMode() == DecodedInstruction.MODE_REG
                ? reg(ins.getReg()) : memoryOperand(ins, reverse);
    }

    private static String number(int value, Map<Integer, String> reverse) {
        String symbol = reverse.get(value);
        return symbol != null ? symbol : "0x" + Integer.toHexString(value);
    }

    private static String signed(int disp, Map<Integer, String> reverse) {
        if (disp == 0) {
            return "";
        }
        return disp > 0 ? "+" + number(disp, reverse) : "-0x" + Integer.toHexString(-disp);
    }

    private static String imm(DecodedInstruction ins, Map<Integer, String> reverse) {
        return number(ins.getImm(), reverse);
    }

    private static String reg(int code) {
        return code >= 0 && code < REG_NAMES.length ? REG_NAMES[code] : "reg" + code;
    }

    private static String dataText(byte[] bytes) {
        StringBuilder builder = new StringBuilder("db");
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(" 0x").append(Integer.toHexString(bytes[i] & 0xFF));
        }
        return builder.toString();
    }

    private static Map<Integer, String> reverseSymbols(Map<String, Integer> symbols) {
        Map<Integer, String> reverse = new TreeMap<>();
        if (symbols != null) {
            for (Map.Entry<String, Integer> entry : new TreeMap<>(symbols).entrySet()) {
                reverse.putIfAbsent(entry.getValue(), entry.getKey());
            }
        }
        return reverse;
    }

    private static Map<Integer, String> reverseEmpty() {
        return new TreeMap<>();
    }

    private static String aluName(int opcode) {
        switch (opcode) {
            case OpCodes.ADD: return "add";
            case OpCodes.SUB: return "sub";
            case OpCodes.CMP: return "cmp";
            case OpCodes.AND: return "and";
            case OpCodes.OR: return "or";
            case OpCodes.XOR: return "xor";
            default: return "test";
        }
    }

    private static String singleName(int opcode) {
        switch (opcode) {
            case OpCodes.INC: return "inc";
            case OpCodes.DEC: return "dec";
            case OpCodes.NEG: return "neg";
            case OpCodes.NOT: return "not";
            case OpCodes.DIV: return "div";
            default: return "idiv";
        }
    }

    private static String shiftName(int opcode) {
        switch (opcode) {
            case OpCodes.SHL: return "shl";
            case OpCodes.SHR: return "shr";
            default: return "sar";
        }
    }

    private static String jumpName(int opcode) {
        switch (opcode) {
            case OpCodes.JMP: return "jmp";
            case OpCodes.JE: return "je";
            case OpCodes.JNE: return "jne";
            case OpCodes.JL: return "jl";
            case OpCodes.JG: return "jg";
            case OpCodes.JLE: return "jle";
            case OpCodes.JGE: return "jge";
            case OpCodes.JA: return "ja";
            case OpCodes.JAE: return "jae";
            case OpCodes.JB: return "jb";
            case OpCodes.JBE: return "jbe";
            default: return "call";
        }
    }
}