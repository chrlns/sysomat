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

import java.awt.Point;
import java.util.Locale;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;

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

    @Test
    @DisplayName("the run-state LED follows the captured CPU state")
    void runLedFollowsCpuState() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel model = new SystemOverviewModel(loader);
        CpuHardwarePanel cpu = new CpuHardwarePanel();
        cpu.setMessages(Messages.forLocale(Locale.ENGLISH));
        cpu.setSnapshot(model.getSnapshot());
        assertTrue(cpu.runLedLit());

        loader.getCpu().stop();
        cpu.setSnapshot(model.refresh());

        assertFalse(cpu.runLedLit());
    }
}
