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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Font;
import java.util.List;
import java.util.Locale;

import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the reusable LCD machine-state styling (issue #48, part A.3). */
class LcdLabelTest {

    @Test
    @DisplayName("the label uses the central Workbench LCD palette")
    void workbenchLabelUsesCentralPalette() {
        LcdLabel label = new LcdLabel("0x00400000");
        RetroPalette palette = RetroPalette.WORKBENCH;

        assertAll(
                () -> assertEquals(palette.lcdBackground(),
                        label.getBackground()),
                () -> assertEquals(palette.lcdForeground(),
                        label.getForeground()),
                () -> assertEquals(Font.MONOSPACED,
                        label.getFont().getName()),
                () -> assertNotNull(label.getBorder()));
    }

    @Test
    @DisplayName("the default list and table renderers inherit LCD colours")
    void defaultRenderersInheritLcdColours() {
        RetroPalette palette = RetroPalette.PHOSPHOR;
        JList<String> list = new JList<>(new String[] {"0x00400000"});
        LcdLabel.applyTo(list, Theme.PHOSPHOR);
        Component listCell = list.getCellRenderer()
                .getListCellRendererComponent(list, "0x00400000", 0,
                        false, false);

        JTable table = new JTable(
                new Object[][] {{"eax", "0x00000000", "0"}},
                new Object[] {"Register", "Hex", "Decimal"});
        LcdLabel.applyTo(table, Theme.PHOSPHOR);
        Component tableCell = table.prepareRenderer(
                table.getCellRenderer(0, 1), 0, 1);

        assertAll(
                () -> assertEquals(palette.lcdBackground(),
                        listCell.getBackground()),
                () -> assertEquals(palette.lcdForeground(),
                        listCell.getForeground()),
                () -> assertEquals(palette.lcdBackground(),
                        tableCell.getBackground()),
                () -> assertEquals(palette.lcdForeground(),
                        tableCell.getForeground()),
                () -> assertEquals(palette.accent(),
                        list.getSelectionBackground()),
                () -> assertEquals(palette.accent(),
                        table.getSelectionBackground()));
    }

    @Test
    @DisplayName("machine views reapply the selected theme to every LCD view")
    void machineViewsReapplySelectedTheme() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MachineViews views = new MachineViews(model);
        JTable registers = SwingTestSupport.find(views, JTable.class).get(0);
        List<JList> lists = SwingTestSupport.find(views, JList.class);
        ConsolePanel console = SwingTestSupport.find(views, ConsolePanel.class)
                .get(0);
        JTextArea output = SwingTestSupport.find(console, JTextArea.class)
                .get(0);
        assertTrue(lists.size() >= 3, "hexdump, disassembly and stack lists");

        model.setTheme(Theme.PHOSPHOR);
        views.applyVariant();

        RetroPalette phosphor = RetroPalette.PHOSPHOR;
        assertAll(
                () -> assertEquals(phosphor.lcdBackground(),
                        registers.getBackground()),
                () -> assertEquals(phosphor.lcdBackground(),
                        output.getBackground()),
                () -> assertEquals(phosphor.lcdForeground(),
                        output.getForeground()));
        for (JList<?> list : lists) {
            assertEquals(phosphor.lcdBackground(), list.getBackground());
            assertEquals(phosphor.lcdForeground(), list.getForeground());
        }

        model.setTheme(Theme.WORKBENCH);
        views.applyVariant();
        assertEquals(RetroPalette.WORKBENCH.lcdBackground(),
                registers.getBackground());
        assertEquals(RetroPalette.WORKBENCH.lcdBackground(),
                output.getBackground());
    }

    @Test
    @DisplayName("the console output and its status use the LCD palette")
    void consoleUsesLcdPalette() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.PHOSPHOR,
                TestMachines.sampleLoader());
        ConsolePanel panel = new ConsolePanel(model,
                new ConsoleModel(model.getLoader()));
        JTextArea output = SwingTestSupport.find(panel, JTextArea.class)
                .get(0);
        LcdLabel status = SwingTestSupport.find(panel, LcdLabel.class).get(0);

        assertAll(
                () -> assertEquals(RetroPalette.PHOSPHOR.lcdBackground(),
                        output.getBackground()),
                () -> assertEquals(RetroPalette.PHOSPHOR.lcdForeground(),
                        output.getForeground()),
                () -> assertEquals(RetroPalette.PHOSPHOR.lcdBackground(),
                        status.getBackground()),
                () -> assertEquals(RetroPalette.PHOSPHOR.lcdForeground(),
                        status.getForeground()));
    }
}
