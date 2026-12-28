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

import java.util.Locale;
import java.util.Objects;

/**
 * One deterministic keyboard input. The key code uses the numeric values
 * known from the UI toolkit, but this class has no UI dependency. The
 * character is a Unicode code point, or zero for a non-character key. The
 * logical timestamp records when the external input entered the machine;
 * it never comes from a wall clock.
 */
public final class KeyboardEvent {

    private final int keyCode;
    private final int character;
    private final long logicalTime;

    /**
     * Creates one keyboard event.
     *
     * @param keyCode the non-negative numeric key code, at most 0xFFFF
     * @param character the Unicode code point, or zero for no character
     * @param logicalTime the non-negative logical input timestamp
     */
    public KeyboardEvent(int keyCode, int character, long logicalTime) {
        if (keyCode < 0 || keyCode > 0xFFFF) {
            throw new IllegalArgumentException(
                    "key code out of range: " + keyCode);
        }
        if (!Character.isValidCodePoint(character)) {
            throw new IllegalArgumentException(
                    "invalid character code point: " + character);
        }
        if (logicalTime < 0) {
            throw new IllegalArgumentException(
                    "logical time must not be negative: " + logicalTime);
        }
        this.keyCode = keyCode;
        this.character = character;
        this.logicalTime = logicalTime;
    }

    /**
     * Returns the numeric key code.
     *
     * @return the key code
     */
    public int getKeyCode() {
        return keyCode;
    }

    /**
     * Returns the character value.
     *
     * @return the Unicode code point, or zero for a non-character key
     */
    public int getCharacter() {
        return character;
    }

    /**
     * Returns the logical time at which the input entered the machine.
     *
     * @return the logical input timestamp
     */
    public long getLogicalTime() {
        return logicalTime;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof KeyboardEvent)) {
            return false;
        }
        KeyboardEvent that = (KeyboardEvent) other;
        return keyCode == that.keyCode && character == that.character
                && logicalTime == that.logicalTime;
    }

    @Override
    public int hashCode() {
        return Objects.hash(keyCode, character, logicalTime);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT,
                "keyboard[key=0x%X, char=0x%X, time=%d]",
                keyCode, character, logicalTime);
    }
}
