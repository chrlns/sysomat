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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.KeyboardEvent;

/** Headless tests for immutable console snapshots and decoding. */
class ConsoleModelTest {

    @Test
    @DisplayName("append is published only by refresh and snapshots stay immutable")
    void appendAndSnapshotAreImmutable() {
        Loader loader = TestMachines.sampleLoader();
        ConsoleModel model = new ConsoleModel(loader);
        write(loader, 'A');

        model.refresh();
        ConsoleModel.Snapshot snapshot = model.getSnapshot();
        assertEquals("A", model.getText());

        write(loader, 'B');
        assertEquals("A", snapshot.getText(),
                "a published snapshot must not change with the device");
        assertEquals("A", model.getText());

        model.refresh();
        assertEquals("AB", model.getText());
        assertEquals(2, model.getByteCount());
        assertEquals(2, model.getCharacterCount());
    }

    @Test
    @DisplayName("Latin-1 and UTF-8 decoding are explicit and reproducible")
    void latin1AndUtf8Decoding() {
        Loader loader = TestMachines.sampleLoader();
        ConsoleModel model = new ConsoleModel(loader);
        write(loader, 0xE4);
        model.refresh();
        assertEquals("ä", model.getText(),
                "the default Latin-1 view maps one byte to one character");

        model.setCharset(StandardCharsets.UTF_8);
        assertEquals("\uFFFD", model.getText(),
                "malformed UTF-8 uses the decoder replacement character");

        loader.getConsole().restoreOutput(List.of(0xC3, 0xA4));
        model.refresh();
        assertEquals("ä", model.getText());

        model.setCharset(StandardCharsets.ISO_8859_1);
        assertEquals("Ã¤", model.getText(),
                "the same bytes remain available through Latin-1");
    }

    @Test
    @DisplayName("long output is retained without truncation")
    void longOutputIsRetained() {
        Loader loader = TestMachines.sampleLoader();
        ConsoleModel model = new ConsoleModel(loader);
        for (int index = 0; index < 10_000; index++) {
            write(loader, 'x');
        }

        model.refresh();

        assertEquals(10_000, model.getByteCount());
        assertEquals(10_000, model.getCharacterCount());
        assertEquals(10_000, model.getText().length());
    }

    @Test
    @DisplayName("keyboard metadata is immutable and survives charset changes")
    void keyboardMetadataIsImmutable() {
        Loader loader = TestMachines.sampleLoader();
        loader.getKeyboard().enqueue(new KeyboardEvent(0x41, 'A', 42));
        ConsoleModel model = new ConsoleModel(loader);
        assertEquals(1, model.getKeyboardPendingCount());
        assertEquals(42, model.getNextKeyboardLogicalTime());
        assertFalse(model.isKeyboardInterruptEnabled());

        loader.getKeyboard().acknowledge();
        loader.getKeyboard().setInterruptEnabled(true);
        assertEquals(1, model.getKeyboardPendingCount(),
                "the published snapshot does not change behind the view");
        model.refresh();
        assertEquals(0, model.getKeyboardPendingCount());
        assertEquals(-1, model.getNextKeyboardLogicalTime());
        assertTrue(model.isKeyboardInterruptEnabled());

        model.setCharset(StandardCharsets.UTF_8);
        assertTrue(model.isKeyboardInterruptEnabled());
        assertEquals(0, model.getKeyboardPendingCount());
    }

    @Test
    @DisplayName("rebinding and clearing a restored machine replace the snapshot")
    void rebindAndClear() {
        Loader first = TestMachines.sampleLoader();
        write(first, 'A');
        ConsoleModel model = new ConsoleModel(first);
        assertEquals("A", model.getText());

        Loader second = TestMachines.sampleLoader();
        write(second, 'B');
        model.setLoader(second);
        assertEquals("B", model.getText());

        second.getConsole().restoreOutput(null);
        model.refresh();
        assertEquals("", model.getText());
        assertEquals(0, model.getByteCount());
    }

    private static void write(Loader loader, int... values) {
        for (int value : values) {
            loader.getConsole().writeRegister(ConsoleDevice.REG_DATA, value);
        }
    }
}
