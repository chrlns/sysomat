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

import java.awt.Graphics2D;
import java.util.Locale;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;

/** Tests for change-driven repainting of hardware illustrations. */
class HardwarePanelTest {

    @Test
    @DisplayName("unchanged messages and snapshots do not trigger repaints")
    void unchangedValuesDoNotRepaint() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel model = new SystemOverviewModel(loader);
        TrackingPanel panel = new TrackingPanel();
        panel.setMessages(Messages.forLocale(Locale.ENGLISH));
        panel.setSnapshot(model.getSnapshot());
        int initialRepaints = panel.repaintCount;

        panel.setMessages(Messages.forLocale(Locale.ENGLISH));
        panel.setSnapshot(model.refresh());

        assertEquals(initialRepaints, panel.repaintCount);

        loader.getCpu().step();
        panel.setSnapshot(model.refresh());
        assertEquals(initialRepaints + 1, panel.repaintCount);
    }

    @Test
    @DisplayName("RAM ignores register-only changes but detects RAM changes")
    void memoryComparesOnlyItsDisplayValues() {
        Loader loader = TestMachines.sampleLoader();
        SystemOverviewModel model = new SystemOverviewModel(loader);
        SystemOverviewModel.Snapshot before = model.getSnapshot();
        loader.getRegisters().setEax(0x1234);
        SystemOverviewModel.Snapshot afterRegister = model.refresh();
        MemoryHardwarePanel memory = new MemoryHardwarePanel();
        CpuHardwarePanel cpu = new CpuHardwarePanel();

        assertFalse(memory.displayChanged(before, afterRegister));
        assertTrue(cpu.displayChanged(before, afterRegister));

        Loader largerMachine = new Loader(2 * 1024 * 1024);
        SystemOverviewModel.Snapshot larger =
                new SystemOverviewModel(largerMachine).getSnapshot();
        assertTrue(memory.displayChanged(before, larger));
    }

    private static final class TrackingPanel extends HardwarePanel {
        private static final long serialVersionUID = 1L;
        private int repaintCount;

        @Override
        public void repaint() {
            repaintCount++;
            super.repaint();
        }

        @Override
        protected void paintHardware(Graphics2D graphics) {
            // No drawing needed for this repaint-accounting test.
        }

        @Override
        protected boolean displayChanged(SystemOverviewModel.Snapshot previous,
                SystemOverviewModel.Snapshot next) {
            return previous.getLogicalTime() != next.getLogicalTime();
        }
    }
}
