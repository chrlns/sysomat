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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.JButton;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.SwapDevice;

/** Tests for the live device cards on the hardware mainboard. */
class DeviceCardPanelTest {

    @Test
    @DisplayName("device cards show live values and clear change highlights")
    void deviceCardsShowValuesAndClearHighlights() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(model.getSnapshot());

        app.getLoader().getTimer().setReload(25);
        app.getLoader().getTimer().setEnabled(true);
        app.getLoader().getTimer().setCounter(7);
        app.getLoader().getConsole().writeRegister(ConsoleDevice.REG_DATA, 'H');
        app.getLoader().getSwap().writeRegister(SwapDevice.REG_SLOT, 3);
        panel.setSnapshot(model.refresh());

        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        assertTrue(panel.isActive(DeviceCardPanel.DeviceKind.SWAP));
        assertTrue(text(panel, "device.timer.values").getText().contains("25"));
        assertTrue(text(panel, "device.timer.values").getText().contains("7"));
        assertTrue(text(panel, "device.console.values").getText().contains("1"));
        assertTrue(text(panel, "device.swap.values").getText().contains("3"));

        panel.setSnapshot(model.refresh());
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.TIMER));
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.CONSOLE));
        assertFalse(panel.isActive(DeviceCardPanel.DeviceKind.SWAP));
    }

    @Test
    @DisplayName("every device card requests the existing device detail view")
    void deviceCardsRequestDetails() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        DeviceCardPanel panel = new DeviceCardPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(new SystemOverviewModel(app.getLoader()).getSnapshot());
        List<SystemOverviewPanel.Detail> requested = new ArrayList<>();
        panel.setDetailHandler(requested::add);

        for (JButton button : SwingTestSupport.find(panel, JButton.class)) {
            button.doClick();
        }

        assertEquals(3, requested.size());
        assertTrue(requested.stream().allMatch(detail ->
                detail == SystemOverviewPanel.Detail.DEVICES));
    }

    private static JTextArea text(DeviceCardPanel panel, String name) {
        return SwingTestSupport.find(panel, JTextArea.class).stream()
                .filter(text -> name.equals(text.getName()))
                .findFirst().orElseThrow();
    }
}
