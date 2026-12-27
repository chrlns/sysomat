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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.RegisterId;

/**
 * Tests for {@link DisassemblyModel}: the decoded mnemonics, the
 * {@code eip} marker that follows the running instruction across a
 * step, unmapped memory and the optional symbol table.
 */
class DisassemblyModelTest {

    private static DisassemblyModel sample() {
        DisassemblyModel dis =
                new DisassemblyModel(TestMachines.sampleLoader());
        dis.setStartAddress(Loader.TEXT_VA);
        dis.setCount(6);
        return dis;
    }

    @Test
    @DisplayName("a null loader is refused")
    void nullLoaderRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new DisassemblyModel(null));
    }

    @Test
    @DisplayName("the count is clamped")
    void countContract() {
        DisassemblyModel dis =
                new DisassemblyModel(TestMachines.sampleLoader());
        assertEquals(0, dis.getCount(), "default");
        dis.setCount(-3);
        assertEquals(0, dis.getCount(), "clamped to zero");
    }

    @Test
    @DisplayName("the sample disassembles to its mnemonics")
    void decodesSample() {
        DisassemblyModel dis = sample();
        assertAll(
                () -> assertTrue(dis.getRow(0).contains("mov eax, 0xa"),
                        dis.getRow(0)),
                () -> assertTrue(dis.getRow(1).contains("mov ebx, 0x14"),
                        dis.getRow(1)),
                () -> assertTrue(dis.getRow(2).contains("add eax, ebx"),
                        dis.getRow(2)),
                () -> assertTrue(dis.getRow(3).contains("sub eax, 0x5"),
                        dis.getRow(3)),
                () -> assertTrue(dis.getRow(4).contains("mov [0x401000], eax"),
                        dis.getRow(4)),
                () -> assertTrue(dis.getRow(5).contains("jmp"),
                        dis.getRow(5)));
    }

    @Test
    @DisplayName("the eip row is marked and moves with a step")
    void eipMarkerMoves() {
        Loader loader = TestMachines.sampleLoader();
        DisassemblyModel dis = new DisassemblyModel(loader);
        dis.setStartAddress(Loader.TEXT_VA);
        dis.setCount(6);
        assertTrue(dis.getRow(0).startsWith("> "), "entry is running");
        assertTrue(dis.getRow(1).startsWith("  "), "others are not");
        loader.getCpu().step();
        dis.refresh();
        assertAll(
                () -> assertTrue(dis.getRow(0).startsWith("  "),
                        "the finished instruction loses the marker"),
                () -> assertTrue(dis.getRow(1).startsWith("> "),
                        "the next instruction gains it"),
                () -> assertTrue(dis.getRow(1).contains("mov ebx, 0x14")));
    }

    @Test
    @DisplayName("unmapped memory is shown as <unmapped>")
    void unmappedSlot() {
        DisassemblyModel dis =
                new DisassemblyModel(TestMachines.sampleLoader());
        dis.setStartAddress(0x20000000);
        dis.setCount(1);
        String row = dis.getRow(0);
        assertTrue(row.startsWith("  "), "not running");
        assertTrue(row.contains("<unmapped>"), row);
    }

    @Test
    @DisplayName("the unmapped marker follows the selected language")
    void localizedUnmappedMarker() {
        DisassemblyModel dis = new DisassemblyModel(TestMachines.sampleLoader());
        dis.setStartAddress(0x20000000);
        dis.setCount(1);
        dis.setMessages(Messages.forLocale(Locale.GERMAN));
        assertTrue(dis.getRow(0).contains("<nicht abgebildet>"));
    }

    @Test
    @DisplayName("breakpoints are marked and combine with the eip marker")
    void breakpointMarkers() {
        Loader loader = TestMachines.sampleLoader();
        DisassemblyModel dis = new DisassemblyModel(loader);
        dis.setStartAddress(Loader.TEXT_VA);
        dis.setCount(2);
        loader.getCpu().addBreakpoint(Loader.TEXT_VA + 16);
        dis.refresh();
        assertTrue(dis.getRow(0).startsWith("> "), dis.getRow(0));
        assertTrue(dis.getRow(1).startsWith("B "), dis.getRow(1));

        loader.getCpu().addBreakpoint(Loader.TEXT_VA);
        dis.refresh();
        assertTrue(dis.getRow(0).startsWith("* "), dis.getRow(0));
    }

    @Test
    @DisplayName("a provided symbol table names branch targets")
    void symbolsNameTargets() {
        DisassemblyModel dis = sample();
        dis.setSymbols(Map.of("start", Loader.TEXT_VA));
        assertTrue(dis.getRow(5).contains("start"),
                "jmp start, got: " + dis.getRow(5));
    }

    @Test
    @DisplayName("physical disassembly reads bytes but keeps virtual markers disabled")
    void physicalDisassemblyKeepsVirtualMarkersDisabled() {
        Loader loader = TestMachines.sampleLoader();
        int physical = new MemoryReader(loader).translate(Loader.TEXT_VA);
        loader.getRegisters().set(RegisterId.EIP, physical);
        loader.getCpu().addBreakpoint(physical);
        DisassemblyModel dis = new DisassemblyModel(loader);
        dis.setStartAddress(physical, MemoryReader.AddressSpace.PHYSICAL);
        dis.setCount(1);
        dis.refresh();

        String row = dis.getRow(0);
        assertEquals(MemoryReader.AddressSpace.PHYSICAL,
                dis.getAddressSpace());
        assertTrue(row.startsWith("  "), row);
        assertTrue(row.contains(String.format("%08X", physical)), row);
        assertTrue(row.contains("mov eax, 0xa"), row);
    }

    @Test
    @DisplayName("a null address space is refused")
    void nullAddressSpaceRefused() {
        DisassemblyModel dis = sample();
        assertThrows(IllegalArgumentException.class,
                () -> dis.setStartAddress(Loader.TEXT_VA, null));
    }

    @Test
    @DisplayName("slots beyond the 32-bit address space do not wrap")
    void slotsBeyondAddressSpaceDoNotWrap() {
        DisassemblyModel dis = new DisassemblyModel(TestMachines.sampleLoader());
        dis.setStartAddress(0xFFFFFFF0, MemoryReader.AddressSpace.PHYSICAL);
        dis.setCount(2);

        String row = dis.getRow(1);
        assertTrue(row.startsWith("  --------"), row);
        assertTrue(row.contains("<unmapped>"), row);
    }
}