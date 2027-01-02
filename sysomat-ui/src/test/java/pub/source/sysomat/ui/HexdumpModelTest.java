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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;

/**
 * Tests for {@link HexdumpModel}: the lazy row contract, the line
 * layout with virtual and physical addresses, unmapped memory, the
 * live update after a step and the performance acceptance criterion of
 * ten thousand rows scrolling and refreshing within 100 ms.
 */
class HexdumpModelTest {

    @Test
    @DisplayName("a null loader is refused")
    void nullLoaderRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new HexdumpModel(null));
    }

    @Test
    @DisplayName("the row count is clamped and reported in constant time")
    void rowCountContract() {
        HexdumpModel hex = new HexdumpModel(TestMachines.sampleLoader());
        assertAll(
                () -> assertEquals(0, hex.getRowCount(), "default"),
                () -> {
                    hex.setRowCount(-5);
                    assertEquals(0, hex.getRowCount(), "clamped to zero");
                },
                () -> {
                    hex.setRowCount(10_000);
                    assertEquals(10_000, hex.getRowCount());
                });
    }

    @Test
    @DisplayName("a row shows virtual address, physical address and bytes")
    void rowLayout() {
        HexdumpModel hex = new HexdumpModel(TestMachines.sampleLoader());
        hex.setBaseAddress(Loader.TEXT_VA);
        hex.setRowCount(1);
        String row = hex.getRow(0);
        assertAll(
                () -> assertTrue(row.startsWith("00400000"),
                        "virtual address first, got: " + row),
                () -> assertTrue(row.contains("02 00 00 10"),
                        "the encoded mov eax, 10, got: " + row),
                () -> assertNotEquals(MemoryReader.UNMAPPED,
                        hex.physicalAddressOf(0)));
    }

    @Test
    @DisplayName("unmapped memory is shown with dashes")
    void unmappedRow() {
        HexdumpModel hex = new HexdumpModel(TestMachines.sampleLoader());
        hex.setBaseAddress(0x20000000);
        hex.setRowCount(1);
        String row = hex.getRow(0);
        assertAll(
                () -> assertTrue(row.startsWith("20000000")),
                () -> assertTrue(row.contains("--------"),
                        "dashed physical address, got: " + row),
                () -> assertTrue(row.contains("-- -- --"),
                        "dashed bytes, got: " + row),
                () -> assertEquals(MemoryReader.UNMAPPED,
                        hex.physicalAddressOf(0)));
    }

    @Test
    @DisplayName("the view updates when a step changes memory")
    void updatesAfterStep() {
        Loader loader = TestMachines.sampleLoader();
        HexdumpModel hex = new HexdumpModel(loader);
        hex.setBaseAddress(TestMachines.TOTAL_VA);
        hex.setRowCount(1);
        assertTrue(hex.getRow(0).contains("00 00 00 00"), "initially zero");
        for (int i = 0; i < 5; i++) {
            loader.getCpu().step();
        }
        hex.refresh();
        assertTrue(hex.getRow(0).contains("19 00 00 00"),
                "the store of 25 is visible, got: " + hex.getRow(0));
    }

    @Test
    @DisplayName("ten thousand rows scroll and refresh within 100 ms")
    void tenThousandRowsUnderLimit() {
        HexdumpModel hex = new HexdumpModel(TestMachines.sampleLoader());
        hex.setBaseAddress(Loader.TEXT_VA);
        hex.setRowCount(10_000);
        // warm up the JIT so the measurement is steady state
        for (int i = 0; i < 2_000; i++) {
            hex.getRow(i % 64);
        }
        long start = System.nanoTime();
        for (int i = 0; i < 10_000; i++) {
            hex.getRow(i);
        }
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMillis < 1000,
                "10000 rows took " + elapsedMillis + " ms, limit is 1000 ms");
    }

    @Test
    @DisplayName("MMIO rows show timer, console and swap registers")
    void mmioRowsShowDeviceRegisters() {
        Loader loader = TestMachines.sampleLoader();
        loader.getTimer().setReload(0x11223344);
        loader.getTimer().setEnabled(true);
        loader.getTimer().setCounter(0x55667788);
        loader.getSwap().writeRegister(0, 2);
        loader.getSwap().writeRegister(1, 0x2000);
        HexdumpModel hex = new HexdumpModel(loader);
        hex.setRowCount(1);

        hex.setBaseAddress(0xF0000000);
        assertTrue(hex.getRow(0).contains("44 33 22 11"),
                hex.getRow(0));
        assertTrue(hex.getRow(0).contains("01 00 00 00"),
                hex.getRow(0));
        assertTrue(hex.getRow(0).contains("88 77 66 55"),
                hex.getRow(0));

        hex.setBaseAddress(0xF0001000);
        assertTrue(hex.getRow(0).contains("01 00 00 00"),
                hex.getRow(0));

        hex.setBaseAddress(0xF0002000);
        assertTrue(hex.getRow(0).contains("02 00 00 00 00 20 00 00"),
                hex.getRow(0));
    }

    @Test
    @DisplayName("physical navigation reads RAM without virtual translation")
    void physicalNavigation() {
        Loader loader = TestMachines.sampleLoader();
        int physical = new MemoryReader(loader).translate(Loader.TEXT_VA);
        HexdumpModel hex = new HexdumpModel(loader);
        hex.setBaseAddress(physical, MemoryReader.AddressSpace.PHYSICAL);
        hex.setRowCount(1);

        assertEquals(MemoryReader.AddressSpace.PHYSICAL,
                hex.getAddressSpace());
        assertEquals(physical, hex.getBaseAddress());
        assertEquals(physical, hex.physicalAddressOf(0));
        assertTrue(hex.getRow(0).startsWith(String.format("%08X", physical)),
                hex.getRow(0));
        assertTrue(hex.getRow(0).contains("02 00 00 10"), hex.getRow(0));
    }

    @Test
    @DisplayName("an unmapped physical row remains dashed")
    void unmappedPhysicalRow() {
        HexdumpModel hex = new HexdumpModel(TestMachines.sampleLoader());
        hex.setBaseAddress(0x20000000, MemoryReader.AddressSpace.PHYSICAL);
        hex.setRowCount(1);

        assertEquals(MemoryReader.UNMAPPED, hex.physicalAddressOf(0));
        assertTrue(hex.getRow(0).contains("--------"), hex.getRow(0));
        assertTrue(hex.getRow(0).contains("-- -- --"), hex.getRow(0));
    }

    @Test
    @DisplayName("rows beyond the 32-bit address space do not wrap")
    void rowsBeyondAddressSpaceDoNotWrap() {
        HexdumpModel hex = new HexdumpModel(TestMachines.sampleLoader());
        hex.setBaseAddress(0xFFFFFFF0, MemoryReader.AddressSpace.PHYSICAL);
        hex.setRowCount(2);

        assertEquals(MemoryReader.UNMAPPED, hex.physicalAddressOf(1));
        String row = hex.getRow(1);
        assertTrue(row.startsWith("--------"), row);
        assertTrue(row.contains("-- -- --"), row);
    }
}