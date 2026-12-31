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
package pub.source.sysomat.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.BinaryFormat;
import pub.source.sysomat.lang.Loader;

/** Tests for the browser-local, read-only hexdump model. */
class WebMemoryTest {

    @Test
    void rowsShowVirtualAndPhysicalAddressesAndBytes() {
        Loader loader = sampleLoader();

        String row = WebMemory.rows(loader, Loader.TEXT_VA, 1, WebMemory.VIRTUAL);

        assertTrue(row.startsWith("00400000  "), row);
        assertTrue(row.contains("01 02 03 04"), row);
        String[] fields = row.split("  +");
        assertNotEquals("--------", fields[1], row);
        int physical = Integer.parseUnsignedInt(fields[1], 16);
        String physicalRow = WebMemory.rows(loader, physical, 1,
                WebMemory.PHYSICAL);
        assertTrue(physicalRow.startsWith(fields[1] + "  " + fields[1]),
                physicalRow);
        assertTrue(physicalRow.contains("01 02 03 04"), physicalRow);
    }

    @Test
    void unmappedRowsAndAddressOverflowUseDashes() {
        Loader loader = sampleLoader();

        String unmapped = WebMemory.rows(loader, 0x20000000, 1,
                WebMemory.VIRTUAL);
        String[] rows = WebMemory.rows(loader, 0xFFFFFFF0, 2,
                WebMemory.VIRTUAL).split("\\n");

        assertTrue(unmapped.startsWith("20000000  --------"), unmapped);
        assertTrue(unmapped.contains("-- -- --"), unmapped);
        assertTrue(rows[1].startsWith("--------"), rows[1]);
        assertTrue(rows[1].contains("-- -- --"), rows[1]);
    }

    @Test
    void mmioRowsShowDeviceRegisters() {
        Loader loader = sampleLoader();
        loader.getTimer().setReload(0x11223344);
        loader.getTimer().setEnabled(true);
        loader.getTimer().setCounter(0x55667788);
        loader.getSwap().writeRegister(0, 2);
        loader.getSwap().writeRegister(1, 0x2000);

        String timer = WebMemory.rows(loader, 0xF0000000, 1, WebMemory.VIRTUAL);
        String swap = WebMemory.rows(loader, 0xF0002000, 1, WebMemory.VIRTUAL);

        assertTrue(timer.contains("44 33 22 11"), timer);
        assertTrue(timer.contains("01 00 00 00"), timer);
        assertTrue(timer.contains("88 77 66 55"), timer);
        assertTrue(swap.contains("02 00 00 00 00 20 00 00"), swap);
    }

    @Test
    void observationDoesNotChangeCpuOrPagingState() {
        Loader loader = sampleLoader();
        int cr3 = loader.getRegisters().getCr3();
        int eflags = loader.getRegisters().getEflags();
        long logicalTime = loader.getCpu().getLogicalTime();

        WebMemory.rows(loader, Loader.TEXT_VA, 4, WebMemory.VIRTUAL);

        assertEquals(cr3, loader.getRegisters().getCr3());
        assertEquals(eflags, loader.getRegisters().getEflags());
        assertEquals(logicalTime, loader.getCpu().getLogicalTime());
    }

    @Test
    void invalidRequestsAreRejected() {
        Loader loader = sampleLoader();

        assertThrows(IllegalArgumentException.class,
                () -> WebMemory.rows(loader, 0, -1, WebMemory.VIRTUAL));
        assertThrows(IllegalArgumentException.class,
                () -> WebMemory.rows(loader, 0, 4097, WebMemory.VIRTUAL));
        assertThrows(IllegalArgumentException.class,
                () -> WebMemory.rows(loader, 0, 1, 99));
        assertThrows(IllegalArgumentException.class,
                () -> WebMemory.rows(null, 0, 1, WebMemory.VIRTUAL));
    }

    private static Loader sampleLoader() {
        try {
            Loader loader = new Loader();
            byte[] image = BinaryFormat.write(new Assembler().assemble(
                    "section .text\nstart:\n    db 1, 2, 3, 4, 65, 66\n"));
            loader.loadBinary(image);
            return loader;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
