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
package pub.source.sysomat.machine.cpu;

/**
 * The Teneon T386-SX opcode numbers, the single source of truth for the opcode
 * table in {@code docs/ISA.md} section 3. The assembler in
 * {@code sysomat-lang} encodes with these constants, the disassembler and
 * the interpreter decode with them.
 */
public final class OpCodes {

    // --- transfer and stack ---
    /** nop. */
    public static final int NOP = 0x00;
    /** mov rm, r; with the IMM bit: mov rm, imm32. */
    public static final int MOV_RM_R = 0x01;
    /** mov r, rm; with the IMM bit: mov r, imm32. */
    public static final int MOV_R_RM = 0x02;
    /** movzx r, rm with 8 or 16 bit width. */
    public static final int MOVZX = 0x04;
    /** movsx r, rm with 8 or 16 bit width. */
    public static final int MOVSX = 0x05;
    /** lea r, m. */
    public static final int LEA = 0x06;
    /** xchg r, rm. */
    public static final int XCHG = 0x07;
    /** push rm. */
    public static final int PUSH = 0x08;
    /** pop rm. */
    public static final int POP = 0x09;

    // --- arithmetic and logic ---
    /** add, direction and immediate via control bits. */
    public static final int ADD = 0x10;
    /** sub. */
    public static final int SUB = 0x11;
    /** cmp, no write-back. */
    public static final int CMP = 0x12;
    /** and. */
    public static final int AND = 0x13;
    /** or. */
    public static final int OR = 0x14;
    /** xor. */
    public static final int XOR = 0x15;
    /** test, no write-back. */
    public static final int TEST = 0x16;
    /** inc rm. */
    public static final int INC = 0x17;
    /** dec rm. */
    public static final int DEC = 0x18;
    /** neg rm. */
    public static final int NEG = 0x19;
    /** not rm. */
    public static final int NOT = 0x1A;
    /** imul r, rm (signed, two operands). */
    public static final int IMUL = 0x1B;
    /** div rm (unsigned, edx:eax). */
    public static final int DIV = 0x1C;
    /** idiv rm (signed, edx:eax). */
    public static final int IDIV = 0x1D;
    /** cdq. */
    public static final int CDQ = 0x1E;

    // --- shifts ---
    /** shl rm, count. */
    public static final int SHL = 0x20;
    /** shr rm, count. */
    public static final int SHR = 0x21;
    /** sar rm, count. */
    public static final int SAR = 0x22;

    // --- jumps and calls (task T1.4) ---
    /** jmp. */
    public static final int JMP = 0x30;
    /** je / jz. */
    public static final int JE = 0x31;
    /** jne / jnz. */
    public static final int JNE = 0x32;
    /** jl (signed). */
    public static final int JL = 0x33;
    /** jg (signed). */
    public static final int JG = 0x34;
    /** jle (signed). */
    public static final int JLE = 0x35;
    /** jge (signed). */
    public static final int JGE = 0x36;
    /** ja (unsigned). */
    public static final int JA = 0x37;
    /** jae / jnb (unsigned). */
    public static final int JAE = 0x38;
    /** jb / jc (unsigned). */
    public static final int JB = 0x39;
    /** jbe (unsigned). */
    public static final int JBE = 0x3A;
    /** call. */
    public static final int CALL = 0x40;
    /** ret. */
    public static final int RET = 0x41;

    // --- system ---
    /** int n (task T2.1). */
    public static final int INT = 0x50;
    /** iret (task T2.1). */
    public static final int IRET = 0x51;
    /** hlt. */
    public static final int HLT = 0x52;
    /** cli. */
    public static final int CLI = 0x53;
    /** sti. */
    public static final int STI = 0x54;
    /** lidt m (task T2.1). */
    public static final int LIDT = 0x55;
    /** in eax, port (task T2.2). */
    public static final int IN = 0x56;
    /** out port, eax (task T2.2). */
    public static final int OUT = 0x57;

    private OpCodes() {
    }

    /**
     * The primary mnemonic of an opcode, used by the disassembler and
     * the instruction listing.
     *
     * @param opcode the opcode number
     * @return the primary mnemonic, or a placeholder for unknown opcodes
     */
    public static String mnemonic(int opcode) {
        switch (opcode) {
            case NOP: return "nop";
            case MOV_RM_R: return "mov";
            case MOV_R_RM: return "mov";
            case MOVZX: return "movzx";
            case MOVSX: return "movsx";
            case LEA: return "lea";
            case XCHG: return "xchg";
            case PUSH: return "push";
            case POP: return "pop";
            case ADD: return "add";
            case SUB: return "sub";
            case CMP: return "cmp";
            case AND: return "and";
            case OR: return "or";
            case XOR: return "xor";
            case TEST: return "test";
            case INC: return "inc";
            case DEC: return "dec";
            case NEG: return "neg";
            case NOT: return "not";
            case IMUL: return "imul";
            case DIV: return "div";
            case IDIV: return "idiv";
            case CDQ: return "cdq";
            case SHL: return "shl";
            case SHR: return "shr";
            case SAR: return "sar";
            case JMP: return "jmp";
            case JE: return "je";
            case JNE: return "jne";
            case JL: return "jl";
            case JG: return "jg";
            case JLE: return "jle";
            case JGE: return "jge";
            case JA: return "ja";
            case JAE: return "jae";
            case JB: return "jb";
            case JBE: return "jbe";
            case CALL: return "call";
            case RET: return "ret";
            case INT: return "int";
            case IRET: return "iret";
            case HLT: return "hlt";
            case CLI: return "cli";
            case STI: return "sti";
            case LIDT: return "lidt";
            case IN: return "in";
            case OUT: return "out";
            default: return "db 0x" + Integer.toHexString(opcode);
        }
    }
}