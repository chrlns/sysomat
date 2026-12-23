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
package pub.source.sysomat.machine.cpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.PhysicalMemory;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base for the instruction golden tests: a small machine (64 KiB memory)
 * whose CPU events are captured as text and compared against the expected
 * sequence, plus the final register and memory state.
 */
abstract class GoldenTestBase {

    /** Address of the simulated .text. */
    static final int CODE = 0x1000;
    /** Address of the simulated .data. */
    static final int DATA = 0x2000;

    PhysicalMemory memory;
    T386SxCpu cpu;
    List<String> events;

    @BeforeEach
    void setUpMachine() {
        memory = new PhysicalMemory(64 * 1024);
        cpu = new T386SxCpu(memory);
        events = new ArrayList<>();
        cpu.addCpuListener(event -> events.add(event.describe()));
    }

    /**
     * Writes instruction bytes at the given address.
     */
    void load(int address, byte... instructions) {
        for (int i = 0; i < instructions.length; i++) {
            memory.writeByte(address + i, instructions[i]);
        }
    }

    /**
     * Loads one instruction at {@link #CODE}, sets eip and executes it.
     */
    void execute(byte... instruction) {
        load(CODE, instruction);
        cpu.getRegisters().setEip(CODE);
        cpu.step();
    }

    /**
     * Sets eip to {@link #CODE} and executes one instruction.
     */
    void stepFromCode() {
        cpu.getRegisters().setEip(CODE);
        cpu.step();
    }

    void assertEvents(String... expected) {
        assertEquals(List.of(expected), events, "event sequence");
    }

    void assertEventsContain(String... fragments) {
        for (String fragment : fragments) {
            assertTrue(events.stream().anyMatch(e -> e.contains(fragment)),
                    "missing event containing: " + fragment + " in " + events);
        }
    }
}