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
package pub.source.sysomat.machine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.cpu.ExceptionDeliveryEvent;
import pub.source.sysomat.machine.cpu.T386SxCpu;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the typed, drainable event protocol of {@link EventLog}. */
class EventLogTest {

    @Test
    @DisplayName("CPU events carry their kind and draining empties the log")
    void typedEventsCanBeDrained() {
        T386SxCpu cpu = new T386SxCpu(new PhysicalMemory(64 * 1024));
        EventLog log = new EventLog();
        log.attach(cpu);

        cpu.step(); // the zero-filled memory contains a nop at address 0

        List<EventLog.Entry> drained = log.drainEntries();
        assertEquals(1, drained.size(), "nop changes only eip");
        assertEquals(EventLog.Entry.Kind.REGISTER_WRITE,
                drained.get(0).getKind());
        assertEquals(0, drained.get(0).getLogicalTime(),
                "events belong to the instruction before its tick");
        assertEquals(0, log.size(), "draining clears the protocol log");
        assertTrue(log.drainEntries().isEmpty(), "a second drain is empty");
    }

    @Test
    @DisplayName("exception delivery events have their own filter category")
    void exceptionDeliveryEventsAreTyped() {
        T386SxCpu cpu = new T386SxCpu(new PhysicalMemory(64 * 1024));
        EventLog log = new EventLog();
        log.attach(cpu);

        log.onCpuEvent(new ExceptionDeliveryEvent(13, 0, 0x00001000));

        EventLog.Entry entry = log.getEntries().get(0);
        assertEquals(EventLog.Entry.Kind.EXCEPTION_DELIVERY, entry.getKind());
        assertEquals("exception vector=13 error=00000000 returnEIP=00001000",
                entry.getText());
        assertEquals(cpu.getLogicalTime(), entry.getLogicalTime(),
                "the entry carries the logical simulator timestamp");
    }

    @Test
    @DisplayName("external interventions have their own filter category")
    void externalEventsAreTyped() {
        T386SxCpu cpu = new T386SxCpu(new PhysicalMemory(64 * 1024));
        EventLog log = new EventLog();
        log.attach(cpu);

        log.recordExternal("pause");

        EventLog.Entry entry = log.getEntries().get(0);
        assertEquals(EventLog.Entry.Kind.EXTERNAL, entry.getKind());
        assertEquals("external: pause", entry.getText());
    }

    @Test
    @DisplayName("recordExternal works before attach with logical time 0")
    void recordExternalBeforeAttach() {
        EventLog log = new EventLog();
        // No attach() call - cpu is null
        log.recordExternal("early event");

        EventLog.Entry entry = log.getEntries().get(0);
        assertEquals(EventLog.Entry.Kind.EXTERNAL, entry.getKind());
        assertEquals("external: early event", entry.getText());
        assertEquals(0, entry.getLogicalTime(),
                "unattached log uses logical time 0");
    }
}