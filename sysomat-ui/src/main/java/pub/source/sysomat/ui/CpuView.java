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

import java.util.EnumSet;
import java.util.Set;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.RegisterId;
import pub.source.sysomat.machine.cpu.Registers;

/**
 * Live view of the processor state for the register and flags panel
 * (task T7.2). Every getter reads the current machine directly, so the
 * view is always up to date after a step without an explicit refresh;
 * {@link #refresh()} is a no-op that exists so the panel can treat this
 * view like the caching memory views. The class is headless.
 */
public final class CpuView {

    /**
     * Registers displayed as unsigned decimal: they hold addresses or
     * bit patterns (stack and frame pointers, instruction pointer,
     * flags, control registers, and CPL), not signed numbers. The general
     * arithmetic registers stay signed.
     */
    private static final Set<RegisterId> UNSIGNED_DECIMAL =
            EnumSet.of(RegisterId.EBP, RegisterId.ESP, RegisterId.EIP,
                    RegisterId.EFLAGS, RegisterId.CR0, RegisterId.CR2,
                    RegisterId.CR3, RegisterId.IDTR, RegisterId.KSP,
                    RegisterId.CPL);

    private final Loader loader;

    /**
     * Creates a new live CPU view observing the given machine.
     *
     * @param loader the machine to observe, not {@code null}
     */
    public CpuView(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        this.loader = loader;
    }

    private Registers registers() {
        return loader.getRegisters();
    }

    /**
     * Returns the current 32-bit value of the given register.
     *
     * @param id the register
     * @return its current 32-bit value
     */
    public int getValue(RegisterId id) {
        return registers().get(id);
    }

    /**
     * Returns the value of the given register as a hexadecimal string.
     *
     * @param id the register
     * @return its value as {@code 0x} followed by eight hex digits
     */
    public String getHex(RegisterId id) {
        return String.format("0x%08X", getValue(id));
    }

    /**
     * Returns the value of the given register as a decimal string.
     * Address and bit-pattern registers (EBP, ESP, EIP, EFLAGS, CR0,
     * CR2, CR3, IDTR, KSP) are formatted unsigned, so a stack pointer
     * like {@code 0xBFFFF000} reads {@code 3221221376} instead of a
     * negative number; the general arithmetic registers remain signed.
     *
     * @param id the register
     * @return its value in decimal
     */
    public String getDecimal(RegisterId id) {
        int value = getValue(id);
        return UNSIGNED_DECIMAL.contains(id)
                ? Integer.toUnsignedString(value)
                : Integer.toString(value);
    }

    /**
     * Returns whether the carry flag is set.
     *
     * @return the carry flag (CF, bit 0)
     */
    public boolean isCf() {
        return registers().getFlag(Registers.FLAG_CF);
    }

    /**
     * Returns whether the zero flag is set.
     *
     * @return the zero flag (ZF, bit 6)
     */
    public boolean isZf() {
        return registers().getFlag(Registers.FLAG_ZF);
    }

    /**
     * Returns whether the sign flag is set.
     *
     * @return the sign flag (SF, bit 7)
     */
    public boolean isSf() {
        return registers().getFlag(Registers.FLAG_SF);
    }

    /**
     * Returns whether the interrupt-enable flag is set.
     *
     * @return the interrupt-enable flag (IF, bit 9)
     */
    public boolean isIf() {
        return registers().getFlag(Registers.FLAG_IF);
    }

    /**
     * Returns whether the overflow flag is set.
     *
     * @return the overflow flag (OF, bit 11)
     */
    public boolean isOf() {
        return registers().getFlag(Registers.FLAG_OF);
    }

    /**
     * Returns whether paging is enabled in control register 0.
     *
     * @return whether paging is enabled ({@code cr0.PG})
     */
    public boolean isPagingEnabled() {
        return (registers().getCr0() & Registers.CR0_PG) != 0;
    }

    /**
     * Returns the current privilege level of the CPU.
     *
     * @return the current privilege level (0 or 3)
     */
    public int getCpl() {
        return registers().getCpl();
    }

    /**
     * Returns the current instruction pointer.
     *
     * @return the instruction pointer
     */
    public int getEip() {
        return registers().getEip();
    }

    /**
     * Returns the current machine state.
     *
     * @return the machine state
     */
    public CpuState getState() {
        return loader.getCpu().getState();
    }

    /**
     * Returns the logical time of the machine.
     *
     * @return the logical time in executed instructions and idle ticks
     */
    public long getLogicalTime() {
        return loader.getCpu().getLogicalTime();
    }

    /**
     * Refresh hook. This view reads the machine live, so there is
     * nothing to update; the method exists so callers can refresh all
     * views uniformly after a step.
     */
    public void refresh() {
        // live reads, nothing to do
    }
}