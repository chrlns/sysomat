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
import java.awt.Dimension;
import java.awt.Font;
import java.util.List;
import java.util.Locale;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.table.AbstractTableModel;

import pub.source.sysomat.ui.SynchronizationModel.BankerSnapshot;
import pub.source.sysomat.ui.SynchronizationModel.ProcessRow;
import pub.source.sysomat.ui.SynchronizationModel.Snapshot;
import pub.source.sysomat.ui.SynchronizationModel.WaitRow;
import pub.source.sysomat.ui.SynchronizationModel.WordRow;

/** Read-only Swing view of the synchronization snapshots. */
final class SynchronizationPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 12);

    private final AppModel app;
    private final SynchronizationModel model;
    private final CrtLabel summary = new CrtLabel();
    private final ProcessTableModel processModel = new ProcessTableModel();
    private final WordTableModel wordModel = new WordTableModel();
    private final JTable processTable = new JTable(processModel);
    private final JTable wordTable = new JTable(wordModel);
    private final JScrollPane processScroll = new JScrollPane(processTable);
    private final JScrollPane wordScroll = new JScrollPane(wordTable);
    private final JTextArea waitArea = new JTextArea(3, 60);
    private final JScrollPane waitScroll = new JScrollPane(waitArea);
    private final JTextArea bankerArea = new JTextArea(8, 60);
    private final JScrollPane bankerScroll = new JScrollPane(bankerArea);
    private final JPanel south = new JPanel(new BorderLayout(4, 4));
    private Snapshot snapshot;

    SynchronizationPanel(AppModel app, SynchronizationModel model) {
        if (app == null || model == null) {
            throw new IllegalArgumentException("app and model must not be null");
        }
        this.app = app;
        this.model = model;
        setLayout(new BorderLayout(4, 4));
        buildContent();
        applyTexts();
        refresh();
        applyTheme();
    }

    private void buildContent() {
        summary.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        add(summary, BorderLayout.NORTH);
        configureTable(processTable);
        configureTable(wordTable);
        processScroll.setBorder(BorderFactory.createEmptyBorder());
        wordScroll.setBorder(BorderFactory.createEmptyBorder());
        JSplitPane tables = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                processScroll, wordScroll);
        tables.setResizeWeight(0.45);
        tables.setContinuousLayout(true);
        tables.setBorder(BorderFactory.createEmptyBorder());
        add(tables, BorderLayout.CENTER);

        waitArea.setEditable(false);
        waitArea.setLineWrap(true);
        waitArea.setWrapStyleWord(true);
        waitArea.setFont(MONO);
        waitArea.setMargin(new java.awt.Insets(4, 6, 4, 6));
        waitScroll.setBorder(BorderFactory.createEmptyBorder());
        south.add(waitScroll, BorderLayout.NORTH);
        bankerArea.setEditable(false);
        bankerArea.setLineWrap(false);
        bankerArea.setFont(MONO);
        bankerArea.setMargin(new java.awt.Insets(4, 6, 4, 6));
        bankerScroll.setBorder(BorderFactory.createEmptyBorder());
        south.add(bankerScroll, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);
    }

    private static void configureTable(JTable table) {
        table.setFont(MONO);
        table.setFillsViewportHeight(true);
        table.setRowSelectionAllowed(false);
        table.setColumnSelectionAllowed(false);
    }

    void refresh() {
        snapshot = model.refresh();
        processModel.setRows(snapshot.getProcesses());
        wordModel.setRows(snapshot.getWords());
        updateText();
    }

    void applyTexts() {
        if (processTable.getAccessibleContext() != null) {
            processTable.getAccessibleContext().setAccessibleName(
                    app.getMessages().get("access.synchronization"));
        }
        if (wordTable.getAccessibleContext() != null) {
            wordTable.getAccessibleContext().setAccessibleName(
                    app.getMessages().get("access.synchronization"));
        }
        processModel.setMessages(app.getMessages());
        wordModel.setMessages(app.getMessages());
        processTable.getTableHeader().repaint();
        wordTable.getTableHeader().repaint();
        updateText();
    }

    void applyTheme() {
        Theme theme = app.getTheme();
        summary.applyTheme(theme);
        CrtLabel.applyTo(processTable, theme);
        CrtLabel.applyTo(processScroll, theme);
        CrtLabel.applyTo(wordTable, theme);
        CrtLabel.applyTo(wordScroll, theme);
        CrtLabel.applyTo(waitArea, theme);
        CrtLabel.applyTo(waitScroll, theme);
        CrtLabel.applyTo(bankerArea, theme);
        CrtLabel.applyTo(bankerScroll, theme);
    }

    private void updateText() {
        if (snapshot == null) {
            return;
        }
        Messages messages = app.getMessages();
        summary.setText(messages.get("sync.summary",
                snapshot.getLogicalTime(), cpuState(snapshot),
                snapshot.getProcesses().size(), sharedText()));
        setTextIfChanged(waitArea, waitText());
        BankerSnapshot banker = snapshot.getBanker();
        bankerScroll.setVisible(banker != null);
        if (banker != null) {
            setTextIfChanged(bankerArea, bankerText(banker));
        }
        int height = banker == null ? 74 : 224;
        if (south.getPreferredSize().height != height) {
            south.setPreferredSize(new Dimension(400, height));
            south.revalidate();
        }
    }

    private String cpuState(Snapshot snapshot) {
        return app.getMessages().get("overview.state."
                + snapshot.getCpuState().name().toLowerCase(Locale.ROOT));
    }

    private String sharedText() {
        Messages messages = app.getMessages();
        if (snapshot.getSharedFrame() < 0) {
            return messages.get("sync.shared.none");
        }
        if (!snapshot.isMetadataPresent()) {
            return messages.get("sync.shared.unlabelled",
                    hex(snapshot.getSharedFrame()));
        }
        return messages.get("sync.shared.frame",
                hex(snapshot.getSharedFrame()), snapshot.getSharedSize());
    }

    private String waitText() {
        Messages messages = app.getMessages();
        List<WaitRow> waits = snapshot.getWaits();
        if (waits.isEmpty()) {
            return messages.get("sync.wait.none");
        }
        StringBuilder edges = new StringBuilder();
        for (WaitRow wait : waits) {
            if (wait.getTargetPid() == 0) {
                continue;
            }
            if (edges.length() > 0) {
                edges.append(", ");
            }
            edges.append(wait.getPid()).append(" -> ")
                    .append(wait.getTargetPid());
        }
        if (edges.length() == 0) {
            return messages.get("sync.wait.noEdges");
        }
        StringBuilder text = new StringBuilder(
                messages.get("sync.wait.edges", edges.toString()));
        if (snapshot.getWaitCycle().isEmpty()) {
            text.append('\n').append(messages.get("sync.wait.noCycle"));
        } else {
            text.append('\n').append(messages.get("sync.wait.cycle",
                    cycleText(snapshot.getWaitCycle())));
        }
        return text.toString();
    }

    private static String cycleText(List<Integer> cycle) {
        StringBuilder text = new StringBuilder();
        for (Integer pid : cycle) {
            if (text.length() > 0) {
                text.append(" -> ");
            }
            text.append(pid);
        }
        if (!cycle.isEmpty()) {
            text.append(" -> ").append(cycle.get(0));
        }
        return text.toString();
    }

    private String bankerText(BankerSnapshot banker) {
        Messages messages = app.getMessages();
        StringBuilder text = new StringBuilder();
        text.append(messages.get("sync.banker.title")).append(": ")
                .append(messages.get(banker.getSafeResult() == 1
                        ? "sync.banker.safe" : "sync.banker.unsafe"))
                .append('\n');
        text.append(messages.get("sync.banker.available",
                banker.getAvailable())).append("    ")
                .append(messages.get("sync.banker.work", banker.getWork()))
                .append('\n');
        text.append(messages.get("sync.banker.header")).append('\n');
        for (int process = 0; process < banker.getProcessCount(); process++) {
            text.append(messages.get("sync.banker.row", process,
                    banker.getMaximum().get(process),
                    banker.getAllocation().get(process),
                    banker.getNeed().get(process),
                    banker.getFinish().get(process))).append('\n');
        }
        text.append(messages.get("sync.banker.sequence",
                safeSequence(banker)));
        return text.toString();
    }

    private String safeSequence(BankerSnapshot banker) {
        if (banker.getSafe().isEmpty()) {
            return app.getMessages().get("sync.none");
        }
        StringBuilder text = new StringBuilder();
        for (Integer process : banker.getSafe()) {
            if (text.length() > 0) {
                text.append(" -> ");
            }
            text.append('P').append(process);
        }
        return text.toString();
    }

    private static void setTextIfChanged(JTextArea area, String text) {
        if (!area.getText().equals(text)) {
            area.setText(text);
            area.setCaretPosition(0);
        }
    }

    private static String hex(int value) {
        return String.format(Locale.ROOT, "%08X", value);
    }

    private static final class ProcessTableModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private List<ProcessRow> rows = List.of();
        private Messages messages;

        private void setRows(List<ProcessRow> rows) {
            this.rows = List.copyOf(rows);
            fireTableDataChanged();
        }

        private void setMessages(Messages messages) {
            this.messages = messages;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 6;
        }

        @Override
        public String getColumnName(int column) {
            String[] keys = {"sync.column.pid", "sync.column.state",
                    "sync.column.eip", "sync.column.waitFor",
                    "sync.column.exit", "sync.column.fault"};
            return messages == null ? "" : messages.get(keys[column]);
        }

        @Override
        public Object getValueAt(int row, int column) {
            ProcessRow process = rows.get(row);
            return switch (column) {
                case 0 -> process.getPid();
                case 1 -> messages.get("memory.process.state."
                        + process.getState().name().toLowerCase(Locale.ROOT));
                case 2 -> hex(process.getEip());
                case 3 -> process.getWaitFor() == 0
                        ? messages.get("sync.none") : process.getWaitFor();
                case 4 -> process.getExitCode();
                case 5 -> process.getFaultVector();
                default -> throw new IllegalArgumentException("column " + column);
            };
        }
    }

    private static final class WordTableModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private List<WordRow> rows = List.of();
        private Messages messages;

        private void setRows(List<WordRow> rows) {
            this.rows = List.copyOf(rows);
            fireTableDataChanged();
        }

        private void setMessages(Messages messages) {
            this.messages = messages;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 4;
        }

        @Override
        public String getColumnName(int column) {
            String[] keys = {"sync.column.address", "sync.column.symbol",
                    "sync.column.hex", "sync.column.decimal"};
            return messages == null ? "" : messages.get(keys[column]);
        }

        @Override
        public Object getValueAt(int row, int column) {
            WordRow word = rows.get(row);
            return switch (column) {
                case 0 -> hex(word.getAddress());
                case 1 -> word.getSymbol();
                case 2 -> hex(word.getValue());
                case 3 -> word.getValue();
                default -> throw new IllegalArgumentException("column " + column);
            };
        }
    }
}
