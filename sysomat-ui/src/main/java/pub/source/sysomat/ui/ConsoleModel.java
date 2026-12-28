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

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.devices.KeyboardEvent;

/**
 * Headless model of the simulated console output and keyboard state. A
 * refresh copies the device buffer and pending-input metadata into an
 * immutable snapshot while the caller holds the machine controller's read
 * lock. The snapshot owns its bytes and decoded text, so Swing painting
 * never reads the mutable loader.
 *
 * <p>Latin-1 is the default because {@code ConsoleDevice} exposes one
 * Latin-1 character per output byte. The UI can select UTF-8 to decode
 * multibyte sequences without changing the machine or snapshot format.</p>
 */
final class ConsoleModel {

    private Loader loader;
    private Charset charset = StandardCharsets.ISO_8859_1;
    private Snapshot snapshot = new Snapshot(List.of(), charset, 0, -1, false);

    /**
     * Creates a model and captures the initial console state.
     *
     * @param loader the machine to observe, not {@code null}
     */
    ConsoleModel(Loader loader) {
        setLoader(loader);
    }

    /**
     * Rebinds the model to another machine and captures its console state.
     *
     * @param loader the new machine, not {@code null}
     */
    void setLoader(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        this.loader = loader;
        refresh();
    }

    /**
     * Captures a fresh immutable snapshot of the console byte buffer.
     *
     * @return the new snapshot
     */
    Snapshot refresh() {
        KeyboardEvent next = loader.getKeyboard().getNextEvent();
        snapshot = new Snapshot(loader.getConsole().getOutput(), charset,
                loader.getKeyboard().getPendingCount(),
                next == null ? -1 : next.getLogicalTime(),
                loader.getKeyboard().isInterruptEnabled());
        return snapshot;
    }

    /** @return the most recently captured immutable snapshot */
    Snapshot getSnapshot() {
        return snapshot;
    }

    /** @return the decoded output of the current snapshot */
    String getText() {
        return snapshot.text;
    }

    /** @return the number of bytes in the current snapshot */
    int getByteCount() {
        return snapshot.bytes.size();
    }

    /** @return the number of Unicode code points in the decoded text */
    int getCharacterCount() {
        return snapshot.text.codePointCount(0, snapshot.text.length());
    }

    /** @return the number of pending keyboard events */
    int getKeyboardPendingCount() {
        return snapshot.keyboardPendingCount;
    }

    /** @return the next input timestamp, or -1 when the queue is empty */
    long getNextKeyboardLogicalTime() {
        return snapshot.nextKeyboardLogicalTime;
    }

    /** @return whether keyboard interrupts are enabled */
    boolean isKeyboardInterruptEnabled() {
        return snapshot.keyboardInterruptEnabled;
    }

    /** @return the charset used for the current snapshot */
    Charset getCharset() {
        return charset;
    }

    /**
     * Selects the decoding charset without reading the machine again.
     * Malformed input is replaced by the charset decoder's replacement
     * character, as specified by {@link String#String(byte[], Charset)}.
     *
     * @param charset the new charset, not {@code null}
     */
    void setCharset(Charset charset) {
        if (charset == null) {
            throw new IllegalArgumentException("charset must not be null");
        }
        if (charset.equals(this.charset)) {
            return;
        }
        this.charset = charset;
        snapshot = new Snapshot(snapshot.bytes, charset,
                snapshot.keyboardPendingCount, snapshot.nextKeyboardLogicalTime,
                snapshot.keyboardInterruptEnabled);
    }

    /** Immutable bytes and their decoded representation. */
    static final class Snapshot {

        private final List<Integer> bytes;
        private final String text;
        private final int keyboardPendingCount;
        private final long nextKeyboardLogicalTime;
        private final boolean keyboardInterruptEnabled;

        private Snapshot(List<Integer> bytes, Charset charset,
                int keyboardPendingCount, long nextKeyboardLogicalTime,
                boolean keyboardInterruptEnabled) {
            this.bytes = List.copyOf(bytes);
            this.text = decode(this.bytes, charset);
            this.keyboardPendingCount = keyboardPendingCount;
            this.nextKeyboardLogicalTime = nextKeyboardLogicalTime;
            this.keyboardInterruptEnabled = keyboardInterruptEnabled;
        }

        /** @return the decoded output text */
        String getText() {
            return text;
        }

        /** @return the number of captured bytes */
        int getByteCount() {
            return bytes.size();
        }
    }

    private static String decode(List<Integer> bytes, Charset charset) {
        byte[] data = new byte[bytes.size()];
        for (int index = 0; index < bytes.size(); index++) {
            data[index] = (byte) (bytes.get(index) & 0xFF);
        }
        return new String(data, charset);
    }
}
