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

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSeparator;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;

/**
 * The thin Swing control bar of task T7.3. All execution behavior lives
 * in {@link MachineController} and all reset behavior in {@link AppModel};
 * this panel only invokes them and renders their state.
 */
public final class MachineControls extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final String STEP_ACTION_KEY = "execution.step";
    private static final String MICRO_STEP_ACTION_KEY = "execution.microstep";
    private static final String RUN_ACTION_KEY = "execution.run";
    private static final String PAUSE_ACTION_KEY = "execution.pause";

    /** The application model used for messages and full machine reset. */
    private final AppModel model;
    /** The execution controller invoked by the buttons and tempo slider. */
    private final MachineController controller;

    /** Button single-stepping one instruction. */
    private final JButton stepButton = new JButton();
    /** Button stepping through the events of one instruction in the display. */
    private final JButton microStepButton = new JButton();
    /** Button starting continuous execution. */
    private final JButton runButton = new JButton();
    /** Button pausing continuous execution. */
    private final JButton pauseButton = new JButton();
    /** Button resetting the machine to its initial state. */
    private final JButton resetButton = new JButton();
    /** Number of logarithmic slider positions between the tempo limits. */
    static final int TEMPO_SLIDER_STEPS = 1000;
    private static final double TEMPO_LOG_RANGE = Math.log(
            (double) MachineController.MAX_INSTRUCTIONS_PER_SECOND
                    / MachineController.MIN_INSTRUCTIONS_PER_SECOND);

    /** Slider selecting the execution speed on a logarithmic scale. */
    private final JSlider tempoSlider = new JSlider(0, TEMPO_SLIDER_STEPS,
            sliderValue(MachineController.DEFAULT_INSTRUCTIONS_PER_SECOND));
    /** Prevents refresh from feeding a programmatic slider change back. */
    private boolean adjustingTempo;
    /** Label showing the current tempo value. */
    private final JLabel tempoLabel = new JLabel();
    /** Label captions the tempo slider. */
    private final JLabel tempoCaption = new JLabel();
    /** Label showing the current controller stop state. */
    private final JLabel stateLabel = new JLabel();
    /** Separator between tempo and machine state. */
    private final JSeparator statusSeparator = new JSeparator(
            SwingConstants.VERTICAL);
    /** Separator before the contextual breakpoint hint. */
    private final JSeparator breakpointSeparator = new JSeparator(
            SwingConstants.VERTICAL);
    /** Label hinting at breakpoint handling. */
    private final JLabel breakpointHint = new JLabel();

    /** Converts an instructions-per-second value to a slider position. */
    static int sliderValue(int instructionsPerSecond) {
        int value = Math.max(MachineController.MIN_INSTRUCTIONS_PER_SECOND,
                Math.min(MachineController.MAX_INSTRUCTIONS_PER_SECOND,
                        instructionsPerSecond));
        double fraction = Math.log((double) value
                / MachineController.MIN_INSTRUCTIONS_PER_SECOND)
                / TEMPO_LOG_RANGE;
        return (int) Math.round(fraction * TEMPO_SLIDER_STEPS);
    }

    /** Converts a slider position to a bounded instructions-per-second value. */
    static int instructionsPerSecond(int position) {
        int bounded = Math.max(0, Math.min(TEMPO_SLIDER_STEPS, position));
        if (bounded == 0) {
            return MachineController.MIN_INSTRUCTIONS_PER_SECOND;
        }
        if (bounded == TEMPO_SLIDER_STEPS) {
            return MachineController.MAX_INSTRUCTIONS_PER_SECOND;
        }
        double logarithm = Math.log(
                MachineController.MIN_INSTRUCTIONS_PER_SECOND)
                + (double) bounded / TEMPO_SLIDER_STEPS * TEMPO_LOG_RANGE;
        return Math.max(MachineController.MIN_INSTRUCTIONS_PER_SECOND,
                Math.min(MachineController.MAX_INSTRUCTIONS_PER_SECOND,
                        (int) Math.round(Math.exp(logarithm))));
    }

    /**
     * Creates the control bar and wires all buttons, the tempo slider
     * and the state labels to the given model and controller.
     *
     * @param model the application model used for full machine reset
     * @param controller the execution controller
     */
    public MachineControls(AppModel model, MachineController controller) {
        if (model == null || controller == null) {
            throw new IllegalArgumentException(
                    "model and controller must not be null");
        }
        this.model = model;
        this.controller = controller;
        setLayout(new BorderLayout());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        buttons.add(stepButton);
        buttons.add(microStepButton);
        buttons.add(runButton);
        buttons.add(pauseButton);
        buttons.add(resetButton);
        add(buttons, BorderLayout.CENTER);

        JPanel settings = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        settings.add(tempoCaption);
        settings.add(tempoSlider);
        settings.add(tempoLabel);
        settings.add(statusSeparator);
        settings.add(stateLabel);
        settings.add(breakpointSeparator);
        settings.add(breakpointHint);
        breakpointSeparator.setVisible(false);
        breakpointHint.setVisible(false);
        add(settings, BorderLayout.SOUTH);

        stepButton.addActionListener(event -> controller.step());
        microStepButton.addActionListener(event -> controller.microStep());
        runButton.addActionListener(event -> controller.run());
        pauseButton.addActionListener(event -> controller.pause());
        resetButton.addActionListener(event -> {
            controller.pauseAndWait();
            model.resetMachine();
        });
        installExecutionKeyboardActions();
        tempoSlider.addChangeListener(event -> {
            if (adjustingTempo) {
                return;
            }
            controller.setInstructionsPerSecond(
                    instructionsPerSecond(tempoSlider.getValue()));
            updateTempoLabel();
        });
        applyTexts();
        refresh();
    }

    /** Installs window-wide debugger shortcuts on the existing buttons. */
    private void installExecutionKeyboardActions() {
        installExecutionKeyboardAction(KeyEvent.VK_F7, 0,
                STEP_ACTION_KEY, stepButton);
        installExecutionKeyboardAction(KeyEvent.VK_F8, 0,
                MICRO_STEP_ACTION_KEY, microStepButton);
        installExecutionKeyboardAction(KeyEvent.VK_F5, 0,
                RUN_ACTION_KEY, runButton);
        installExecutionKeyboardAction(KeyEvent.VK_F5,
                InputEvent.SHIFT_DOWN_MASK, PAUSE_ACTION_KEY, pauseButton);
    }

    private void installExecutionKeyboardAction(int keyCode, int modifiers,
            String actionKey, JButton button) {
        AbstractAction action = new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent event) {
                button.doClick();
            }
        };
        getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(keyCode, modifiers), actionKey);
        getActionMap().put(actionKey, action);
    }

    /** Re-reads all visible control texts from the current bundle. */
    public void applyTexts() {
        Messages messages = model.getMessages();
        // Issue #97: toolbar icons (texts/tooltips remain unchanged).
        stepButton.setIcon(ToolbarIcons.step());
        microStepButton.setIcon(ToolbarIcons.microStep());
        runButton.setIcon(ToolbarIcons.run());
        pauseButton.setIcon(ToolbarIcons.pause());
        resetButton.setIcon(ToolbarIcons.reset());
        stepButton.setText(messages.get("control.step"));
        stepButton.setToolTipText(messages.get("control.step.tip"));
        stepButton.getAccessibleContext().setAccessibleName(
                messages.get("access.step"));
        microStepButton.setText(messages.get("control.microstep"));
        microStepButton.setToolTipText(messages.get("control.microstep.tip"));
        microStepButton.getAccessibleContext().setAccessibleName(
                messages.get("access.microstep"));
        runButton.setText(messages.get("control.run"));
        runButton.setToolTipText(messages.get("control.run.tip"));
        runButton.getAccessibleContext().setAccessibleName(
                messages.get("access.run"));
        pauseButton.setText(messages.get("control.pause"));
        pauseButton.setToolTipText(messages.get("control.pause.tip"));
        pauseButton.getAccessibleContext().setAccessibleName(
                messages.get("access.pause"));
        resetButton.setText(messages.get("control.reset"));
        resetButton.setToolTipText(messages.get("control.reset.tip"));
        resetButton.getAccessibleContext().setAccessibleName(
                messages.get("access.reset"));
        tempoCaption.setText(messages.get("control.tempo"));
        tempoSlider.setToolTipText(messages.get("control.tempo.tip"));
        tempoSlider.getAccessibleContext().setAccessibleName(
                messages.get("access.tempo"));
        stateLabel.setFont(stateLabel.getFont().deriveFont(Font.BOLD));
        breakpointHint.setText(messages.get("control.breakpoint.hint"));
        updateTempoLabel();
    }

    /** Shows the breakpoint hint only while the disassembly tab is active. */
    void setBreakpointHintVisible(boolean visible) {
        breakpointHint.setVisible(visible);
        breakpointSeparator.setVisible(visible);
        revalidate();
        repaint();
    }

    private void updateTempoLabel() {
        tempoLabel.setText(model.getMessages().get("control.tempo.value",
                controller.getInstructionsPerSecond()));
    }

    /** Updates button enablement and the displayed controller state. */
    public void refresh() {
        boolean running = controller.isRunning();
        stepButton.setEnabled(!running);
        microStepButton.setEnabled(!running && controller.canMicroStep());
        runButton.setEnabled(!running);
        pauseButton.setEnabled(running);
        adjustingTempo = true;
        try {
            tempoSlider.setValue(sliderValue(
                    controller.getInstructionsPerSecond()));
        } finally {
            adjustingTempo = false;
        }
        updateTempoLabel();

        Messages messages = model.getMessages();
        String stateKey;
        if (running) {
            stateKey = "control.state.running";
        } else {
            switch (controller.getStopReason()) {
                case BREAKPOINT:
                    stateKey = "control.state.breakpoint";
                    break;
                case STOPPED:
                    stateKey = "control.state.stopped";
                    break;
                case CRASHED:
                    stateKey = "control.state.crashed";
                    break;
                case ERROR:
                    stateKey = "control.state.error";
                    break;
                case NONE:
                case PAUSED:
                default:
                    stateKey = "control.state.paused";
                    break;
            }
        }
        stateLabel.setText(messages.get(stateKey));
        RuntimeException error = controller.getLastError();
        stateLabel.setToolTipText(error == null ? null : error.toString());
    }
}