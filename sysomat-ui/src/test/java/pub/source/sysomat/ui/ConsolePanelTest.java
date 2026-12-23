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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.util.List;
import java.util.Locale;

import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.ExampleSources;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.devices.ConsoleDevice;

/** Swing wiring tests for the console output view. */
class ConsolePanelTest {

    @Test
    @DisplayName("the Hello World syscall output is visible in a read-only view")
    void helloWorldOutputIsVisible() throws Exception {
        Loader built = ProgramBuilder.build(
                ProgramEditorModel.Language.ASSEMBLER,
                ExampleSources.read("01-hello.asm"),
                ProgramBuilder.configurationOf(TestMachines.sampleLoader()));
        built.getCpu().run(1000);
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, built);

        ConsolePanel panel = new ConsolePanel(app, new ConsoleModel(built));

        assertEquals("Hello World\n", outputArea(panel).getText());
        assertFalse(outputArea(panel).isEditable());
    }

    @Test
    @DisplayName("texts follow the locale without changing console output")
    void textsFollowLocale() {
        Loader loader = TestMachines.sampleLoader();
        write(loader, 'H', 'i');
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        ConsolePanel panel = new ConsolePanel(app, new ConsoleModel(loader));
        assertTrue(labels(panel).stream().anyMatch(label ->
                "Konsolenausgabe".equals(label.getText())));

        app.setLocale(Locale.ENGLISH);
        panel.applyTexts();

        assertTrue(labels(panel).stream().anyMatch(label ->
                "Console output".equals(label.getText())));
        assertEquals("Hi", outputArea(panel).getText());
    }

    @Test
    @DisplayName("the encoding selector covers UTF-8 and Latin-1")
    void encodingSelectorCoversBothCharsets() {
        Loader loader = TestMachines.sampleLoader();
        loader.getConsole().restoreOutput(List.of(0xC3, 0xA4));
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        ConsolePanel panel = new ConsolePanel(app, new ConsoleModel(loader));
        JComboBox<?> encoding = SwingTestSupport.find(panel, JComboBox.class)
                .get(0);
        assertEquals("Ã¤", outputArea(panel).getText());

        encoding.setSelectedIndex(1);
        assertEquals("ä", outputArea(panel).getText());
        assertTrue(labels(panel).stream().anyMatch(label ->
                label.getText() != null
                        && label.getText().contains("2 Bytes · 1 Zeichen")));

        encoding.setSelectedIndex(0);
        assertEquals("Ã¤", outputArea(panel).getText());
        assertTrue(labels(panel).stream().anyMatch(label ->
                label.getText() != null
                        && label.getText().contains("2 Bytes · 2 Zeichen")));
    }

    @Test
    @DisplayName("MachineViews rebinds and clears the existing console panel")
    void machineViewsRebindAndClearConsole() {
        Loader initial = TestMachines.sampleLoader();
        write(initial, 'A');
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, initial);
        MachineViews views = new MachineViews(app);
        ConsolePanel panel = SwingTestSupport.find(views, ConsolePanel.class)
                .get(0);
        assertEquals("A", outputArea(panel).getText());

        Loader restored = TestMachines.sampleLoader();
        write(restored, 'B');
        views.setLoader(restored);

        assertSame(panel, SwingTestSupport.find(views, ConsolePanel.class)
                .get(0));
        assertEquals("B", outputArea(panel).getText());

        restored.getConsole().restoreOutput(null);
        views.refresh();
        assertEquals("", outputArea(panel).getText());
        assertTrue(labels(panel).stream().anyMatch(label ->
                "Keine Ausgabe".equals(label.getText())));
    }

    @Test
    @DisplayName("long output remains scrollable in every visual variant")
    void longOutputAndVariants() {
        Loader loader = TestMachines.sampleLoader();
        for (int index = 0; index < 5_000; index++) {
            write(loader, 'x');
        }
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        ConsolePanel panel = new ConsolePanel(app, new ConsoleModel(loader));
        panel.refresh();
        assertEquals(5_000, outputArea(panel).getText().length());
        assertEquals(1, SwingTestSupport.find(panel, JScrollPane.class).size());

        VariantSupport support = new VariantSupport();
        Color normalBackground = panel.getBackground();
        for (UiVariant variant : UiVariant.values()) {
            support.apply(panel, variant);
            panel.refresh();
            assertEquals(5_000, outputArea(panel).getText().length());
            if (variant != UiVariant.NORMAL) {
                assertNotEquals(normalBackground, panel.getBackground());
                assertEquals(panel.getForeground(),
                        outputArea(panel).getForeground());
            }
            support.apply(panel, UiVariant.NORMAL);
        }
    }

    private static JTextArea outputArea(ConsolePanel panel) {
        return SwingTestSupport.find(panel, JTextArea.class).get(0);
    }

    private static List<JLabel> labels(ConsolePanel panel) {
        return SwingTestSupport.find(panel, JLabel.class);
    }

    private static void write(Loader loader, int... values) {
        for (int value : values) {
            loader.getConsole().writeRegister(ConsoleDevice.REG_DATA, value);
        }
    }
}
