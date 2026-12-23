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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.RegisterId;

/**
 * Tests for {@link StackModel}: the entry-count contract, the stack
 * pointer alignment, the {@code esp} marker, the handling of the
 * initially empty stack and the live, esp-relative value display.
 */
class StackModelTest {

    @Test
    @DisplayName("a null loader is refused")
    void nullLoaderRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new StackModel(null));
    }

    @Test
    @DisplayName("the entry count is clamped")
    void entryCountContract() {
        StackModel stack = new StackModel(TestMachines.sampleLoader());
        assertEquals(0, stack.getEntryCount(), "default");
        stack.setEntryCount(-2);
        assertEquals(0, stack.getEntryCount(), "clamped to zero");
    }

    @Test
    @DisplayName("the stack pointer is aligned down to a dword")
    void stackPointerAligned() {
        Loader loader = TestMachines.sampleLoader();
        StackModel stack = new StackModel(loader);
        loader.getRegisters().set(RegisterId.ESP, 0xBFFFF006);
        assertEquals(0xBFFFF004, stack.getStackPointer(),
                "rounded down to the containing dword");
    }

    @Test
    @DisplayName("the esp row is marked and the empty stack is unmapped")
    void emptyStackMarked() {
        StackModel stack = new StackModel(TestMachines.sampleLoader());
        stack.setEntryCount(2);
        String row0 = stack.getRow(0);
        String row1 = stack.getRow(1);
        assertAll(
                () -> assertTrue(row0.startsWith("> "), "esp row marked"),
                () -> assertTrue(row0.contains("BFFFF000"), row0),
                () -> assertTrue(row0.contains("<unmapped>"), row0),
                () -> assertTrue(row1.startsWith("  "), "other rows plain"),
                () -> assertTrue(row1.contains("BFFFF004"), row1));
    }

    @Test
    @DisplayName("the unmapped marker follows the selected language")
    void localizedUnmappedMarker() {
        StackModel stack = new StackModel(TestMachines.sampleLoader());
        stack.setEntryCount(1);
        stack.setMessages(Messages.forLocale(Locale.GERMAN));
        assertTrue(stack.getRow(0).contains("<nicht abgebildet>"));
    }

    @Test
    @DisplayName("the view follows esp and shows hex and decimal values")
    void followsEspAndShowsValue() {
        Loader loader = TestMachines.sampleLoader();
        for (int i = 0; i < 5; i++) {
            loader.getCpu().step();
        }
        loader.getRegisters().set(RegisterId.ESP, TestMachines.TOTAL_VA);
        StackModel stack = new StackModel(loader);
        stack.setEntryCount(1);
        stack.refresh();
        String row = stack.getRow(0);
        assertAll(
                () -> assertTrue(row.startsWith("> "), row),
                () -> assertTrue(row.contains("00401000"), row),
                () -> assertTrue(row.contains("00000019"),
                        "25 in hex, got: " + row),
                () -> assertTrue(row.contains("(25)"),
                        "25 in decimal, got: " + row));
    }
}