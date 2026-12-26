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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import javax.swing.JLabel;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.machine.EventLog;

/** Tests for the read-only bus statistics strip. */
class BusStripPanelTest {

    @Test
    @DisplayName("the strip renders localized statistics and follows the palette")
    void rendersStatisticsAndTheme() {
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewModel model = new SystemOverviewModel(app.getLoader());
        EventListModel events = new EventListModel();
        events.append(0, EventLog.Entry.Kind.MEMORY_READ,
                "read [00001000]");
        BusStripPanel panel = new BusStripPanel();
        panel.setMessages(app.getMessages());
        panel.setSnapshot(BusStripModel.capture(model.getSnapshot(), events));

        assertEquals(app.getMessages().get("overview.hardware.bus.accesses", 1),
                label(panel, "bus.accesses").getText());
        assertTrue(textArea(panel, "bus.lastAccess").getText()
                .contains("read [00001000]"));
        panel.applyTheme(Theme.PHOSPHOR);
        assertEquals(RetroPalette.PHOSPHOR.panelRecessed(),
                panel.getBackground());
    }

    private static JLabel label(BusStripPanel panel, String name) {
        return SwingTestSupport.find(panel, JLabel.class).stream()
                .filter(label -> name.equals(label.getName()))
                .findFirst().orElseThrow();
    }

    private static JTextArea textArea(BusStripPanel panel, String name) {
        return SwingTestSupport.find(panel, JTextArea.class).stream()
                .filter(text -> name.equals(text.getName()))
                .findFirst().orElseThrow();
    }
}
