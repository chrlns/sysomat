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
 * Decodes the 16-byte Teneon T386-SX instruction encoding into a
 * {@link DecodedInstruction}. Decoding is lenient: unknown opcodes,
 * register codes, modes and control-bit combinations are carried over and
 * reported as #UD by the interpreter, except for control bit 7 which is
 * reserved and ignored per docs/ISA.md section 1.1. See {@code docs/ISA.md}
 * section 1.
 */
public final class Decoder {

    /** The fixed instruction length in bytes. */
    public static final int LENGTH = 16;

    private Decoder() {
    }

    /**
     * Decodes one instruction.
     *
     * @param bytes exactly {@link #LENGTH} bytes
     * @return the decoded instruction
     * @throws IllegalArgumentException if the array has the wrong length
     */
    public static DecodedInstruction decode(byte[] bytes) {
        if (bytes == null || bytes.length != LENGTH) {
            throw new IllegalArgumentException("instruction must be " + LENGTH + " bytes");
        }
        int opcode = bytes[0] & 0xFF;
        int reg = bytes[1] & 0x0F;
        int mode = (bytes[1] >>> 4) & 0x0F;
        int base = bytes[2] & 0x0F;
        int index = (bytes[2] >>> 4) & 0x0F;
        int ctrl = bytes[3] & 0xFF;
        int scaleCode = ctrl & 0x3;
        int scale = scaleCode == 0 ? 1 : scaleCode == 1 ? 2 : scaleCode == 2 ? 4 : -1;
        int widthCode = (ctrl >>> 2) & 0x3;
        int width = widthCode == 0 ? 8 : widthCode == 1 ? 16 : -1;
        boolean immFlag = (ctrl & 0x10) != 0;
        boolean dirFlag = (ctrl & 0x20) != 0;
        boolean countFromCl = (ctrl & 0x40) != 0;
        int disp = littleEndianInt(bytes, 4);
        int imm = littleEndianInt(bytes, 8);
        return new DecodedInstruction(opcode, reg, mode, base, index, scale, width,
                immFlag, dirFlag, countFromCl, disp, imm);
    }

    private static int littleEndianInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF)
                | (bytes[offset + 1] & 0xFF) << 8
                | (bytes[offset + 2] & 0xFF) << 16
                | (bytes[offset + 3] & 0xFF) << 24;
    }
}