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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowEvent;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JSlider;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.cpu.Decoder;
import pub.source.sysomat.machine.devices.KeyboardEvent;

/**
 * Display-backed smoke coverage for the main window and its central workflows.
 * The normal headless test run skips this class; {@code scripts/smoke-gui.sh}
 * starts it under Xvfb so the check is reproducible on headless Linux hosts.
 */
class MainWindowSmokeTest {

    private static JTabbedPane groupOf(JTabbedPane tabs, int index) {
        assertTrue(tabs.getComponentAt(index) instanceof JTabbedPane);
        return (JTabbedPane) tabs.getComponentAt(index);
    }

    private static void selectTab(JTabbedPane tabs, int groupIndex,
            int tabIndex) {
        JTabbedPane group = groupOf(tabs, groupIndex);
        group.setSelectedIndex(tabIndex);
        tabs.setSelectedIndex(groupIndex);
    }

    @Test
    @Timeout(30)
    @DisplayName("main window supports menus, keyboard breakpoints and execution")
    void mainWindowCentralWorkflow() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "requires a display; run scripts/smoke-gui.sh under Xvfb");
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MainWindow[] window = new MainWindow[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                window[0] = new MainWindow(model);
                window[0].setSize(1280, 900);
                window[0].setLocationRelativeTo(null);
                window[0].setVisible(true);
            });
            MainWindow main = window[0];
            JButton[] step = new JButton[1];
            JButton[] run = new JButton[1];
            JButton[] pause = new JButton[1];
            JList<?>[] disassembly = new JList<?>[1];
            JList<?>[] events = new JList<?>[1];

            SwingUtilities.invokeAndWait(() -> {
                assertEquals("Sys-O-Mat", main.getTitle());
                assertEquals(KeyEvent.VK_F,
                        main.getJMenuBar().getMenu(0).getMnemonic());
                assertEquals(KeyEvent.VK_V,
                        main.getJMenuBar().getMenu(1).getMnemonic());
                assertEquals(KeyEvent.VK_H,
                        main.getJMenuBar().getMenu(2).getMnemonic());
                step[0] = button(main, "Step");
                run[0] = button(main, "Run");
                pause[0] = button(main, "Pause");
                disassembly[0] = named(main, JList.class, "disassembly.list");
                EventPanel eventPanel = SwingTestSupport.find(main,
                        EventPanel.class).get(0);
                events[0] = SwingTestSupport.find(eventPanel, JList.class).get(0);
                disassembly[0].setSelectedIndex(1);
                press(disassembly[0], KeyEvent.VK_ENTER);
            });

            int breakpoint = Loader.TEXT_VA + Decoder.LENGTH;
            awaitEdt("keyboard breakpoint was set", () -> model.getLoader()
                    .getCpu().getBreakpoints().contains(breakpoint));
            SwingUtilities.invokeAndWait(() ->
                    press(disassembly[0], KeyEvent.VK_SPACE));
            awaitEdt("keyboard breakpoint was cleared", () -> !model.getLoader()
                    .getCpu().getBreakpoints().contains(breakpoint));

            int[] initialEip = new int[1];
            int[] initialEvents = new int[1];
            SwingUtilities.invokeAndWait(() -> {
                // Issue #96: default filter is STATE_CHANGE. Switch to "All"
                // so the smoke test sees all event kinds.
                EventPanel eventPanel = SwingTestSupport.find(main,
                        EventPanel.class).get(0);
                JComboBox<?> kinds = SwingTestSupport.find(eventPanel,
                        JComboBox.class).get(0);
                kinds.setSelectedIndex(0); // All
                initialEip[0] = model.getLoader().getRegisters().getEip();
                initialEvents[0] = events[0].getModel().getSize();
                step[0].doClick();
            });
            awaitEdt("step and event refresh", () ->
                    model.getLoader().getRegisters().getEip() != initialEip[0]
                            && events[0].getModel().getSize() > initialEvents[0]);

            SwingUtilities.invokeAndWait(() -> {
                MachineControls controls = SwingTestSupport.find(main,
                        MachineControls.class).get(0);
                JSlider tempo = SwingTestSupport.find(controls, JSlider.class)
                        .get(0);
                tempo.setValue(tempo.getMinimum());
                run[0].doClick();
            });
            awaitEdt("run started", () -> pause[0].isEnabled());
            SwingUtilities.invokeAndWait(() -> pause[0].doClick());
            awaitEdt("run paused", () -> run[0].isEnabled()
                    && !pause[0].isEnabled());

            SwingUtilities.invokeAndWait(() -> model.setLocale(Locale.GERMAN));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(KeyEvent.VK_D,
                        main.getJMenuBar().getMenu(0).getMnemonic());
                assertEquals(KeyEvent.VK_A,
                        main.getJMenuBar().getMenu(1).getMnemonic());
                assertEquals(KeyEvent.VK_H,
                        main.getJMenuBar().getMenu(2).getMnemonic());
                MachineViews views = SwingTestSupport.find(main,
                        MachineViews.class).get(0);
                JTabbedPane tabs = (JTabbedPane) views.getComponent(0);
                assertEquals(6, tabs.getTabCount());
                assertTrue(tabs.getComponentAt(0)
                        instanceof SystemOverviewPanel);
                assertEquals("Übersicht", tabs.getTitleAt(0));
                assertEquals("Editor", tabs.getTitleAt(1));
                assertEquals("CPU", tabs.getTitleAt(2));
                assertEquals("Speicher", tabs.getTitleAt(3));
                assertEquals("Synchronisation", tabs.getTitleAt(4));
                assertEquals("Konsole", tabs.getTitleAt(5));
                assertTrue(tabs.getComponentAt(4)
                        instanceof SynchronizationPanel);
                assertTrue(tabs.getComponentAt(5) instanceof ConsolePanel);
                JTabbedPane cpu = groupOf(tabs, 2);
                assertEquals("Register", cpu.getTitleAt(0));
                assertEquals("Disassembly", cpu.getTitleAt(1));
                assertEquals("Stack", cpu.getTitleAt(2));
                JTabbedPane memory = groupOf(tabs, 3);
                assertEquals("Hexdump", memory.getTitleAt(0));
                assertEquals("Speicher-Labor", memory.getTitleAt(1));
                assertEquals("Seitenfehler", memory.getTitleAt(2));
                selectTab(tabs, 3, 2);
                assertEquals(3, tabs.getSelectedIndex());
                assertEquals(2, memory.getSelectedIndex());
            });
        } finally {
            if (window[0] != null) {
                SwingUtilities.invokeAndWait(() -> window[0].dispose());
            }
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("touch and physical keyboard share deterministic logical input")
    void keyboardInputUsesSharedDeterministicPath() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "requires a display; run scripts/smoke-gui.sh under Xvfb");
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MainWindow[] window = new MainWindow[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                window[0] = new MainWindow(model);
                window[0].setSize(1280, 900);
                window[0].setVisible(true);
            });
            MainWindow main = window[0];
            JTextField[] input = new JTextField[1];
            SwingUtilities.invokeAndWait(() -> {
                MachineViews views = SwingTestSupport.find(main,
                        MachineViews.class).get(0);
                JTabbedPane tabs = (JTabbedPane) views.getComponent(0);
                tabs.setSelectedIndex(5);
                input[0] = named(main, JTextField.class, "keyboard.input");
                named(main, JButton.class, "keyboard.touch.A").doClick();
            });
            awaitEdt("touch keyboard event", () ->
                    model.getLoader().getKeyboard().getPendingCount() == 1);

            Thread.sleep(30);
            SwingUtilities.invokeAndWait(() -> {
                // Issue #96: default filter is STATE_CHANGE. Switch to "All"
                // so the smoke test sees keyboard (EXTERNAL) events.
                EventPanel eventPanel = SwingTestSupport.find(main,
                        EventPanel.class).get(0);
                JComboBox<?> kinds = SwingTestSupport.find(eventPanel,
                        JComboBox.class).get(0);
                kinds.setSelectedIndex(0); // All
                main.toFront();
                input[0].requestFocusInWindow();
            });
            awaitEdt("keyboard input focus", () -> input[0].hasFocus());
            SwingUtilities.invokeAndWait(() -> input[0].dispatchEvent(
                    new KeyEvent(input[0], KeyEvent.KEY_PRESSED, 0, 0,
                            KeyEvent.VK_ENTER, '\n')));
            awaitEdt("physical keyboard event and protocol", () ->
                    model.getLoader().getKeyboard().getPendingCount() == 2
                            && model.getEventModel().getVisibleRecords().stream()
                                    .filter(record -> record.getText()
                                            .contains("keyboard"))
                                    .count() == 2);

            SwingUtilities.invokeAndWait(() -> {
                KeyboardEvent touch = model.getLoader().getKeyboard()
                        .getPendingEvents().get(0);
                KeyboardEvent physical = model.getLoader().getKeyboard()
                        .getPendingEvents().get(1);
                assertEquals(KeyEvent.VK_A, touch.getKeyCode());
                assertEquals('A', touch.getCharacter());
                assertEquals(KeyEvent.VK_ENTER, physical.getKeyCode());
                assertEquals('\n', physical.getCharacter());
                assertEquals(0, touch.getLogicalTime());
                assertEquals(touch.getLogicalTime(), physical.getLogicalTime(),
                        "wall-clock delay does not advance logical input time");
            });
        } finally {
            if (window[0] != null) {
                SwingUtilities.invokeAndWait(() -> window[0].dispose());
            }
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("F1 opens the modular manual with page selection")
    void manualOpensModularPages() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "requires a display; run scripts/smoke-gui.sh under Xvfb");
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MainWindow[] window = new MainWindow[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                window[0] = new MainWindow(model);
                window[0].setVisible(true);
            });
            MainWindow main = window[0];
            SwingUtilities.invokeAndWait(() -> {
                var helpMenu = main.getJMenuBar().getMenu(2);
                for (int index = 0; index < helpMenu.getItemCount(); index++) {
                    JMenuItem item = helpMenu.getItem(index);
                    if (item != null && model.getMessages().get("help.manual")
                            .equals(item.getText())) {
                        item.doClick();
                        return;
                    }
                }
                throw new AssertionError("missing user manual menu item");
            });
            awaitEdt("modular manual window", () -> manualPanel() != null);
            SwingUtilities.invokeAndWait(() -> {
                ManualPanel panel = manualPanel();
                assertEquals("index-en.html",
                        panel.currentPage().getFileName().toString());
                JComboBox<?> selector = (JComboBox<?>) panel.getComponent(0);
                selector.setSelectedItem("getting-started");
                assertEquals("getting-started-en.html",
                        panel.currentPage().getFileName().toString());
            });
            SwingUtilities.invokeAndWait(() -> model.setLocale(Locale.GERMAN));
            awaitEdt("manual page retained across language switch", () -> {
                ManualPanel panel = manualPanel();
                return panel != null && "getting-started.html".equals(
                        panel.currentPage().getFileName().toString());
            });
        } finally {
            if (window[0] != null) {
                SwingUtilities.invokeAndWait(() -> window[0].dispose());
            }
        }
    }

    @Test
    @Timeout(60)
    @DisplayName("unsaved work guard protects New, Open, Exit and window close")
    void unsavedWorkGuardProtectsSessionActions() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "requires a display; run scripts/smoke-gui.sh under Xvfb");
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        MainWindow[] window = new MainWindow[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                window[0] = new MainWindow(model);
                window[0].setVisible(true);
                model.getProjectModel().getSelected().getModel()
                        .setSource("section .text\nstart: nop\n");
            });
            MainWindow main = window[0];
            Loader original = model.getLoader();

            assertCancelledSessionAction(main, model,
                    model.getMessages().get("file.new"), original);
            assertCancelledSessionAction(main, model,
                    model.getMessages().get("file.open"), original);
            assertCancelledSessionAction(main, model,
                    model.getMessages().get("file.exit"), original);

            SwingUtilities.invokeLater(() -> main.dispatchEvent(
                    new WindowEvent(main, WindowEvent.WINDOW_CLOSING)));
            clickUnsavedOption("Cancel");
            assertSame(original, model.getLoader());
            assertTrue(model.isDirty());
            assertTrue(main.isDisplayable());

            SwingUtilities.invokeLater(() -> menuItem(main,
                    model.getMessages().get("file.new")).doClick());
            clickUnsavedOption("Discard");
            awaitEdt("discarded project was replaced", () ->
                    model.getLoader() != original && !model.isDirty());
            assertTrue(main.isDisplayable());
        } finally {
            if (window[0] != null) {
                SwingUtilities.invokeAndWait(() -> window[0].dispose());
            }
        }
    }

    private static void assertCancelledSessionAction(MainWindow main,
            AppModel model, String itemText, Loader original) throws Exception {
        SwingUtilities.invokeLater(() -> menuItem(main, itemText).doClick());
        clickUnsavedOption("Cancel");
        assertSame(original, model.getLoader());
        assertTrue(model.isDirty());
        assertTrue(main.isDisplayable());
    }

    private static void clickUnsavedOption(String option) throws Exception {
        awaitEdt("unsaved confirmation " + option, () -> {
            JDialog dialog = unsavedDialog();
            if (dialog == null) {
                return false;
            }
            return SwingTestSupport.find(dialog, JButton.class).stream()
                    .filter(button -> option.equals(button.getText()))
                    .findFirst()
                    .map(button -> {
                        button.doClick();
                        return true;
                    })
                    .orElse(false);
        });
        awaitEdt("unsaved confirmation closed", () ->
                unsavedDialog() == null);
    }

    private static ManualPanel manualPanel() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing()) {
                var panels = SwingTestSupport.find(dialog, ManualPanel.class);
                if (!panels.isEmpty()) {
                    return panels.get(0);
                }
            }
        }
        return null;
    }

    private static JDialog unsavedDialog() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing()
                    && "Unsaved changes".equals(dialog.getTitle())) {
                return dialog;
            }
        }
        return null;
    }

    private static JMenuItem menuItem(MainWindow main, String text) {
        var menu = main.getJMenuBar().getMenu(0);
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            if (item != null && text.equals(item.getText())) {
                return item;
            }
        }
        throw new AssertionError("missing menu item " + text);
    }

    private static JButton button(Container root, String text) {
        return SwingTestSupport.find(root, JButton.class).stream()
                .filter(candidate -> text.equals(candidate.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing button " + text));
    }

    private static <T extends Component> T named(Container root, Class<T> type,
            String name) {
        return SwingTestSupport.find(root, type).stream()
                .filter(component -> name.equals(component.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing component " + name));
    }

    private static void press(JList<?> list, int keyCode) {
        Object actionKey = list.getInputMap(JComponent.WHEN_FOCUSED).get(
                KeyStroke.getKeyStroke(keyCode, 0));
        assertNotNull(actionKey, "missing keyboard binding");
        Action action = list.getActionMap().get(actionKey);
        assertNotNull(action, "missing keyboard action");
        action.actionPerformed(new ActionEvent(list,
                ActionEvent.ACTION_PERFORMED, "toggleBreakpoint"));
    }

    private static void awaitEdt(String description,
            EdtCondition condition) throws Exception {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            AtomicBoolean result = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() -> result.set(condition.evaluate()));
            if (result.get()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("timed out: " + description);
    }

    @FunctionalInterface
    private interface EdtCondition {
        boolean evaluate();
    }
}
