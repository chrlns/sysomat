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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PhysicalMemoryTest {

    @Test
    void defaultSizeIs4Mebibytes() {
        assertEquals(4 * 1024 * 1024, new PhysicalMemory().size());
    }

    @Test
    void customSizeIsAccepted() {
        assertEquals(4096, new PhysicalMemory(4096).size());
        assertEquals(PhysicalMemory.MAX_SIZE, new PhysicalMemory(PhysicalMemory.MAX_SIZE).size());
    }

    @Test
    void sizeOutOfRangeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PhysicalMemory(0));
        assertThrows(IllegalArgumentException.class, () -> new PhysicalMemory(-1));
        assertThrows(IllegalArgumentException.class, () -> new PhysicalMemory(PhysicalMemory.MAX_SIZE + 1));
    }

    @Test
    void byteRoundTrip() {
        PhysicalMemory memory = new PhysicalMemory(64);
        memory.writeByte(0, 0xAB);
        memory.writeByte(63, 0xCD);
        assertEquals(0xAB, memory.readByte(0));
        assertEquals(0xCD, memory.readByte(63));
    }

    @Test
    void byteValueIsTruncatedTo8Bits() {
        PhysicalMemory memory = new PhysicalMemory(64);
        memory.writeByte(4, 0x1FF);
        assertEquals(0xFF, memory.readByte(4));
    }

    @Test
    void wordIsLittleEndian() {
        PhysicalMemory memory = new PhysicalMemory(64);
        memory.writeWord(8, 0x12345678);
        assertEquals(0x78, memory.readByte(8));
        assertEquals(0x56, memory.readByte(9));
        assertEquals(0x34, memory.readByte(10));
        assertEquals(0x12, memory.readByte(11));
        assertEquals(0x12345678, memory.readWord(8));
    }

    @Test
    void unalignedWordAccessWorks() {
        PhysicalMemory memory = new PhysicalMemory(64);
        memory.writeWord(3, 0xDEADBEEF);
        assertEquals(0xDEADBEEF, memory.readWord(3));
        assertEquals(0xEF, memory.readByte(3));
        assertEquals(0xDE, memory.readByte(6));
    }

    @Test
    void lastAddressIsAccessible() {
        PhysicalMemory memory = new PhysicalMemory(16);
        memory.writeByte(15, 0x42);
        assertEquals(0x42, memory.readByte(15));
        memory.writeWord(12, 0x11223344);
        assertEquals(0x11223344, memory.readWord(12));
    }

    @Test
    void accessBeyondEndThrows() {
        PhysicalMemory memory = new PhysicalMemory(16);
        assertThrows(MemoryRangeException.class, () -> memory.readByte(16));
        assertThrows(MemoryRangeException.class, () -> memory.writeByte(16, 1));
        assertThrows(MemoryRangeException.class, () -> memory.readWord(13));
        assertThrows(MemoryRangeException.class, () -> memory.writeWord(13, 1));
        assertThrows(MemoryRangeException.class, () -> memory.readByte(-1));
        assertThrows(MemoryRangeException.class, () -> memory.readWord(-2));
    }

    @Test
    void rangeExceptionCarriesAddressAndLength() {
        PhysicalMemory memory = new PhysicalMemory(16);
        MemoryRangeException e = assertThrows(MemoryRangeException.class,
                () -> memory.writeWord(14, 0));
        assertEquals(14, e.getAddress());
        assertEquals(4, e.getLength());
    }

    @Test
    void hugeAddressDoesNotOverflow() {
        PhysicalMemory memory = new PhysicalMemory(16);
        assertThrows(MemoryRangeException.class, () -> memory.readByte(Integer.MAX_VALUE));
        assertThrows(MemoryRangeException.class, () -> memory.writeWord(Integer.MAX_VALUE - 1, 0));
    }

    @Test
    void failedWordWriteLeavesMemoryUnchanged() {
        PhysicalMemory memory = new PhysicalMemory(16);
        memory.writeWord(8, 0x11223344);
        assertThrows(MemoryRangeException.class, () -> memory.writeWord(14, 0xDEADBEEF));
        assertEquals(0x11223344, memory.readWord(8));
        assertEquals(0, memory.readByte(14));
        assertEquals(0, memory.readByte(15));
    }

    @Test
    void listenersFireOnEveryAccessWithOldAndNewValues() {
        PhysicalMemory memory = new PhysicalMemory(64);
        List<MemoryAccessEvent> events = new ArrayList<>();
        MemoryAccessListener listener = events::add;
        memory.addListener(listener);

        memory.writeByte(4, 0x0F);
        memory.writeByte(4, 0xF0);
        memory.readByte(4);
        memory.writeWord(8, 0xAABBCCDD);

        assertEquals(4, events.size());

        MemoryAccessEvent first = events.get(0);
        assertEquals(MemoryAccessEvent.Kind.WRITE, first.getKind());
        assertEquals(4, first.getAddress());
        assertEquals(1, first.getSize());
        assertEquals(0x00, first.getOldValue());
        assertEquals(0x0F, first.getNewValue());

        MemoryAccessEvent second = events.get(1);
        assertEquals(0x0F, second.getOldValue());
        assertEquals(0xF0, second.getNewValue());

        MemoryAccessEvent read = events.get(2);
        assertEquals(MemoryAccessEvent.Kind.READ, read.getKind());
        assertEquals(0xF0, read.getOldValue());
        assertEquals(0xF0, read.getNewValue());

        MemoryAccessEvent word = events.get(3);
        assertEquals(4, word.getSize());
        assertEquals(0x00000000, word.getOldValue());
        assertEquals(0xAABBCCDD, word.getNewValue());
    }

    @Test
    void failedAccessDoesNotFireListeners() {
        PhysicalMemory memory = new PhysicalMemory(16);
        List<MemoryAccessEvent> events = new ArrayList<>();
        memory.addListener(events::add);
        assertThrows(MemoryRangeException.class, () -> memory.readByte(16));
        assertThrows(MemoryRangeException.class, () -> memory.writeByte(16, 0));
        assertEquals(List.of(), events);
    }

    @Test
    void listenerRemovalStopsNotifications() {
        PhysicalMemory memory = new PhysicalMemory(64);
        List<MemoryAccessEvent> events = new ArrayList<>();
        MemoryAccessListener listener = events::add;
        memory.addListener(listener);
        assertThrows(IllegalArgumentException.class, () -> memory.addListener(listener));
        memory.writeByte(0, 1);
        memory.removeListener(listener);
        memory.writeByte(0, 2);
        assertEquals(1, events.size());
        assertThrows(IllegalArgumentException.class, () -> memory.removeListener(listener));
        // re-registering after removal is allowed
        memory.addListener(listener);
        memory.writeByte(0, 3);
        assertEquals(2, events.size());
    }

    @Test
    void resetClearsMemoryButKeepsSizeAndListeners() {
        PhysicalMemory memory = new PhysicalMemory(64);
        memory.writeWord(0, 0xFFFFFFFF);
        List<MemoryAccessEvent> events = new ArrayList<>();
        memory.addListener(events::add);

        memory.reset();

        assertEquals(64, memory.size());
        for (int i = 0; i < 8; i++) {
            assertEquals(0, memory.readByte(i));
        }
        events.clear();
        memory.writeByte(0, 7);
        assertEquals(1, events.size());
    }

    @Test
    void memoryBusInterfaceIsTheAccessPath() {
        MemoryBus bus = new PhysicalMemory(256);
        bus.writeWord(100, 0x01020304);
        assertEquals(0x04, bus.readByte(100));
        assertEquals(0x01020304, bus.readWord(100));
    }

    @Test
    void eventToStringMentionsAddressesAndValues() {
        MemoryAccessEvent event = new MemoryAccessEvent(MemoryAccessEvent.Kind.WRITE, 16, 4, 0, 0xFF);
        String text = event.toString();
        assertTrue(text.contains("16") && text.contains("ff"), text);
    }

    @Test
    void rawBytesAreLittleEndianInMemory() {
        PhysicalMemory memory = new PhysicalMemory(64);
        memory.writeWord(0, 0xAABBCCDD);
        // Read the raw bytes back through the public byte API; the order
        // proves the little-endian layout.
        byte[] expected = {(byte) 0xDD, (byte) 0xCC, (byte) 0xBB, (byte) 0xAA};
        byte[] actual = new byte[4];
        for (int i = 0; i < 4; i++) {
            actual[i] = (byte) memory.readByte(i);
        }
        assertArrayEquals(expected, actual);
    }
}