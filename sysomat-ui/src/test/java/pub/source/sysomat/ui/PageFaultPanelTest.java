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

import java.util.List;
import java.util.Locale;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JSpinner;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Loader;

/** Headless Swing wiring tests for the live-only {@link PageFaultPanel}. */
class PageFaultPanelTest {

    @Test
    void germanControlsShowLiveValuesWithoutAModeSelector() {
        Loader loader = TestMachines.sampleLoader();
        int pid = loader.getKernel().getRunning().getPid();
        int cr3 = loader.getKernel().getRunning().getContext().getCr3();
        PageFaultStatsModel stats = new PageFaultStatsModel(loader);
        stats.onPageAccess(cr3, 4, 50);
        stats.onPageFault(cr3, 4, 50);
        loader.getCpu().setLogicalTime(100);
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        PageFaultPanel panel = new PageFaultPanel(app, stats);
        panel.refresh();
        Messages messages = app.getMessages();

        List<JComboBox> combos = SwingTestSupport.find(panel, JComboBox.class);
        assertEquals(2, combos.size(),
                "only process and strategy selectors exist; no offline mode");
        JComboBox<?> processes = combos.get(0);
        assertEquals(2, processes.getItemCount());
        assertEquals(messages.get("pagefault.process.all"),
                processes.getItemAt(0));
        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText).anyMatch(
                        messages.get("pagefault.process.globalHint")::equals),
                "the global selection explains how to show a working set");
        processes.setSelectedIndex(1);
        assertEquals(pid, stats.getSelectedPid());

        JSpinner window = SwingTestSupport.find(panel, JSpinner.class).get(0);
        assertEquals(1000L, ((Number) window.getValue()).longValue());
        window.setValue(30L);
        assertEquals(30, stats.getWindowTicks());
        panel.refresh();
        assertEquals(30, stats.getLatestSample().getWindowTicks());

        List<JLabel> labels = SwingTestSupport.find(panel, JLabel.class);
        assertTrue(labels.stream().map(JLabel::getText).anyMatch(
                text -> text != null && text.contains("Working Set")
                        && text.contains(Integer.toString(pid))),
                "the selected process working set is visible");
        assertTrue(labels.stream().map(JLabel::getText).anyMatch(
                text -> messages.get("pagefault.window").equals(text)));
        assertFalse(combos.get(1).isEnabled(),
                "strategy selection is read-only without an action handler");
        assertEquals(1, SwingTestSupport.find(panel, PageFaultChart.class)
                .size());
        List<JButton> buttons = SwingTestSupport.find(panel, JButton.class);
        assertTrue(buttons.stream().map(JButton::getText).anyMatch(
                messages.get("pagefault.export.csv")::equals),
                "CSV export button");
        assertTrue(buttons.stream().map(JButton::getText).anyMatch(
                messages.get("pagefault.export.png")::equals),
                "PNG export button");
    }

    @Test
    void strategySelectorUsesTheLockedMemoryLabAction() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
        PageFaultPanel panel = new PageFaultPanel(app,
                new PageFaultStatsModel(loader));
        RecordingHandler handler = new RecordingHandler();
        panel.setActionHandler(handler);

        JComboBox<?> strategy = SwingTestSupport.find(panel, JComboBox.class)
                .get(1);
        assertTrue(strategy.isEnabled());
        strategy.setSelectedItem(ReplacementStrategy.LRU);
        assertEquals(ReplacementStrategy.LRU, handler.strategy);

        app.setLocale(Locale.GERMAN);
        panel.applyTexts();
        List<JButton> buttons = SwingTestSupport.find(panel, JButton.class);
        String csvText = app.getMessages().get("pagefault.export.csv");
        String pngText = app.getMessages().get("pagefault.export.png");
        assertTrue(buttons.stream().map(JButton::getText)
                .anyMatch(csvText::equals));
        assertTrue(buttons.stream().map(JButton::getText)
                .anyMatch(pngText::equals));

        panel.setActionHandler(null);
        assertFalse(strategy.isEnabled());
    }

    private static final class RecordingHandler
            implements MemoryLabPanel.ActionHandler {
        private ReplacementStrategy strategy;

        @Override
        public void setEntryBit(int physicalAddress, int mask, boolean set) {
            // Not needed in this wiring test.
        }

        @Override
        public void flushTlb() {
            // Not needed in this wiring test.
        }

        @Override
        public void setReplacementStrategy(ReplacementStrategy selected) {
            strategy = selected;
        }

        @Override
        public void configureFramePool(int frameCount,
                ReplacementStrategy selected) {
            // Not needed in this wiring test.
        }
    }
}
