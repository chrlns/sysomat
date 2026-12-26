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
package pub.source.sysomat.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.machine.mmu.Mmu;

/** Crafted-snapshot tests for module and page-table frame ownership. */
class MachineSnapshotModuleValidationTest {

    private static final int RAM = 4 * 1024 * 1024;

    @Test
    void duplicateSharedTableKeysAreRejected() throws Exception {
        for (boolean session : new boolean[] {false, true}) {
            Fixture fixture = fixture(session);
            int insert = fixture.layout.sharedEntriesOffset;
            byte[] changed = new byte[fixture.image.length + 2 * Integer.BYTES];
            System.arraycopy(fixture.image, 0, changed, 0, insert);
            System.arraycopy(fixture.image, insert, changed, insert,
                    2 * Integer.BYTES);
            System.arraycopy(fixture.image, insert, changed,
                    insert + 2 * Integer.BYTES, fixture.image.length - insert);
            putInt(changed, fixture.layout.sharedCountOffset,
                    fixture.layout.sharedTables.size() + 1);

            byte[] malformed = changed;
            IllegalArgumentException failure = assertThrows(
                    IllegalArgumentException.class,
                    () -> MachineSnapshot.restore(malformed));
            assertTrue(failure.getMessage().contains("duplicate shared table"));
        }
    }

    @Test
    void duplicateSharedTableFramesAreRejected() throws Exception {
        for (boolean session : new boolean[] {false, true}) {
            Fixture fixture = fixture(session);
            assertTrue(fixture.layout.sharedTables.size() >= 2);
            SharedTable first = fixture.layout.sharedTables.get(0);
            SharedTable second = fixture.layout.sharedTables.get(1);
            putInt(fixture.image, second.valueOffset, first.value);

            IllegalArgumentException failure = assertThrows(
                    IllegalArgumentException.class,
                    () -> MachineSnapshot.restore(fixture.image));
            assertTrue(failure.getMessage().contains("unique"));
        }
    }

    @Test
    void moduleFramesCannotAliasPageTables() throws Exception {
        for (boolean session : new boolean[] {false, true}) {
            assertModuleFrameAliasRejected(session, false);
        }
    }

    @Test
    void moduleFramesCannotAliasProcessDirectories() throws Exception {
        for (boolean session : new boolean[] {false, true}) {
            assertModuleFrameAliasRejected(session, true);
        }
    }

    private static void assertModuleFrameAliasRejected(boolean session,
            boolean directoryAlias) throws Exception {
        Fixture fixture = fixture(session);
        int directoryIndex = (fixture.layout.firstPage >>> 22) & 0x3FF;
        SharedTable moduleTable = null;
        for (SharedTable table : fixture.layout.sharedTables) {
            if (table.key == directoryIndex) {
                moduleTable = table;
                break;
            }
        }
        assertTrue(moduleTable != null);
        int alias = directoryAlias
                ? fixture.loader.getKernel().getRunning().getContext().getCr3()
                : moduleTable.value;
        int leafAddress = moduleTable.value
                + ((fixture.layout.firstPage >>> 12) & 0x3FF) * 4;
        int ramWord = fixture.layout.ramDataOffset + leafAddress;
        int leaf = getRamWord(fixture.image, ramWord);
        putRamWord(fixture.image, ramWord,
                (leaf & ~Mmu.FRAME_MASK) | alias);
        putInt(fixture.image, fixture.layout.firstFrameOffset, alias);

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> MachineSnapshot.restore(fixture.image));
        assertTrue(failure.getMessage().contains("aliased"),
                failure.getMessage());
    }

    private static Fixture fixture(boolean session) throws Exception {
        Assembler assembler = new Assembler();
        Loader loader = new Loader(RAM, 8, BootInfo.DEFAULT_MAX_PROCESSES);
        loader.load(assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80")));
        Program image = assembler.assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    mov eax, [value]",
                "    ret",
                "section .data",
                "value:",
                "    dd 41"));
        loader.loadKernelModule(image);
        byte[] snapshot = session ? MachineSnapshot.saveForSession(loader)
                : MachineSnapshot.save(loader);
        return new Fixture(loader, snapshot, parse(snapshot));
    }

    /** Locates the mutable words without duplicating restore validation. */
    private static Layout parse(byte[] image) throws IOException {
        Cursor cursor = new Cursor(image);
        Layout layout = new Layout();
        assertEquals(MachineSnapshot.MAGIC, cursor.readInt());
        int version = cursor.readInt();
        boolean session = version == MachineSnapshot.SESSION_VERSION;
        assertTrue(version == MachineSnapshot.VERSION || session);
        int ramSize = cursor.readInt();
        cursor.readInt();
        cursor.readInt();
        if (session) {
            cursor.readInt();
            cursor.readUtf();
        }
        int ramLength = cursor.readInt();
        assertEquals(ramSize, ramLength);
        layout.ramDataOffset = cursor.position();
        cursor.skip(ramLength);
        cursor.skip(cursor.readInt());

        cursor.readInt();
        cursor.readLong();
        cursor.skip(cursor.readInt() * Integer.BYTES);
        cursor.readBoolean();
        if (version == MachineSnapshot.VERSION
                || version == MachineSnapshot.SESSION_VERSION) {
            cursor.readBoolean(); // STI interrupt shadow
        }
        cursor.skip(cursor.readInt() * Integer.BYTES);
        cursor.readInt();
        cursor.readBoolean();
        cursor.readInt();
        cursor.skip(cursor.readInt() * Integer.BYTES);
        cursor.skip(3 * Integer.BYTES);
        cursor.skip(cursor.readInt());

        int capacity = cursor.readInt();
        cursor.skip(2 * Integer.BYTES + 1 + 4 * Long.BYTES);
        for (int i = 0; i < capacity; i++) {
            if (cursor.readBoolean()) {
                cursor.skip(4 * Integer.BYTES);
            }
        }
        cursor.readInt();
        int processes = cursor.readInt();
        cursor.skip(processes * 15 * Integer.BYTES);
        int timings = cursor.readInt();
        cursor.skip(timings * (4 * Integer.BYTES + 3 * Long.BYTES
                + 2 * Integer.BYTES));
        cursor.skip(4 * Integer.BYTES);

        layout.sharedCountOffset = cursor.position();
        int sharedCount = cursor.readInt();
        layout.sharedEntriesOffset = cursor.position();
        for (int i = 0; i < sharedCount; i++) {
            int key = cursor.readInt();
            int valueOffset = cursor.position();
            int value = cursor.readInt();
            layout.sharedTables.add(new SharedTable(key, valueOffset, value));
        }
        if (session) {
            int programs = cursor.readInt();
            for (int i = 0; i < programs; i++) {
                cursor.skip(cursor.readInt());
            }
            cursor.skip(cursor.readInt());
            cursor.skip(cursor.readInt());
            if (cursor.readBoolean()) {
                cursor.readInt();
            }
            if (cursor.readBoolean()) {
                cursor.readInt();
            }
            cursor.skip(2 * Integer.BYTES);
        }

        cursor.readLong();
        cursor.skip(cursor.readInt() * 2 * Integer.BYTES);
        assertEquals(1, cursor.readInt());
        cursor.readLong();
        cursor.skip(3 * Integer.BYTES);
        cursor.skip(cursor.readInt());
        assertTrue(cursor.readInt() > 0);
        layout.firstPage = cursor.readInt();
        layout.firstFrameOffset = cursor.position();
        cursor.readInt();
        return layout;
    }

    private static int getRamWord(byte[] image, int offset) {
        return (image[offset] & 0xFF)
                | (image[offset + 1] & 0xFF) << 8
                | (image[offset + 2] & 0xFF) << 16
                | (image[offset + 3] & 0xFF) << 24;
    }

    private static void putRamWord(byte[] image, int offset, int value) {
        image[offset] = (byte) value;
        image[offset + 1] = (byte) (value >>> 8);
        image[offset + 2] = (byte) (value >>> 16);
        image[offset + 3] = (byte) (value >>> 24);
    }

    private static void putInt(byte[] image, int offset, int value) {
        image[offset] = (byte) (value >>> 24);
        image[offset + 1] = (byte) (value >>> 16);
        image[offset + 2] = (byte) (value >>> 8);
        image[offset + 3] = (byte) value;
    }

    private static final class Fixture {
        final Loader loader;
        final byte[] image;
        final Layout layout;

        Fixture(Loader loader, byte[] image, Layout layout) {
            this.loader = loader;
            this.image = image;
            this.layout = layout;
        }
    }

    private static final class Layout {
        int ramDataOffset;
        int sharedCountOffset;
        int sharedEntriesOffset;
        final List<SharedTable> sharedTables = new ArrayList<>();
        int firstPage;
        int firstFrameOffset;
    }

    private static final class SharedTable {
        final int key;
        final int valueOffset;
        final int value;

        SharedTable(int key, int valueOffset, int value) {
            this.key = key;
            this.valueOffset = valueOffset;
            this.value = value;
        }
    }

    /** A position-tracking cursor over the big-endian snapshot metadata. */
    private static final class Cursor {
        private final byte[] image;
        private final ByteArrayInputStream bytes;
        private final DataInputStream in;

        Cursor(byte[] image) {
            this.image = image;
            this.bytes = new ByteArrayInputStream(image);
            this.in = new DataInputStream(bytes);
        }

        int position() {
            return image.length - bytes.available();
        }

        int readInt() throws IOException {
            return in.readInt();
        }

        long readLong() throws IOException {
            return in.readLong();
        }

        boolean readBoolean() throws IOException {
            return in.readBoolean();
        }

        String readUtf() throws IOException {
            return in.readUTF();
        }

        void skip(int count) throws IOException {
            if (count < 0 || in.skipBytes(count) != count) {
                throw new IOException("invalid test snapshot layout");
            }
        }
    }
}
