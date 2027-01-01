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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.RegisterId;
import pub.source.sysomat.machine.cpu.Registers;

/**
 * Tests for {@link CpuView}: the initial machine state after a load,
 * the hex and decimal formatting, the flag decoding and the live
 * update after a step.
 */
class CpuViewTest {

    @Test
    @DisplayName("a null loader is refused")
    void nullLoaderRefused() {
        assertThrows(IllegalArgumentException.class, () -> new CpuView(null));
    }

    @Test
    @DisplayName("a freshly loaded machine reads its initial state")
    void initialState() {
        CpuView cpu = new CpuView(TestMachines.sampleLoader());
        assertAll(
                () -> assertEquals("0x00400000",
                        cpu.getHex(RegisterId.EIP)),
                () -> assertEquals("0x00000000",
                        cpu.getHex(RegisterId.EAX)),
                () -> assertEquals("0xBFFFF000",
                        cpu.getHex(RegisterId.ESP)),
                () -> assertEquals("0", cpu.getDecimal(RegisterId.EAX)),
                () -> assertTrue(cpu.isPagingEnabled()),
                () -> assertEquals(3, cpu.getCpl()),
                () -> assertEquals(CpuState.RUNNING, cpu.getState()),
                () -> assertEquals(0L, cpu.getLogicalTime()));
    }

    @Test
    @DisplayName("the five status flags decode from eflags")
    void flagsDecode() {
        Loader loader = TestMachines.sampleLoader();
        CpuView cpu = new CpuView(loader);
        loader.getRegisters().set(RegisterId.EFLAGS,
                Registers.FLAG_CF | Registers.FLAG_OF);
        assertAll(
                () -> assertTrue(cpu.isCf()),
                () -> assertTrue(cpu.isOf()),
                () -> assertFalse(cpu.isZf()),
                () -> assertFalse(cpu.isSf()),
                () -> assertFalse(cpu.isIf()));
    }

    @Test
    @DisplayName("interrupts are enabled and arithmetic flags are clear initially")
    void flagsInitially() {
        CpuView cpu = new CpuView(TestMachines.sampleLoader());
        assertAll(
                () -> assertTrue(cpu.isIf(), "the loader enables interrupts"),
                () -> assertFalse(cpu.isCf()),
                () -> assertFalse(cpu.isZf()),
                () -> assertFalse(cpu.isSf()),
                () -> assertFalse(cpu.isOf()));
    }

    @Test
    @DisplayName("the view is live after a step")
    void liveAfterStep() {
        Loader loader = TestMachines.sampleLoader();
        CpuView cpu = new CpuView(loader);
        loader.getCpu().step();
        cpu.refresh();
        assertAll(
                () -> assertEquals("0x00400010",
                        cpu.getHex(RegisterId.EIP), "eip advanced"),
                () -> assertEquals("0x0000000A",
                        cpu.getHex(RegisterId.EAX), "mov eax, 10 ran"),
                () -> assertEquals(1L, cpu.getLogicalTime()));
    }

    @Test
    @DisplayName("address and bit-pattern registers print unsigned decimal")
    void decimalIsUnsignedForAddressRegisters() {
        Loader loader = TestMachines.sampleLoader();
        CpuView cpu = new CpuView(loader);

        assertEquals("3221221376", cpu.getDecimal(RegisterId.ESP),
                "the initial stack pointer 0xBFFFF000 is an address, "
                        + "not a negative number");

        for (RegisterId id : new RegisterId[] {RegisterId.EBP,
                RegisterId.ESP, RegisterId.EIP, RegisterId.EFLAGS,
                RegisterId.CR0, RegisterId.CR2, RegisterId.CR3,
                RegisterId.IDTR, RegisterId.KSP}) {
            loader.getRegisters().set(id, -1);
            assertEquals("4294967295", cpu.getDecimal(id),
                    id + " is an address/bit pattern and prints unsigned");
        }

        // CPL is constrained to 0 or 3, so it cannot be set to -1.
        // Verify it prints as unsigned for its valid values.
        loader.getRegisters().set(RegisterId.CPL, 3);
        assertEquals("3", cpu.getDecimal(RegisterId.CPL),
                "CPL 3 prints as unsigned decimal");
        loader.getRegisters().set(RegisterId.CPL, 0);
        assertEquals("0", cpu.getDecimal(RegisterId.CPL),
                "CPL 0 prints as unsigned decimal");
    }

    @Test
    @DisplayName("general arithmetic registers keep signed decimal")
    void decimalStaysSignedForArithmeticRegisters() {
        Loader loader = TestMachines.sampleLoader();
        CpuView cpu = new CpuView(loader);

        for (RegisterId id : new RegisterId[] {RegisterId.EAX,
                RegisterId.EBX, RegisterId.ECX, RegisterId.EDX}) {
            loader.getRegisters().set(id, -1);
            assertEquals("-1", cpu.getDecimal(id),
                    id + " is an arithmetic register and stays signed");
        }
        loader.getRegisters().set(RegisterId.EAX, -1);
        assertEquals("-1", cpu.getDecimal(RegisterId.EAX));
        loader.getRegisters().set(RegisterId.EAX, 42);
        assertEquals("42", cpu.getDecimal(RegisterId.EAX));
    }

    @Test
    @DisplayName("getValue reads any register generically")
    void genericRead() {
        Loader loader = TestMachines.sampleLoader();
        CpuView cpu = new CpuView(loader);
        assertEquals(loader.getRegisters().getEbx(),
                cpu.getValue(RegisterId.EBX));
        assertEquals(loader.getRegisters().getCr3(),
                cpu.getValue(RegisterId.CR3));
    }
}