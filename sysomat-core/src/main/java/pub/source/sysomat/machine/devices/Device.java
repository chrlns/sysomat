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

/**
 * A simulated device with 32-bit registers, reachable through I/O ports
 * and through memory-mapped addresses with identical effect
 * (AGENTS.md section 4.5). Register {@code 0} of a device sits at port
 * {@code getPortBase()} and at memory address {@code getMmioBase()};
 * register {@code i} sits at port {@code getPortBase() + i} and at
 * address {@code getMmioBase() + 4 * i}.
 *
 * <p>Implementations are pure state: they never touch the CPU or the
 * memory bus themselves. The clock advances through {@link #tick()},
 * called by the machine once per executed instruction.</p>
 */
public interface Device {

    /**
     * The first I/O port of this device; register {@code i} is
     * reachable at port {@code getPortBase() + i}.
     *
     * @return the first I/O port of this device
     */
    int getPortBase();

    /**
     * The first memory-mapped address of this device; register
     * {@code i} is reachable at address {@code getMmioBase() + 4 * i}.
     *
     * @return the first memory-mapped address of this device
     */
    int getMmioBase();

    /**
     * The number of 32-bit registers of this device.
     *
     * @return the number of 32-bit registers of this device
     */
    int getRegisterCount();

    /**
     * Reads one register.
     *
     * @param index the register, 0 to {@link #getRegisterCount()} - 1
     * @return the register value
     */
    int readRegister(int index);

    /**
     * Writes one register. Read-only registers ignore the write.
     *
     * @param index the register, 0 to {@link #getRegisterCount()} - 1
     * @param value the 32-bit value
     */
    void writeRegister(int index, int value);

    /**
     * Advances the device by one instruction tick. Devices count down,
     * publish due input, or do nothing, depending on their contract.
     *
     * @return the interrupt vector to request, or {@code -1} when the
     *         tick does not request an interrupt
     */
    int tick();
}
