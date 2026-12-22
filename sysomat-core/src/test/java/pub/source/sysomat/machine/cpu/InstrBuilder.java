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
 * Test helper that assembles the 16-byte Teneon T386-SX instruction encoding.
 * See {@code docs/ISA.md} section 1.
 */
final class InstrBuilder {

    private int opcode;
    private int reg;
    private int mode;
    private int base;
    private int index;
    private int scaleCode;
    private int widthCode;
    private int ctrlExtra;
    private int disp;
    private int imm;

    private InstrBuilder(int opcode) {
        this.opcode = opcode;
    }

    /**
     * @param opcode the opcode number
     * @return a builder for one instruction
     */
    static InstrBuilder of(int opcode) {
        return new InstrBuilder(opcode);
    }

    InstrBuilder reg(int code) {
        reg = code;
        return this;
    }

    InstrBuilder mode(int value) {
        mode = value;
        return this;
    }

    InstrBuilder base(int code) {
        base = code;
        return this;
    }

    InstrBuilder index(int code) {
        index = code;
        return this;
    }

    /**
     * @param value the index scale 1, 2 or 4
     */
    InstrBuilder scale(int value) {
        if (value == 1) {
            scaleCode = 0;
        } else if (value == 2) {
            scaleCode = 1;
        } else if (value == 4) {
            scaleCode = 2;
        } else {
            scaleCode = 3;
        }
        return this;
    }

    /**
     * @param value the movzx/movsx width 8 or 16
     */
    InstrBuilder width(int value) {
        if (value == 8) {
            widthCode = 0;
        } else if (value == 16) {
            widthCode = 1;
        } else {
            widthCode = 2;
        }
        return this;
    }

    InstrBuilder immFlag() {
        ctrlExtra |= 0x10;
        return this;
    }

    InstrBuilder dirFlag() {
        ctrlExtra |= 0x20;
        return this;
    }

    InstrBuilder countFromCl() {
        ctrlExtra |= 0x40;
        return this;
    }

    InstrBuilder disp(int value) {
        disp = value;
        return this;
    }

    InstrBuilder imm(int value) {
        imm = value;
        return this;
    }

    /**
     * @return the 16 instruction bytes
     */
    byte[] build() {
        byte[] bytes = new byte[Decoder.LENGTH];
        bytes[0] = (byte) opcode;
        bytes[1] = (byte) ((reg & 0x0F) | (mode << 4));
        bytes[2] = (byte) ((base & 0x0F) | (index << 4));
        bytes[3] = (byte) ((scaleCode & 0x3) | (widthCode << 2) | ctrlExtra);
        put(bytes, 4, disp);
        put(bytes, 8, imm);
        return bytes;
    }

    private static void put(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) value;
        bytes[offset + 1] = (byte) (value >>> 8);
        bytes[offset + 2] = (byte) (value >>> 16);
        bytes[offset + 3] = (byte) (value >>> 24);
    }
}