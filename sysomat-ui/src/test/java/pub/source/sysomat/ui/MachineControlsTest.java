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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.lang.Loader;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JSlider;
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

    private static JButton button(MachineControls panel, String text) {
        return SwingTestSupport.find(panel, JButton.class).stream()
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing button " + text));
    }

    private static void awaitRunning(MachineController controller,
            boolean expected) throws InterruptedException {
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (controller.isRunning() != expected) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("controller did not reach running="
                        + expected);
            }
            Thread.sleep(5);
        }
    }
}