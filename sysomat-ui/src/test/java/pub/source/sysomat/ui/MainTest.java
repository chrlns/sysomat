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

import java.awt.Dimension;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the responsive default main-window size. */
class MainTest {

    @Test
    @DisplayName("large desktops get a larger default window")
    void largeDesktopUsesLargerDefault() {
        assertEquals(new Dimension(1800, 1040),
                Main.defaultWindowSize(new Dimension(1920, 1080)));
        assertEquals(new Dimension(1240, 984),
                Main.defaultWindowSize(new Dimension(1280, 1024)));
    }

    @Test
    @DisplayName("small screens retain the conservative minimum")
    void smallScreenRetainsMinimum() {
        assertEquals(new Dimension(960, 640),
                Main.defaultWindowSize(new Dimension(800, 600)));
    }
}
