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

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JSpinner;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;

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
        assertEquals(1, combos.size(),
                "only the process selector remains; FIFO is read-only");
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
        assertTrue(labels.stream().map(JLabel::getText).anyMatch(
                ReplacementStrategy.FIFO.name()::equals),
                "the fixed Java FIFO strategy is visible");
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
    void ratesFollowTheRuntimeInterfaceLocale() {
        Loader loader = TestMachines.sampleLoader();
        int cr3 = loader.getKernel().getRunning().getContext().getCr3();
        PageFaultStatsModel stats = new PageFaultStatsModel(loader);
        stats.onPageAccess(cr3, 4, 50);
        stats.onPageFault(cr3, 4, 50);
        loader.getCpu().setLogicalTime(100);
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        PageFaultPanel panel = new PageFaultPanel(app, stats);
        panel.refresh();

        assertEquals(10.0,
                stats.getLatestSample().getGlobalRatePer1000Ticks());
        String germanGlobal = app.getMessages().get("pagefault.globalRate",
                "10,0", "1", "1000");
        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText).anyMatch(germanGlobal::equals));

        app.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        String englishGlobal = app.getMessages().get("pagefault.globalRate",
                "10.0", "1", "1000");
        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText).anyMatch(englishGlobal::equals));
    }

    @Test
    void unchangedRefreshDoesNotRebuildProcessCombo() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
        PageFaultPanel panel = new PageFaultPanel(app,
                new PageFaultStatsModel(loader));
        panel.refresh();
        JComboBox<?> processes = SwingTestSupport.find(panel, JComboBox.class)
                .get(0);
        AtomicInteger modelChanges = new AtomicInteger();
        processes.getModel().addListDataListener(new ListDataListener() {
            @Override
            public void intervalAdded(ListDataEvent event) {
                modelChanges.incrementAndGet();
            }

            @Override
            public void intervalRemoved(ListDataEvent event) {
                modelChanges.incrementAndGet();
            }

            @Override
            public void contentsChanged(ListDataEvent event) {
                modelChanges.incrementAndGet();
            }
        });

        panel.refresh();
        panel.refresh();

        assertEquals(0, modelChanges.get(),
                "an unchanged process list must not fire combo-model events");
    }

    @Test
    void fifoLabelAndExportControlsSurviveLocaleChanges() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
        PageFaultPanel panel = new PageFaultPanel(app,
                new PageFaultStatsModel(loader));

        app.setLocale(Locale.GERMAN);
        panel.applyTexts();

        List<JLabel> labels = SwingTestSupport.find(panel, JLabel.class);
        assertTrue(labels.stream().map(JLabel::getText).anyMatch(
                ReplacementStrategy.FIFO.name()::equals));
        assertTrue(labels.stream().map(JLabel::getText).anyMatch(
                app.getMessages().get("pagefault.strategy")::equals));
        List<JButton> buttons = SwingTestSupport.find(panel, JButton.class);
        String csvText = app.getMessages().get("pagefault.export.csv");
        String pngText = app.getMessages().get("pagefault.export.png");
        assertTrue(buttons.stream().map(JButton::getText)
                .anyMatch(csvText::equals));
        assertTrue(buttons.stream().map(JButton::getText)
                .anyMatch(pngText::equals));
        assertEquals(1, SwingTestSupport.find(panel, JComboBox.class).size());
    }

    @Test
    void themeChangeRecolorsTheChart() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
        PageFaultPanel panel = new PageFaultPanel(app,
                new PageFaultStatsModel(loader));
        PageFaultChart chart = SwingTestSupport.find(panel,
                PageFaultChart.class).get(0);

        app.setTheme(Theme.PHOSPHOR);
        panel.applyTheme();

        assertEquals(RetroPalette.PHOSPHOR.panel(), chart.getBackground());
        assertEquals(RetroPalette.PHOSPHOR.ink(), chart.getForeground());
    }
}
