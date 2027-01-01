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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Unit tests for the deterministic keyboard device. */
class KeyboardDeviceTest {

    @Test
    void exposesItsRegisterLayout() {
        KeyboardDevice keyboard = new KeyboardDevice();
        assertEquals(0x64, keyboard.getPortBase());
        assertEquals(0xF0003000, keyboard.getMmioBase());
        assertEquals(7, keyboard.getRegisterCount());
    }

    @Test
    void emptyKeyboardReadsZeroAndNeverFires() {
        KeyboardDevice keyboard = new KeyboardDevice();
        for (int register = 0; register < keyboard.getRegisterCount(); register++) {
            assertEquals(0, keyboard.readRegister(register));
        }
        assertEquals(-1, keyboard.tick());
        assertNull(keyboard.acknowledge());
    }

    @Test
    void registersExposeTheCurrentEventUntilAcknowledgement() {
        KeyboardDevice keyboard = new KeyboardDevice();
        KeyboardEvent first = new KeyboardEvent(0x41, 'A',
                0x123456789ABCDEF0L);
        KeyboardEvent second = new KeyboardEvent(0x42, 'B', 9);
        keyboard.enqueue(first);
        keyboard.enqueue(second);

        assertEquals('A', keyboard.readRegister(KeyboardDevice.REG_DATA));
        assertEquals(0x41, keyboard.readRegister(KeyboardDevice.REG_KEY_CODE));
        assertEquals(0x9ABCDEF0,
                keyboard.readRegister(KeyboardDevice.REG_TIME_LOW));
        assertEquals(0x12345678,
                keyboard.readRegister(KeyboardDevice.REG_TIME_HIGH));
        assertEquals(KeyboardDevice.STATUS_AVAILABLE,
                keyboard.readRegister(KeyboardDevice.REG_STATUS));
        assertEquals(first, keyboard.acknowledge());
        assertEquals(second, keyboard.getNextEvent());
        assertEquals('B', keyboard.readRegister(KeyboardDevice.REG_DATA));
        assertEquals(second, keyboard.acknowledge());
        assertEquals(0, keyboard.readRegister(KeyboardDevice.REG_STATUS));
    }

    @Test
    void readOnlyRegistersIgnoreWrites() {
        KeyboardDevice keyboard = new KeyboardDevice();
        keyboard.enqueue(new KeyboardEvent(1, 'x', 4));
        for (int register : new int[] {KeyboardDevice.REG_DATA,
                KeyboardDevice.REG_STATUS, KeyboardDevice.REG_KEY_CODE,
                KeyboardDevice.REG_TIME_LOW, KeyboardDevice.REG_TIME_HIGH}) {
            int before = keyboard.readRegister(register);
            keyboard.writeRegister(register, 0xFFFFFFFF);
            assertEquals(before, keyboard.readRegister(register));
        }
        assertEquals(1, keyboard.getPendingCount());
    }

    @Test
    void interruptFiresOncePerEventAndAcknowledgementRearms() {
        KeyboardDevice keyboard = new KeyboardDevice();
        keyboard.enqueue(new KeyboardEvent(1, 'A', 1));
        assertEquals(-1, keyboard.tick(), "IRQs start disabled");

        keyboard.setInterruptEnabled(true);
        assertEquals(KeyboardDevice.INTERRUPT_VECTOR, keyboard.tick());
        assertEquals(-1, keyboard.tick(), "no repeated IRQ for the same event");
        assertTrue(keyboard.isInterruptOutstanding());
        assertEquals(KeyboardDevice.STATUS_AVAILABLE
                        | KeyboardDevice.STATUS_INTERRUPT_PENDING,
                keyboard.readRegister(KeyboardDevice.REG_STATUS));

        keyboard.acknowledge();
        assertEquals(-1, keyboard.tick(), "the empty queue has no IRQ");
        keyboard.enqueue(new KeyboardEvent(2, 'B', 2));
        keyboard.enqueue(new KeyboardEvent(3, 'C', 3));
        assertEquals(KeyboardDevice.INTERRUPT_VECTOR, keyboard.tick());
        keyboard.acknowledge();
        assertEquals(KeyboardDevice.INTERRUPT_VECTOR, keyboard.tick(),
                "the next queued event gets its own IRQ");
    }

    @Test
    void disablingAndEnablingRearmsPendingInput() {
        KeyboardDevice keyboard = new KeyboardDevice();
        keyboard.enqueue(new KeyboardEvent(1, 'A', 1));
        keyboard.writeRegister(KeyboardDevice.REG_CONTROL,
                KeyboardDevice.CONTROL_INTERRUPT_ENABLE);
        assertTrue(keyboard.isInterruptEnabled());
        assertEquals(KeyboardDevice.INTERRUPT_VECTOR, keyboard.tick());

        keyboard.writeRegister(KeyboardDevice.REG_CONTROL, 0);
        assertFalse(keyboard.isInterruptEnabled());
        assertFalse(keyboard.isInterruptOutstanding());
        assertEquals(-1, keyboard.tick());
        keyboard.writeRegister(KeyboardDevice.REG_CONTROL,
                KeyboardDevice.CONTROL_INTERRUPT_ENABLE);
        assertEquals(KeyboardDevice.INTERRUPT_VECTOR, keyboard.tick());
    }

    @Test
    void snapshotRestorePreservesQueueAndInterruptState() {
        KeyboardDevice keyboard = new KeyboardDevice();
        List<KeyboardEvent> events = List.of(
                new KeyboardEvent(1, 'A', 10),
                new KeyboardEvent(2, 'B', 11));
        keyboard.restoreState(events, true, true);

        assertEquals(events, keyboard.getPendingEvents());
        assertTrue(keyboard.isInterruptEnabled());
        assertTrue(keyboard.isInterruptOutstanding());
        assertEquals(-1, keyboard.tick());
        assertThrows(UnsupportedOperationException.class,
                () -> keyboard.getPendingEvents().add(events.get(0)));
        assertThrows(IllegalArgumentException.class,
                () -> keyboard.restoreState(events, false, true));
        assertThrows(IllegalArgumentException.class,
                () -> keyboard.restoreState(List.of(), true, true));
    }

    @Test
    void invalidEventsAndQueueOverflowAreRejected() {
        KeyboardDevice keyboard = new KeyboardDevice();
        assertThrows(IllegalArgumentException.class,
                () -> new KeyboardEvent(-1, 'A', 0));
        assertThrows(IllegalArgumentException.class,
                () -> new KeyboardEvent(1, -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new KeyboardEvent(1, 'A', -1));
        assertThrows(IllegalArgumentException.class,
                () -> keyboard.enqueue(null));

        List<KeyboardEvent> events = new ArrayList<>();
        for (int index = 0; index < KeyboardDevice.MAX_PENDING_EVENTS; index++) {
            KeyboardEvent event = new KeyboardEvent(1, 'A', index);
            events.add(event);
            keyboard.enqueue(event);
        }
        // Drop-oldest policy: the oldest event is dropped, overflow count increases.
        keyboard.enqueue(new KeyboardEvent(1, 'B', 300));
        assertEquals(1, keyboard.getOverflowCount(),
                "one event dropped when FIFO was full");
        assertEquals(KeyboardDevice.MAX_PENDING_EVENTS, keyboard.getPendingCount(),
                "FIFO size stays bounded");
        assertEquals(1, keyboard.getNextEvent().getLogicalTime(),
                "oldest event (timestamp 0) was dropped, head is now timestamp 1");

        List<KeyboardEvent> oversized = new ArrayList<>(events);
        oversized.add(new KeyboardEvent(1, 'B', 300));
        assertThrows(IllegalArgumentException.class,
                () -> keyboard.restoreState(oversized, true, false));
    }

    @Test
    void invalidRegisterIndexIsRejected() {
        KeyboardDevice keyboard = new KeyboardDevice();
        assertThrows(IllegalArgumentException.class,
                () -> keyboard.readRegister(7));
        assertThrows(IllegalArgumentException.class,
                () -> keyboard.writeRegister(7, 1));
    }

    @Test
    void resetClearsInputAndInterruptState() {
        KeyboardDevice keyboard = new KeyboardDevice();
        keyboard.restoreState(List.of(new KeyboardEvent(1, 'A', 1)), true, true);
        keyboard.reset();
        assertEquals(0, keyboard.getPendingCount());
        assertFalse(keyboard.isInterruptEnabled());
        assertFalse(keyboard.isInterruptOutstanding());
    }
}
