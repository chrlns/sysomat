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
 * A decoded Teneon T386-SX instruction: the raw fields of the 16-byte encoding
 * plus symbolic text for listing, disassembly and golden tests. Decoding
 * is lenient; invalid opcodes, register codes and modes are reported as
 * #UD by the interpreter, not by the decoder.
 *
 * <p>See {@code docs/ISA.md} for the encoding.</p>
 */
public final class DecodedInstruction {

    /** Addressing mode: register operand. */
    public static final int MODE_REG = 0;
    /** Addressing mode: [disp32]. */
    public static final int MODE_ABS = 1;
    /** Addressing mode: [base]. */
    public static final int MODE_BASE = 2;
    /** Addressing mode: [base+disp32]. */
    public static final int MODE_BASE_DISP = 3;
    /** Addressing mode: [base+index*scale+disp32]. */
    public static final int MODE_INDEX = 4;

    private final int opcode;
    private final int reg;
    private final int mode;
    private final int base;
    private final int index;
    private final int scale;
    private final int width;
    private final boolean immFlag;
    private final boolean dirFlag;
    private final boolean countFromCl;
    private final int disp;
    private final int imm;

    /**
     * Builds a decoded instruction from raw fields.
     *
     * @param opcode      the opcode number
     * @param reg         register code of the reg field
     * @param mode        addressing mode (see MODE_ constants)
     * @param base        register code of the base field
     * @param index       register code of the index field
     * @param scale       index scale 1, 2 or 4, or -1 if invalid
     * @param width       movzx/movsx width 8 or 16, or -1 if invalid
     * @param immFlag     whether the rm operand is the imm32 field
     * @param dirFlag     arithmetic/logic direction
     * @param countFromCl whether the shift count comes from cl
     * @param disp        the disp32 field
     * @param imm         the imm32 field
     */
    public DecodedInstruction(int opcode, int reg, int mode, int base, int index,
            int scale, int width, boolean immFlag, boolean dirFlag, boolean countFromCl,
            int disp, int imm) {
        this.opcode = opcode;
        this.reg = reg;
        this.mode = mode;
        this.base = base;
        this.index = index;
        this.scale = scale;
        this.width = width;
        this.immFlag = immFlag;
        this.dirFlag = dirFlag;
        this.countFromCl = countFromCl;
        this.disp = disp;
        this.imm = imm;
    }

    /**
     * The opcode number.
     *
     * @return the opcode number
     */
    public int getOpcode() {
        return opcode;
    }

    /**
     * The register code of the reg field.
     *
     * @return the register code of the reg field
     */
    public int getReg() {
        return reg;
    }

    /**
     * The addressing mode, one of the {@code MODE_} constants.
     *
     * @return the addressing mode
     */
    public int getMode() {
        return mode;
    }

    /**
     * The register code of the base field.
     *
     * @return the register code of the base field
     */
    public int getBase() {
        return base;
    }

    /**
     * The register code of the index field.
     *
     * @return the register code of the index field
     */
    public int getIndex() {
        return index;
    }

    /**
     * The index scale.
     *
     * @return the index scale (1, 2, 4) or -1 if invalid
     */
    public int getScale() {
        return scale;
    }

    /**
     * The movzx/movsx width.
     *
     * @return the movzx/movsx width in bits (8, 16) or -1 if invalid
     */
    public int getWidth() {
        return width;
    }

    /**
     * Whether the rm operand is the imm32 field.
     *
     * @return whether the rm operand is the imm32 field
     */
    public boolean isImmFlag() {
        return immFlag;
    }

    /**
     * The arithmetic/logic direction bit: when set, the reg field is
     * the destination, otherwise the rm operand.
     *
     * @return the arithmetic/logic direction bit
     */
    public boolean isDirFlag() {
        return dirFlag;
    }

    /**
     * Whether the shift count comes from {@code cl} instead of the
     * imm8 field.
     *
     * @return whether the shift count comes from cl instead of imm8
     */
    public boolean isCountFromCl() {
        return countFromCl;
    }

    /**
     * The disp32 field, used as displacement or as PC-relative jump
     * target.
     *
     * @return the disp32 field
     */
    public int getDisp() {
        return disp;
    }

    /**
     * The imm32 field, used as immediate operand or shift count.
     *
     * @return the imm32 field
     */
    public int getImm() {
        return imm;
    }

    /**
     * Symbolic assembler-style text of this instruction, for listing,
     * disassembly and golden tests. Unknown opcodes render as a
     * {@code db} placeholder.
     *
     * @return the assembler-style text of this instruction
     */
    @Override
    public String toString() {
        String mnemonic = OpCodes.mnemonic(opcode);
        switch (opcode) {
            case OpCodes.NOP:
                return "nop";
            case OpCodes.MOV_RM_R:
                return mnemonic + " " + rmText() + ", " + (immFlag ? hex(imm) : regName(reg));
            case OpCodes.MOV_R_RM:
                return mnemonic + " " + regName(reg) + ", " + (immFlag ? hex(imm) : rmText());
            case OpCodes.MOVZX:
            case OpCodes.MOVSX:
                return mnemonic + " " + regName(reg) + ", " + sizePrefix() + rmText();
            case OpCodes.LEA:
                return mnemonic + " " + regName(reg) + ", " + memText();
            case OpCodes.XCHG:
                return mnemonic + " " + regName(reg) + ", " + rmText();
            case OpCodes.PUSH:
            case OpCodes.POP:
                return mnemonic + " " + singleOperandText();
            case OpCodes.ADD:
            case OpCodes.SUB:
            case OpCodes.CMP:
            case OpCodes.AND:
            case OpCodes.OR:
            case OpCodes.XOR:
            case OpCodes.TEST:
                String src = immFlag ? hex(imm) : rmText();
                return dirFlag
                        ? mnemonic + " " + regName(reg) + ", " + src
                        : mnemonic + " " + rmText() + ", " + regName(reg);
            case OpCodes.INC:
            case OpCodes.DEC:
            case OpCodes.NEG:
            case OpCodes.NOT:
            case OpCodes.DIV:
            case OpCodes.IDIV:
                return mnemonic + " " + singleOperandText();
            case OpCodes.IMUL:
                return mnemonic + " " + regName(reg) + ", " + rmText();
            case OpCodes.CDQ:
                return "cdq";
            case OpCodes.SHL:
            case OpCodes.SHR:
            case OpCodes.SAR:
                return mnemonic + " " + singleOperandText() + ", "
                        + (countFromCl ? "cl" : hex(imm & 0xFF));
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
                return mnemonic + " " + (immFlag ? "rel " + hex(disp) : rmText());
            case OpCodes.RET:
                return "ret";
            case OpCodes.INT:
                return "int " + hex(imm & 0xFF);
            case OpCodes.IRET:
                return "iret";
            case OpCodes.HLT:
                return "hlt";
            case OpCodes.CLI:
                return "cli";
            case OpCodes.STI:
                return "sti";
            case OpCodes.LIDT:
                return mnemonic + " " + memText();
            case OpCodes.IN:
                return "in eax, " + (countFromCl ? "dx" : hex(imm & 0xFF));
            case OpCodes.OUT:
                return "out " + (countFromCl ? "dx" : hex(imm & 0xFF)) + ", eax";
            default:
                return "db 0x" + Integer.toHexString(opcode);
        }
    }

    private String singleOperandText() {
        return mode == MODE_REG ? regName(reg) : memText();
    }

    private String rmText() {
        return mode == MODE_REG ? regName(base) : memText();
    }

    private String memText() {
        switch (mode) {
            case MODE_ABS:
                return "[" + hex(disp) + "]";
            case MODE_BASE:
                return "[" + regName(base) + "]";
            case MODE_BASE_DISP:
                return "[" + regName(base) + "+" + hex(disp) + "]";
            case MODE_INDEX:
                return "[" + regName(base) + "+" + regName(index) + "*" + scale
                        + "+" + hex(disp) + "]";
            default:
                return "[?]";
        }
    }

    private String sizePrefix() {
        if (width == 8) {
            return "byte ";
        }
        if (width == 16) {
            return "word ";
        }
        return "";
    }

    private static String regName(int code) {
        switch (code) {
            case 0: return "eax";
            case 1: return "ebx";
            case 2: return "ecx";
            case 3: return "edx";
            case 4: return "ebp";
            case 5: return "esp";
            case 8: return "al";
            case 9: return "bl";
            case 10: return "cl";
            case 11: return "dl";
            default: return "reg?";
        }
    }

    private static String hex(int value) {
        return "0x" + Integer.toHexString(value);
    }
}