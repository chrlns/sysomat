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
package pub.source.sysomat.machine.devices;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for the console device of task T2.3 (AGENTS.md section 4.5).
 */
class ConsoleDeviceTest {

    @Test
    void exposesItsRegisterLayout() {
        ConsoleDevice console = new ConsoleDevice();
        assertEquals(0x60, console.getPortBase());
        assertEquals(0xF0001000, console.getMmioBase());
        assertEquals(2, console.getRegisterCount());
    }

    @Test
    void dataWritesAppendCharacters() {
        ConsoleDevice console = new ConsoleDevice();
        console.writeRegister(ConsoleDevice.REG_DATA, 'H');
        console.writeRegister(ConsoleDevice.REG_DATA, 'i');
        assertEquals("Hi", console.getOutputText());
        assertEquals(java.util.List.of(72, 105), console.getOutput());
    }

    @Test
    void writesKeepOnlyTheLowByte() {
        ConsoleDevice console = new ConsoleDevice();
        console.writeRegister(ConsoleDevice.REG_DATA, 0x141);
        assertEquals("A", console.getOutputText());
    }

    @Test
    void statusIsAlwaysReadyAndReadOnly() {
        ConsoleDevice console = new ConsoleDevice();
        assertEquals(ConsoleDevice.STATUS_READY,
                console.readRegister(ConsoleDevice.REG_STATUS));
        console.writeRegister(ConsoleDevice.REG_STATUS, 0);
        assertEquals(ConsoleDevice.STATUS_READY,
                console.readRegister(ConsoleDevice.REG_STATUS));
    }

    @Test
    void dataReadReturnsZeroBecauseInputIsSeparate() {
        ConsoleDevice console = new ConsoleDevice();
        assertEquals(0, console.readRegister(ConsoleDevice.REG_DATA));
    }

    @Test
    void consoleNeverFires() {
        ConsoleDevice console = new ConsoleDevice();
        assertEquals(-1, console.tick());
    }

    @Test
    void outputListIsUnmodifiable() {
        ConsoleDevice console = new ConsoleDevice();
        console.writeRegister(ConsoleDevice.REG_DATA, 'x');
        assertThrows(UnsupportedOperationException.class,
                () -> console.getOutput().add((int) 'y'));
    }

    @Test
    void invalidRegisterIndexIsRejected() {
        ConsoleDevice console = new ConsoleDevice();
        assertThrows(IllegalArgumentException.class, () -> console.readRegister(2));
        assertThrows(IllegalArgumentException.class,
                () -> console.writeRegister(2, 1));
    }
}