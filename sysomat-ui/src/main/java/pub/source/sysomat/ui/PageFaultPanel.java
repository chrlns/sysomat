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
import java.awt.GridLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.filechooser.FileNameExtensionFilter;

import pub.source.sysomat.ui.PageFaultStatsModel.ProcessStats;
import pub.source.sysomat.ui.PageFaultStatsModel.Sample;

/**
 * The live page-fault tab of task T8.3: a process selector, a window
 * spinner, the read-only Java FIFO strategy, the current global and
 * per-process values, the {@link PageFaultChart} and the CSV/PNG export
 * buttons. All logic lives in the headless {@link PageFaultStatsModel};
 * this panel is only wiring and layout. Every visible natural-language
 * text comes from the {@code i18n/messages} bundle via
 * {@link #applyTexts()}; technical units and strategy names may stay as
 * they are.
 *
 * <p>Threading: only {@link #refresh()}, which the machine views call
 * under the controller's read lock, samples the machine ({@link
 * PageFaultStatsModel#refresh()}). Every other entry point — the
 * constructor, {@link #applyTexts()} and the EDT listeners — reads
 * exclusively the already published immutable {@link Sample}s, so the
 * Swing thread never touches the CPU or the process table outside the
 * lock. Configuration changes (process selection, window) become
 * visible with the next locked {@link #refresh()}.</p>
 */
final class PageFaultPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final AppModel app;
    private final PageFaultStatsModel stats;
    private boolean updating;

    private final JLabel processCaption = new JLabel();
    private final JComboBox<String> processCombo = new JComboBox<>();
    private final JLabel windowCaption = new JLabel();
    private final JSpinner windowSpinner = new JSpinner(
            new SpinnerNumberModel(PageFaultStatsModel.DEFAULT_WINDOW_TICKS,
                    1L, PageFaultStatsModel.MAX_WINDOW_TICKS, 100L));
    private final JLabel strategyCaption = new JLabel();
    private final JLabel strategyValue = new JLabel();
    private final JLabel globalLabel = new JLabel();
    private final JLabel processLabel = new JLabel();
    private final JLabel droppedLabel = new JLabel();
    private final PageFaultChart chart = new PageFaultChart();
    private final JButton csvButton = new JButton();
    private final JButton pngButton = new JButton();
    private final List<Integer> comboPids = new ArrayList<>();

    /**
     * @param app   the application model (locale, messages, strategy),
     *        not {@code null}
     * @param stats the live statistics model, not {@code null}
     * @throws IllegalArgumentException if an argument is {@code null}
     */
    PageFaultPanel(AppModel app, PageFaultStatsModel stats) {
        if (app == null || stats == null) {
            throw new IllegalArgumentException("app and stats must not be null");
        }
        this.app = app;
        this.stats = stats;
        setLayout(new BorderLayout(4, 4));
        buildContent();
        chart.applyTheme(app.getTheme());
        applyTexts();
    }

    private void buildContent() {
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        controls.add(processCaption);
        controls.add(processCombo);
        controls.add(windowCaption);
        controls.add(windowSpinner);
        controls.add(strategyCaption);
        controls.add(strategyValue);
        controls.add(csvButton);
        controls.add(pngButton);
        add(controls, BorderLayout.NORTH);

        JPanel values = new JPanel(new GridLayout(3, 1));
        values.setBorder(BorderFactory.createEmptyBorder(0, 6, 4, 6));
        values.add(globalLabel);
        values.add(processLabel);
        values.add(droppedLabel);
        add(values, BorderLayout.SOUTH);

        add(chart, BorderLayout.CENTER);

        processCombo.addActionListener(event -> {
            if (updating) {
                return;
            }
            int index = processCombo.getSelectedIndex();
            if (index >= 0 && index < comboPids.size()) {
                // Configuration only; the next locked refresh()
                // samples the machine again.
                stats.selectProcess(comboPids.get(index));
                updateView();
            }
        });
        windowSpinner.addChangeListener(event -> {
            if (updating) {
                return;
            }
            stats.setWindowTicks(
                    ((Number) windowSpinner.getValue()).longValue());
            updateView();
        });
        csvButton.addActionListener(event -> exportCsv());
        pngButton.addActionListener(event -> exportPng());
    }

    /**
     * Samples the model and re-reads every live value into the view.
     * The machine views call this under the controller's read lock; it
     * is the only method that reads the machine.
     */
    void refresh() {
        stats.refresh();
        updateView();
    }

    /**
     * Re-applies all bundle texts, e.g. after a language change. Reads
     * only the published samples, never the machine.
     */
    void applyTexts() {
        Messages messages = app.getMessages();
        if (chart.getAccessibleContext() != null) {
            chart.getAccessibleContext().setAccessibleName(
                    messages.get("access.pageFaults"));
        }
        processCaption.setText(messages.get("pagefault.process"));
        windowCaption.setText(messages.get("pagefault.window"));
        strategyCaption.setText(messages.get("pagefault.strategy"));
        csvButton.setText(messages.get("pagefault.export.csv"));
        pngButton.setText(messages.get("pagefault.export.png"));
        updateView();
    }

    /** Reapplies the chart palette after an application theme change. */
    void applyTheme() {
        chart.applyTheme(app.getTheme());
    }

    /**
     * Re-reads the published model state into every control. No
     * machine reads: the process combo is built from the latest
     * immutable {@link Sample}.
     */
    private void updateView() {
        updating = true;
        try {
            updateProcessCombo();
            windowSpinner.setValue(stats.getWindowTicks());
            strategyValue.setText(app.getReplacementStrategy().name());
            updateValues();
            chart.setData(stats.getSamples(), stats.getSelectedPid(),
                    app.getMessages());
        } finally {
            updating = false;
        }
    }

    /**
     * Updates the process selector only when its entries or selection change.
     * Rebuilding identical items fires model events and repaints the combo on
     * every 100 ms refresh, which can make tab hovering flicker under FlatLaf.
     */
    private void updateProcessCombo() {
        Messages messages = app.getMessages();
        Sample latest = stats.getLatestSample();
        List<ProcessStats> processes = latest == null
                ? List.of() : latest.getProcesses();
        List<Integer> pids = new ArrayList<>();
        List<String> items = new ArrayList<>();
        pids.add(0);
        items.add(messages.get("pagefault.process.all"));
        for (ProcessStats process : processes) {
            pids.add(process.getPid());
            items.add(messages.get("pagefault.process.item",
                    Integer.toString(process.getPid()),
                    hex(process.getCr3())));
        }
        if (stats.getSelectedPid() != 0 && !pids.contains(stats.getSelectedPid())) {
            // The selected process vanished from the machine.
            stats.selectProcess(0);
        }
        int index = pids.indexOf(stats.getSelectedPid());
        int selectedIndex = index >= 0 ? index : 0;
        if (comboPids.equals(pids) && comboItemsEqual(items)) {
            if (processCombo.getSelectedIndex() != selectedIndex) {
                processCombo.setSelectedIndex(selectedIndex);
            }
            return;
        }
        comboPids.clear();
        comboPids.addAll(pids);
        processCombo.removeAllItems();
        for (String item : items) {
            processCombo.addItem(item);
        }
        if (processCombo.getSelectedIndex() != selectedIndex) {
            processCombo.setSelectedIndex(selectedIndex);
        }
    }

    private boolean comboItemsEqual(List<String> items) {
        if (processCombo.getItemCount() != items.size()) {
            return false;
        }
        for (int index = 0; index < items.size(); index++) {
            if (!items.get(index).equals(processCombo.getItemAt(index))) {
                return false;
            }
        }
        return true;
    }

    private void updateValues() {
        Messages messages = app.getMessages();
        Sample latest = stats.getLatestSample();
        if (latest == null) {
            globalLabel.setText(messages.get("pagefault.noData"));
            processLabel.setText(" ");
        } else {
            globalLabel.setText(messages.get("pagefault.globalRate",
                    formatRate(messages,
                            latest.getGlobalRatePer1000Ticks()),
                    Long.toString(latest.getGlobalFaultsInWindow()),
                    Long.toString(latest.getWindowTicks())));
            ProcessStats process = latest.getProcess(stats.getSelectedPid());
            if (stats.getSelectedPid() == 0) {
                processLabel.setText(messages.get("pagefault.process.globalHint"));
            } else if (process == null) {
                processLabel.setText(messages.get("pagefault.process.none"));
            } else {
                processLabel.setText(messages.get("pagefault.workingSet",
                        Integer.toString(process.getPid()),
                        Integer.toString(process.getWorkingSetSize()),
                        formatRate(messages,
                                process.getRatePer1000Ticks()),
                        Long.toString(process.getFaultsInWindow())));
            }
        }
        droppedLabel.setText(messages.get("pagefault.dropped",
                Long.toString(stats.getDroppedEvents())));
    }

    private void exportCsv() {
        JFileChooser chooser = exportChooser("pagefault.export.csv", "csv");
        if (DialogSupport.showSaveDialog(chooser, this, app.getMessages())
                != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            Path target = PageFaultExport.withExtension(
                    chooser.getSelectedFile().toPath(), "csv");
            PageFaultExport.writeCsv(target, stats.toCsv());
            DialogSupport.showMessageDialog(this, app.getMessages().get(
                    "pagefault.export.success",
                    target.toAbsolutePath().toString()),
                    app.getMessages().get("pagefault.export.success.title"),
                    JOptionPane.INFORMATION_MESSAGE, app.getMessages());
        } catch (IOException failure) {
            showExportFailure(failure);
        }
    }

    private void exportPng() {
        JFileChooser chooser = exportChooser("pagefault.export.png", "png");
        if (DialogSupport.showSaveDialog(chooser, this, app.getMessages())
                != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            int width = Math.max(640, chart.getWidth());
            int height = Math.max(480, chart.getHeight());
            Path target = PageFaultExport.withExtension(
                    chooser.getSelectedFile().toPath(), "png");
            PageFaultExport.writePng(target, chart.render(width, height));
            DialogSupport.showMessageDialog(this, app.getMessages().get(
                    "pagefault.export.success",
                    target.toAbsolutePath().toString()),
                    app.getMessages().get("pagefault.export.success.title"),
                    JOptionPane.INFORMATION_MESSAGE, app.getMessages());
        } catch (IOException failure) {
            showExportFailure(failure);
        }
    }

    private JFileChooser exportChooser(String titleKey, String extension) {
        JFileChooser chooser = new JFileChooser();
        DialogSupport.configureFileChooser(chooser, app.getMessages(),
                JFileChooser.SAVE_DIALOG);
        chooser.setDialogTitle(app.getMessages().get(titleKey));
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setFileFilter(new FileNameExtensionFilter(
                app.getMessages().get(titleKey), extension));
        return chooser;
    }

    private void showExportFailure(IOException failure) {
        DialogSupport.showMessageDialog(this, app.getMessages().get(
                "pagefault.export.failed", failure.getMessage()),
                app.getMessages().get("pagefault.export.failed.title"),
                JOptionPane.ERROR_MESSAGE, app.getMessages());
    }

    private static String formatRate(Messages messages, double rate) {
        return PageFaultChart.formatRate(messages, rate);
    }

    private static String hex(int value) {
        return String.format(Locale.ROOT, "%08X", value);
    }
}
