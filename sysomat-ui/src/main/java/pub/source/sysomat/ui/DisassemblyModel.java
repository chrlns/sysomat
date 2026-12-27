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
package pub.source.sysomat.ui;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import pub.source.sysomat.lang.Disassembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.Decoder;

/**
 * Disassembly view of the code around a start address (task T7.2).
 * Because every Teneon T386-SX instruction is exactly {@link Decoder#LENGTH}
 * bytes and 16-byte aligned, the view steps the address by that length
 * and decodes each slot. Markers show the current {@code eip} ({@code >}),
 * a breakpoint ({@code B}), or both ({@code *}).
 *
 * <p>Symbols are not available from the {@link Loader} after a program
 * has been loaded, so the symbol table is empty and branch targets are
 * shown as addresses; {@link #setSymbols} allows a richer listing when
 * a symbol table becomes available. Physical mode is a raw listing: PC-relative
 * targets use the displayed physical address, and virtual symbols, EIP markers
 * and breakpoint markers are not applied. The class is headless.</p>
 */
public final class DisassemblyModel {

    private static final long ADDRESS_SPACE_SIZE = 0x1_0000_0000L;

    private final Loader loader;
    private final MemoryReader reader;
    private final int[] buffer = new int[Decoder.LENGTH];
    private final byte[] instruction = new byte[Decoder.LENGTH];

    private int startAddress;
    private int count;
    private MemoryReader.AddressSpace addressSpace =
            MemoryReader.AddressSpace.VIRTUAL;
    private Messages messages = Messages.forLocale(Locale.ENGLISH);
    private Map<String, Integer> symbols = Collections.emptyMap();
    private Set<Integer> breakpoints = Collections.emptySet();

    /**
     * Creates a new disassembly model observing the given machine.
     *
     * @param loader the machine to observe, not {@code null}
     */
    public DisassemblyModel(Loader loader) {
        this.loader = loader;
        this.reader = new MemoryReader(loader);
    }

    /** Sets the messages used for localized view markers. */
    void setMessages(Messages messages) {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        this.messages = messages;
    }

    /**
     * Sets the virtual address of the first instruction.
     *
     * @param startAddress the new virtual start address
     */
    public void setStartAddress(int startAddress) {
        setStartAddress(startAddress, MemoryReader.AddressSpace.VIRTUAL);
    }

    /**
     * Sets the address of the first instruction in the selected address
     * space. Physical mode is useful for inspecting a loaded image; EIP
     * and breakpoint markers remain virtual-address markers.
     *
     * @param startAddress  the new start address
     * @param addressSpace virtual or physical address space
     */
    public void setStartAddress(int startAddress,
            MemoryReader.AddressSpace addressSpace) {
        if (addressSpace == null) {
            throw new IllegalArgumentException(
                    "addressSpace must not be null");
        }
        this.startAddress = startAddress;
        this.addressSpace = addressSpace;
    }

    /**
     * Returns the address of the first instruction slot.
     *
     * @return the virtual or physical start address
     */
    public int getStartAddress() {
        return startAddress;
    }

    /**
     * Returns the address space of the instruction slots.
     *
     * @return virtual or physical address space
     */
    public MemoryReader.AddressSpace getAddressSpace() {
        return addressSpace;
    }

    /**
     * Sets the number of instruction slots to show.
     *
     * @param count the new count, clamped to zero and above
     */
    public void setCount(int count) {
        this.count = Math.max(0, count);
    }

    /**
     * Returns the number of instruction slots shown.
     *
     * @return the number of instruction slots shown
     */
    public int getCount() {
        return count;
    }

    /**
     * Replaces the symbol table used for symbolic branch targets.
     *
     * @param symbols name to address, may be empty but not
     *                {@code null}
     */
    public void setSymbols(Map<String, Integer> symbols) {
        this.symbols = symbols == null ? Collections.emptyMap() : symbols;
    }

    /**
     * Refreshes the breakpoint markers. Instruction bytes and {@code eip}
     * are still read live; the sorted CPU breakpoint list is copied once
     * per view refresh so formatting a row does not allocate a new list.
     */
    public void refresh() {
        breakpoints = Set.copyOf(loader.getCpu().getBreakpoints());
    }

    /**
     * Formats one instruction slot: an {@code eip}/breakpoint marker, the
     * address and the assembly text. Unmapped memory is shown through the
     * localized {@code view.unmapped} message; unknown opcodes as {@code ???}.
     * EIP and breakpoint markers are only meaningful in virtual mode.
     *
     * @param index the slot index, {@code 0 <= index < getCount()}
     * @return the formatted line
     */
    public String getRow(int index) {
        boolean valid = isValidAddress(index);
        int address = valid ? (int) addressOf(index) : 0;
        if (valid) {
            reader.readBytes(address, Decoder.LENGTH, buffer, addressSpace);
        } else {
            for (int i = 0; i < buffer.length; i++) {
                buffer[i] = -1;
            }
        }
        boolean virtual = valid
                && addressSpace == MemoryReader.AddressSpace.VIRTUAL;
        boolean atEip = virtual && address == loader.getRegisters().getEip();
        boolean atBreakpoint = virtual && breakpoints.contains(address);
        String marker;
        if (atEip && atBreakpoint) {
            marker = "* ";
        } else if (atEip) {
            marker = "> ";
        } else if (atBreakpoint) {
            marker = "B ";
        } else {
            marker = "  ";
        }
        StringBuilder line = new StringBuilder();
        if (valid) {
            line.append(String.format("%08X", address));
        } else {
            line.append("--------");
        }
        line.append(": ");
        if (!readInstruction()) {
            line.append(messages.get("view.unmapped"));
        } else {
            Map<String, Integer> activeSymbols = virtual
                    ? symbols : Collections.emptyMap();
            String text = Disassembler.disassembleInstruction(
                    instruction, address, activeSymbols);
            line.append(text != null ? text : unknownOpcode());
        }
        return marker + line;
    }

    /** Returns whether a slot remains inside the 32-bit address space. */
    boolean isValidAddress(int index) {
        long address = addressOf(index);
        return index >= 0 && address >= 0 && address < ADDRESS_SPACE_SIZE;
    }

    private long addressOf(int index) {
        return Integer.toUnsignedLong(startAddress)
                + (long) index * Decoder.LENGTH;
    }

    /**
     * Copies the read bytes into the decode buffer.
     *
     * @return {@code false} if any byte is unmapped
     */
    private boolean readInstruction() {
        for (int i = 0; i < buffer.length; i++) {
            if (buffer[i] < 0) {
                return false;
            }
            instruction[i] = (byte) buffer[i];
        }
        return true;
    }

    private String unknownOpcode() {
        return "??? (opcode 0x"
                + String.format("%02X", instruction[0] & 0xFF) + ")";
    }
}