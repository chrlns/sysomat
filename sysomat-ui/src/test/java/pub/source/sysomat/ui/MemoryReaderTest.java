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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.RegisterId;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.mmu.Mmu;

/**
 * Tests for {@link MemoryReader}: the side-effect-free translation,
 * the byte and word reads, the batched read and the guards that turn
 * unmapped or out-of-range addresses into {@code -1} instead of an
 * exception.
 */
class MemoryReaderTest {

    @Test
    @DisplayName("a null loader is refused")
    void nullLoaderRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new MemoryReader(null));
    }

    @Test
    @DisplayName("a mapped code address translates into a frame")
    void mappedTranslates() {
        Loader loader = TestMachines.sampleLoader();
        MemoryReader reader = new MemoryReader(loader);
        int text = reader.translate(Loader.TEXT_VA);
        int next = reader.translate(Loader.TEXT_VA + 0x10);
        assertAll(
                () -> assertNotEquals(MemoryReader.UNMAPPED, text),
                () -> assertEquals(text & ~0xFFF, next & ~0xFFF,
                        "both addresses share the .text page"));
    }

    @Test
    @DisplayName("an unmapped address translates to UNMAPPED")
    void unmappedTranslates() {
        MemoryReader reader = new MemoryReader(TestMachines.sampleLoader());
        assertEquals(MemoryReader.UNMAPPED,
                reader.translate(0x20000000), "far user address");
        assertEquals(MemoryReader.UNMAPPED, reader.readByte(0x20000000));
    }

    @Test
    @DisplayName("reads return the encoded instruction bytes")
    void readsCodeBytes() {
        MemoryReader reader = new MemoryReader(TestMachines.sampleLoader());
        // "mov eax, 10": opcode 0x02, the immediate 10 at byte offset 8
        assertAll(
                () -> assertEquals(0x02, reader.readByte(Loader.TEXT_VA)),
                () -> assertEquals(0x0A,
                        reader.readByte(Loader.TEXT_VA + 8)),
                () -> assertEquals(0x10000002,
                        reader.readWord(Loader.TEXT_VA),
                        "little endian over bytes 02 00 00 10"));
    }

    @Test
    @DisplayName("a batched read returns the encoded bytes")
    void batchedReadReturnsCodeBytes() {
        MemoryReader reader = new MemoryReader(TestMachines.sampleLoader());
        int[] buffer = new int[16];
        reader.readBytes(Loader.TEXT_VA, 16, buffer);
        assertAll(
                () -> assertEquals(0x02, buffer[0], "opcode of mov eax, 10"),
                () -> {
                    for (int value : buffer) {
                        assertTrue(value >= 0, "the .text page is mapped");
                    }
                });
    }

    @Test
    @DisplayName("a batched read marks unmapped bytes with -1")
    void batchedReadMarksUnmapped() {
        MemoryReader reader = new MemoryReader(TestMachines.sampleLoader());
        int[] buffer = new int[8];
        reader.readBytes(0x20000000, 8, buffer);
        for (int value : buffer) {
            assertEquals(-1, value, "nothing is mapped there");
        }
    }

    @Test
    @DisplayName("a batched read crosses a page boundary correctly")
    void batchedReadCrossesPageBoundary() {
        MemoryReader reader = new MemoryReader(TestMachines.sampleLoader());
        int[] buffer = new int[16];
        // 0x400FF8..0x401008 spans the .text and the .data page
        reader.readBytes(Loader.TEXT_VA + 0xFF8, 16, buffer);
        assertAll(
                () -> assertTrue(buffer[0] >= 0, "end of the .text page"),
                () -> assertTrue(buffer[15] >= 0, "start of the .data page"));
    }

    @Test
    @DisplayName("with paging off the translation is the identity")
    void pagingOffIsIdentity() {
        Loader loader = TestMachines.sampleLoader();
        loader.getRegisters().set(RegisterId.CR0, 0);
        MemoryReader reader = new MemoryReader(loader);
        assertAll(
                () -> assertEquals(0x2000, reader.translate(0x2000)),
                () -> assertEquals(MemoryReader.UNMAPPED,
                        reader.translate(Loader.TEXT_VA),
                        "0x400000 lies beyond the 1 MiB of RAM"));
    }

    @Test
    @DisplayName("out-of-range addresses read as -1 without throwing")
    void outOfRangeIsSafe() {
        MemoryReader reader = new MemoryReader(TestMachines.sampleLoader());
        int[] buffer = new int[4];
        assertAll(
                () -> assertEquals(-1, reader.readByte(0xFFFFFFF0)),
                () -> assertDoesNotThrow(() ->
                        reader.readBytes(0xFFFFFFF0, 4, buffer)));
    }

    @Test
    @DisplayName("the reader does not change the machine")
    void readerIsSideEffectFree() {
        Loader loader = TestMachines.sampleLoader();
        Registers before = loader.getRegisters();
        int cr3 = before.getCr3();
        int eflags = before.getEflags();
        MemoryReader reader = new MemoryReader(loader);
        reader.readBytes(Loader.TEXT_VA, 64, new int[64]);
        reader.translate(TestMachines.TOTAL_VA);
        assertAll(
                () -> assertEquals(cr3, loader.getRegisters().getCr3()),
                () -> assertEquals(eflags, loader.getRegisters().getEflags(),
                        "the A/D bits must not be touched"));
    }

    @Test
    @DisplayName("MMIO registers are observed without changing device state")
    void mmioRegistersAreObservedWithoutSideEffects() {
        Loader loader = TestMachines.sampleLoader();
        loader.getTimer().setReload(6);
        loader.getTimer().setEnabled(true);
        loader.getTimer().setCounter(5);
        loader.getSwap().writeRegister(0, 2);
        loader.getSwap().writeRegister(1, 0x2000);
        MemoryReader reader = new MemoryReader(loader);
        int[] bytes = new int[16];

        assertAll(
                () -> assertEquals(6, reader.readWord(0xF0000000)),
                () -> assertEquals(1, reader.readWord(0xF0000004)),
                () -> assertEquals(5, reader.readWord(0xF0000008)),
                () -> assertEquals(1, reader.readWord(0xF0001004)),
                () -> assertEquals(2, reader.readWord(0xF0002000)),
                () -> assertEquals(0x2000, reader.readWord(0xF0002004)),
                () -> assertEquals(-1, reader.readByte(0xF0000000)),
                () -> assertEquals(0, reader.readWord(0xF0000002)),
                () -> assertEquals(MemoryReader.UNMAPPED,
                        reader.translate(0xF000000C)),
                () -> assertDoesNotThrow(() -> reader.readBytes(
                        0xF0000000, bytes.length, bytes)));

        assertAll(
                () -> assertEquals(6, bytes[0]),
                () -> assertEquals(0, bytes[1]),
                () -> assertEquals(0, bytes[2]),
                () -> assertEquals(0, bytes[3]),
                () -> assertEquals(1, bytes[4]),
                () -> assertEquals(5, bytes[8]),
                () -> assertEquals(-1, bytes[12]),
                () -> assertEquals(6, loader.getTimer().getReload()),
                () -> assertEquals(5, loader.getTimer().getCounter()),
                () -> assertTrue(loader.getTimer().isEnabled()),
                () -> assertEquals(2, loader.getSwap().getSlot()),
                () -> assertEquals(0x2000, loader.getSwap().getFrame()),
                () -> assertTrue(loader.getConsole().getOutput().isEmpty()));
    }

    @Test
    @DisplayName("physical addresses bypass translation and include MMIO")
    void physicalAddressesBypassTranslationAndIncludeMmio() {
        Loader loader = TestMachines.sampleLoader();
        loader.getTimer().setReload(9);
        MemoryReader reader = new MemoryReader(loader);
        int physical = reader.translate(Loader.TEXT_VA);

        assertAll(
                () -> assertEquals(physical,
                        reader.translate(physical,
                                MemoryReader.AddressSpace.PHYSICAL)),
                () -> assertEquals(reader.readByte(Loader.TEXT_VA),
                        reader.readByte(physical,
                                MemoryReader.AddressSpace.PHYSICAL)),
                () -> assertEquals(9, reader.readWord(0xF0000000,
                        MemoryReader.AddressSpace.PHYSICAL)));

        loader.getRegisters().set(RegisterId.CR0, 0);
        assertAll(
                () -> assertEquals(0xF0000000,
                        reader.translate(0xF0000000)),
                () -> assertEquals(9, reader.readWord(0xF0000000)));
    }

    @Test
    @DisplayName("a batched read re-translates at a virtual page boundary")
    void batchedReadRetranslatesAtVirtualPageBoundary() {
        Loader loader = TestMachines.sampleLoader();
        int cr3 = loader.getRegisters().getCr3();
        int directoryEntry = loader.getMemory().readWord(cr3
                + ((Loader.TEXT_VA >>> 22) & 0x3FF) * 4);
        int table = directoryEntry & Mmu.FRAME_MASK;
        int dataPte = table + ((TestMachines.TOTAL_VA >>> 12) & 0x3FF) * 4;
        int newFrame = 0x80000;
        loader.getMemory().writeWord(dataPte,
                newFrame | Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW);
        for (int i = 0; i < 16; i++) {
            loader.getMemory().writeByte(newFrame + i, 0x5A + i);
        }
        MemoryReader reader = new MemoryReader(loader);
        int[] buffer = new int[16];

        reader.readBytes(Loader.TEXT_VA + 0xFF8, buffer.length, buffer);

        for (int i = 0; i < buffer.length; i++) {
            assertEquals(reader.readByte(Loader.TEXT_VA + 0xFF8 + i),
                    buffer[i], "byte " + i + " must use its own mapping");
        }
        for (int i = 8; i < buffer.length; i++) {
            assertEquals(0x5A + i - 8, buffer[i],
                    "the second page uses the new physical frame");
        }
    }
}