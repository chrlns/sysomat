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

import java.awt.Point;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the CPU pins used by the PCB connections. */
class CpuHardwarePanelTest {

    @Test
    @DisplayName("three connection pins lie on the rendered right CPU edge")
    void connectionPinsUseRenderedRightEdge() {
        CpuHardwarePanel cpu = new CpuHardwarePanel();
        cpu.setSize(340, 290);

        Point[] pins = cpu.connectionPins();

        assertEquals(3, pins.length);
        int[] indices = {1, 4, 6};
        for (int index = 0; index < pins.length; index++) {
            assertEquals(cpu.getWidth() - 21, pins[index].x);
            assertEquals(34 + 18 + indices[index] * (290 - 68 - 36) / 7 + 2,
                    pins[index].y);
        }
    }

    @Test
    @DisplayName("a too-small CPU offers no connection pins")
    void smallCpuHasNoConnectionPins() {
        CpuHardwarePanel cpu = new CpuHardwarePanel();
        cpu.setSize(200, 150);

        assertEquals(0, cpu.connectionPins().length);
    }
}
