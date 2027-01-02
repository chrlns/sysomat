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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.lang.Loader;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.Locale;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JSeparator;
import javax.swing.JSlider;
import javax.swing.KeyStroke;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Headless wiring tests for {@link MachineControls}. */
class MachineControlsTest {

    @Test
    @DisplayName("buttons, tempo, micro-step and reset invoke their models")
    void controlsInvokeModels() throws Exception {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        Loader initial = model.getLoader();
        try (MachineController controller = new MachineController(
                model.getLoader())) {
            MachineControls panel = new MachineControls(model, controller);
            assertTrue(button(panel, "Schritt").isEnabled());
            assertTrue(button(panel, "Start").isEnabled());
            assertFalse(button(panel, "Pause").isEnabled());

            JSlider tempo = SwingTestSupport.find(panel, JSlider.class).get(0);
            assertEquals(0, tempo.getMinimum());
            assertEquals(MachineControls.TEMPO_SLIDER_STEPS,
                    tempo.getMaximum());
            tempo.setValue(MachineControls.sliderValue(100));
            assertEquals(100, controller.getInstructionsPerSecond());
            tempo.setValue(250);
            assertEquals(10, controller.getInstructionsPerSecond());

            button(panel, "Schritt").doClick();
            controller.awaitIdle();
            assertEquals(Loader.TEXT_VA + 16,
                    model.getLoader().getRegisters().getEip());
            long logicalTime = model.getLoader().getCpu().getLogicalTime();
            panel.refresh();
            assertTrue(button(panel, "Mikroschritt").isEnabled());
            button(panel, "Mikroschritt").doClick();
            controller.awaitIdle();
            assertEquals(logicalTime,
                    model.getLoader().getCpu().getLogicalTime());
            assertTrue(controller.getEventModel().getSelectedSequence() > 0);

            model.addPropertyChangeListener(event -> {
                if (AppModel.PROP_SESSION.equals(event.getPropertyName())) {
                    controller.setLoader(model.getLoader());
                }
            });
            button(panel, "Reset").doClick();
            assertNotSame(initial, model.getLoader());
            assertEquals(Loader.TEXT_VA,
                    model.getLoader().getRegisters().getEip());
            assertEquals(0, controller.getEventModel().size());
            panel.refresh();
            assertFalse(button(panel, "Mikroschritt").isEnabled());

            model.setLocale(Locale.ENGLISH);
            panel.applyTexts();
            assertTrue(button(panel, "Run").isEnabled());
            assertFalse(button(panel, "Microstep").isEnabled());
        }
    }

    @Test
    @DisplayName("execution, tempo and state controls are grouped on the left")
    void executionTempoAndStateControlsAreGroupedOnTheLeft() throws Exception {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        try (MachineController controller = new MachineController(
                model.getLoader())) {
            MachineControls panel = new MachineControls(model, controller);
            BorderLayout layout = (BorderLayout) panel.getLayout();
            JButton step = button(panel, "Schritt");
            JSlider tempo = SwingTestSupport.find(panel, JSlider.class).get(0);
            JLabel state = label(panel, "Pausiert");

            assertEquals(BorderLayout.NORTH,
                    layout.getConstraints(step.getParent()));
            assertEquals(step.getParent(), tempo.getParent());
            assertEquals(step.getParent(), state.getParent());
            FlowLayout controlsLayout = (FlowLayout) step.getParent().getLayout();
            assertEquals(FlowLayout.LEFT, controlsLayout.getAlignment());

            panel.setSize(1000, 100);
            panel.doLayout();
            step.getParent().doLayout();
            assertTrue(tempo.getX() > step.getX());
            assertTrue(state.getX() > tempo.getX());
            assertTrue(tempo.getX() + tempo.getWidth() <= panel.getWidth());
        }
    }

    @Test
    @DisplayName("execution shortcuts trigger controls and show localized hints")
    void executionShortcutsTriggerControlsAndShowLocalizedHints() throws Exception {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        try (MachineController controller = new MachineController(
                model.getLoader())) {
            MachineControls panel = new MachineControls(model, controller);
            assertEquals("Schritt ausführen (F7)",
                    button(panel, "Schritt").getToolTipText());
            assertEquals("Mikroschritt ausführen (F8)",
                    button(panel, "Mikroschritt").getToolTipText());
            assertEquals("Start (F5)", button(panel, "Start").getToolTipText());
            assertEquals("Pause (Shift+F5)",
                    button(panel, "Pause").getToolTipText());

            clickShortcut(panel, KeyEvent.VK_F7, 0);
            controller.awaitIdle();
            assertEquals(Loader.TEXT_VA + 16,
                    model.getLoader().getRegisters().getEip());
            panel.refresh();
            long logicalTime = model.getLoader().getCpu().getLogicalTime();
            clickShortcut(panel, KeyEvent.VK_F8, 0);
            controller.awaitIdle();
            assertEquals(logicalTime,
                    model.getLoader().getCpu().getLogicalTime());

            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            clickShortcut(panel, KeyEvent.VK_F5, 0);
            awaitRunning(controller, true);
            panel.refresh();
            clickShortcut(panel, KeyEvent.VK_F5, InputEvent.SHIFT_DOWN_MASK);
            controller.awaitIdle();
            assertFalse(controller.isRunning());

            model.setLocale(Locale.ENGLISH);
            panel.applyTexts();
            assertEquals("Execute one instruction (F7)",
                    button(panel, "Step").getToolTipText());
            assertEquals("Step through instruction events (F8)",
                    button(panel, "Microstep").getToolTipText());
            assertEquals("Start continuous execution (F5)",
                    button(panel, "Run").getToolTipText());
            assertEquals("Pause continuous execution (Shift+F5)",
                    button(panel, "Pause").getToolTipText());
        }
    }

    @Test
    @DisplayName("status facts are separated and breakpoint hint is contextual")
    void statusFactsAreSeparatedAndHintIsContextual() throws Exception {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        try (MachineController controller = new MachineController(
                model.getLoader())) {
            MachineControls panel = new MachineControls(model, controller);
            JLabel state = label(panel, "Pausiert");
            JLabel hint = label(panel,
                    "Klick in die Disassembly schaltet einen Haltepunkt");
            assertTrue(state.getFont().isBold());
            assertEquals(2,
                    SwingTestSupport.find(panel, JSeparator.class).size());
            assertFalse(hint.isVisible());

            panel.setBreakpointHintVisible(true);
            assertTrue(hint.isVisible());
            panel.setBreakpointHintVisible(false);
            assertFalse(hint.isVisible());

            model.setLocale(Locale.ENGLISH);
            panel.applyTexts();
            assertEquals("Click the disassembly to toggle a breakpoint",
                    hint.getText());
        }
    }

    @Test
    @DisplayName("tempo slider uses a logarithmic scale with exact endpoints")
    void tempoMappingIsLogarithmic() {
        assertEquals(0, MachineControls.sliderValue(1));
        assertEquals(500, MachineControls.sliderValue(100));
        assertEquals(MachineControls.TEMPO_SLIDER_STEPS,
                MachineControls.sliderValue(10_000));
        assertEquals(1, MachineControls.instructionsPerSecond(0));
        assertEquals(10, MachineControls.instructionsPerSecond(250));
        assertEquals(100, MachineControls.instructionsPerSecond(500));
        assertEquals(10_000,
                MachineControls.instructionsPerSecond(
                        MachineControls.TEMPO_SLIDER_STEPS));
    }

    @Test
    @DisplayName("run and pause update button enablement")
    void runPauseEnablement() throws Exception {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        try (MachineController controller = new MachineController(
                model.getLoader())) {
            MachineControls panel = new MachineControls(model, controller);
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            button(panel, "Run").doClick();
            awaitRunning(controller, true);
            panel.refresh();
            assertTrue(button(panel, "Pause").isEnabled());
            assertFalse(button(panel, "Step").isEnabled());

            button(panel, "Pause").doClick();
            controller.awaitIdle();
            panel.refresh();
            assertFalse(controller.isRunning());
            assertTrue(button(panel, "Run").isEnabled());
            assertTrue(button(panel, "Step").isEnabled());
        }
    }

    @Test
    @DisplayName("reset during run pauses and rebinds the initial machine")
    void resetDuringRun() throws Exception {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        Loader initial = model.getLoader();
        try (MachineController controller = new MachineController(
                model.getLoader())) {
            model.addPropertyChangeListener(event -> {
                if (AppModel.PROP_SESSION.equals(event.getPropertyName())) {
                    controller.setLoader(model.getLoader());
                }
            });
            MachineControls panel = new MachineControls(model, controller);
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            button(panel, "Run").doClick();
            awaitRunning(controller, true);

            button(panel, "Reset").doClick();

            assertFalse(controller.isRunning());
            assertNotSame(initial, model.getLoader());
            assertEquals(Loader.TEXT_VA,
                    model.getLoader().getRegisters().getEip());
            assertEquals(0, model.getLoader().getCpu().getLogicalTime());
            assertEquals(0, controller.getEventModel().size());
        }
    }

    private static void clickShortcut(MachineControls panel, int keyCode,
            int modifiers) {
        KeyStroke keyStroke = KeyStroke.getKeyStroke(keyCode, modifiers);
        Object actionKey = panel.getInputMap(
                JComponent.WHEN_IN_FOCUSED_WINDOW).get(keyStroke);
        assertNotNull(actionKey, "missing keyboard binding " + keyStroke);
        Action action = panel.getActionMap().get(actionKey);
        assertNotNull(action, "missing keyboard action " + keyStroke);
        action.actionPerformed(null);
    }

    private static JLabel label(MachineControls panel, String text) {
        return SwingTestSupport.find(panel, JLabel.class).stream()
                .filter(label -> text.equals(label.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing label " + text));
    }

    private static JButton button(MachineControls panel, String text) {
        return SwingTestSupport.find(panel, JButton.class).stream()
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing button " + text));
    }

    private static void awaitRunning(MachineController controller,
            boolean expected) throws InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (controller.isRunning() != expected) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("controller did not reach running="
                        + expected);
            }
            Thread.sleep(5);
        }
    }
}