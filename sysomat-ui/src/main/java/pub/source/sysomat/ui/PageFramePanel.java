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

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ScrollPaneConstants;
import javax.swing.table.AbstractTableModel;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.ui.PageFrameMapModel.FrameRow;
import pub.source.sysomat.ui.PageFrameMapModel.FrameState;
import pub.source.sysomat.ui.PageFrameMapModel.MappingRow;
import pub.source.sysomat.ui.PageFrameMapModel.Snapshot;
import pub.source.sysomat.ui.PageFrameMapModel.SwappedPageRow;
import pub.source.sysomat.ui.PageFrameMapModel.Transition;

/** Swing view of the supplementary physical-page-frame map (issue #43). */
final class PageFramePanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 11);

    private final AppModel app;
    private final PageFrameMapModel model;
    private Snapshot snapshot;
    private int selectedFrame = -1;
    private final Map<Integer, Transition.Kind> latestFrameTransitions =
            new HashMap<>();

    private final JLabel summary = new JLabel();
    private final JLabel transitionLabel = new JLabel();
    private final JLabel loadedLegend = legendLabel();
    private final JLabel freeLegend = legendLabel();
    private final JLabel reservedLegend = legendLabel();
    private final JLabel swappedLegend = legendLabel();
    private final JTextArea selectedDetail = new JTextArea(3, 40);
    private final JLabel swappedCaption = new JLabel();
    private final SwappedTableModel swappedModel = new SwappedTableModel();
    private final JTable swappedTable = new JTable(swappedModel);
    private final FrameGrid grid = new FrameGrid();

    PageFramePanel(AppModel app, PageFrameMapModel model) {
        if (app == null || model == null) {
            throw new IllegalArgumentException("app and model must not be null");
        }
        this.app = app;
        this.model = model;
        setLayout(new BorderLayout(4, 4));
        buildContent();
        applyTexts();
        refresh();
    }

    private static JLabel legendLabel() {
        JLabel label = new JLabel();
        label.setOpaque(true);
        label.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        return label;
    }

    private void buildContent() {
        JPanel north = new JPanel(new GridLayout(3, 1));
        north.add(summary);
        JPanel legend = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        legend.add(loadedLegend);
        legend.add(freeLegend);
        legend.add(reservedLegend);
        legend.add(swappedLegend);
        north.add(legend);
        north.add(transitionLabel);
        add(north, BorderLayout.NORTH);

        grid.setFont(MONO);
        grid.setToolTipText("");
        grid.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getButton() == MouseEvent.BUTTON1) {
                    selectFrame(grid.frameAt(event.getPoint()));
                }
            }
        });
        JScrollPane gridScroll = new JScrollPane(grid,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        gridScroll.setBorder(BorderFactory.createEmptyBorder());

        selectedDetail.setEditable(false);
        selectedDetail.setLineWrap(true);
        selectedDetail.setWrapStyleWord(true);
        selectedDetail.setFont(MONO);
        selectedDetail.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        swappedTable.setFont(MONO);
        swappedTable.setFillsViewportHeight(true);
        JPanel swapped = new JPanel(new BorderLayout());
        swappedCaption.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        swapped.add(swappedCaption, BorderLayout.NORTH);
        swapped.add(new JScrollPane(swappedTable), BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(selectedDetail, BorderLayout.NORTH);
        south.add(swapped, BorderLayout.CENTER);
        south.setPreferredSize(new Dimension(400, 190));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                gridScroll, south);
        split.setResizeWeight(0.78);
        split.setContinuousLayout(true);
        add(split, BorderLayout.CENTER);
    }

    /** Captures a fresh model snapshot under the caller's read lock. */
    void refresh() {
        Snapshot previous = snapshot;
        int previousSelectedFrame = selectedFrame;
        model.refresh();
        Snapshot updated = model.getSnapshot();
        snapshot = updated;
        if (selectedFrame >= snapshot.getFrameCount()) {
            selectedFrame = -1;
        }
        boolean gridChanged = previous == null
                || previousSelectedFrame != selectedFrame
                || !previous.getFrames().equals(updated.getFrames())
                || !previous.getLatestTransitions().equals(
                        updated.getLatestTransitions());
        latestFrameTransitions.clear();
        for (Transition transition : snapshot.getLatestTransitions()) {
            latestFrameTransitions.put(transition.getFrameAddress(),
                    transition.getKind());
        }
        swappedModel.setRows(snapshot.getSwappedPages());
        grid.refreshGeometry();
        updateSummary();
        updateTransition();
        updateSelectedDetail();
        if (gridChanged) {
            grid.repaint();
        }
    }

    /** Re-reads all visible texts without reading the machine. */
    void applyTexts() {
        Messages messages = app.getMessages();
        loadedLegend.setText(messages.get("memory.frames.state.loaded"));
        freeLegend.setText(messages.get("memory.frames.state.free"));
        reservedLegend.setText(messages.get("memory.frames.state.reserved"));
        swappedLegend.setText(messages.get("memory.frames.state.swapped"));
        swappedCaption.setText(messages.get("memory.frames.swappedCaption"));
        swappedModel.setMessages(messages);
        applyColors();
        if (snapshot != null) {
            updateSummary();
            updateTransition();
            updateSelectedDetail();
        }
        grid.repaint();
    }

    /** Reapplies state colours after a theme change. */
    void applyTheme() {
        applyColors();
        grid.repaint();
    }

    private void applyColors() {
        styleLegend(loadedLegend, colorFor(FrameState.LOADED));
        styleLegend(freeLegend, colorFor(FrameState.FREE));
        styleLegend(reservedLegend, colorFor(FrameState.RESERVED));
        styleLegend(swappedLegend, colorForSwapped());
        Color swapped = colorForSwapped();
        swappedTable.setBackground(swapped);
        swappedTable.setForeground(contrastingText(swapped));
        swappedTable.repaint();
    }

    private void styleLegend(JLabel label, Color color) {
        label.setBackground(color);
        label.setForeground(contrastingText(color));
    }

    private static void setTextIfChanged(JLabel label, String text) {
        if (!text.equals(label.getText())) {
            label.setText(text);
        }
    }

    private static void setTextIfChanged(JTextArea textArea, String text) {
        if (!text.equals(textArea.getText())) {
            textArea.setText(text);
        }
    }

    private void updateSummary() {
        Messages messages = app.getMessages();
        setTextIfChanged(summary, messages.get("memory.frames.summary",
                snapshot.getFrameCount(), snapshot.getLoadedFrames(),
                snapshot.getFreeFrames(), snapshot.getReservedFrames(),
                snapshot.getSwappedPages().size(), snapshot.getLogicalTime()));
    }

    private void updateTransition() {
        Messages messages = app.getMessages();
        List<Transition> recent = snapshot.getRecentTransitions();
        if (recent.isEmpty()) {
            setTextIfChanged(transitionLabel,
                    messages.get("memory.frames.transition.none"));
            return;
        }
        StringBuilder lastTransfers = new StringBuilder();
        int first = Math.max(0, recent.size() - 3);
        for (int index = first; index < recent.size(); index++) {
            if (lastTransfers.length() > 0) {
                lastTransfers.append(" | ");
            }
            lastTransfers.append(transitionText(recent.get(index)));
        }
        setTextIfChanged(transitionLabel, messages.get(
                "memory.frames.transition.last", lastTransfers.toString(),
                snapshot.getLatestTransitions().size()));
    }

    private String transitionText(Transition transition) {
        Messages messages = app.getMessages();
        return messages.get("memory.frames.transition.value",
                messages.get(transition.getKind() == Transition.Kind.PAGE_IN
                        ? "memory.frames.transition.in"
                        : "memory.frames.transition.out"),
                ownerText(transition.getPid(), transition.getCr3(), false),
                hex(transition.getVirtualAddress()),
                hex(transition.getFrameAddress()),
                transition.getSwapSlot(), transition.getLogicalTime());
    }

    private void selectFrame(int frame) {
        selectedFrame = frame;
        updateSelectedDetail();
        grid.repaint();
    }

    private void updateSelectedDetail() {
        if (snapshot == null || selectedFrame < 0
                || selectedFrame >= snapshot.getFrames().size()) {
            setTextIfChanged(selectedDetail, app.getMessages().get(
                    "memory.frames.selected.none"));
            return;
        }
        FrameRow frame = snapshot.getFrames().get(selectedFrame);
        Messages messages = app.getMessages();
        StringBuilder text = new StringBuilder(messages.get(
                "memory.frames.selected", frame.getIndex(),
                hex(frame.getAddress()), stateText(frame.getState()),
                messages.get(frame.isPoolFrame()
                        ? "memory.frames.pool.yes" : "memory.frames.pool.no")));
        if (frame.isDirectMapMapped()) {
            text.append('\n').append(messages.get("memory.frames.directMap",
                    hex(Loader.KERNEL_MAP_VA + frame.getAddress())));
        }
        if (frame.getMappings().isEmpty()) {
            text.append('\n').append(messages.get("memory.frames.noMappings"));
        } else {
            for (MappingRow mapping : frame.getMappings()) {
                text.append('\n').append(messages.get("memory.frames.mapping",
                        ownerText(mapping.getPid(), mapping.getCr3(),
                                mapping.isShared()),
                        hex(mapping.getVirtualAddress()),
                        hex(mapping.getCr3())));
            }
        }
        setTextIfChanged(selectedDetail, text.toString());
        selectedDetail.setCaretPosition(0);
    }

    private String stateText(FrameState state) {
        return app.getMessages().get("memory.frames.state."
                + state.name().toLowerCase(Locale.ROOT));
    }

    private String ownerText(int pid, int cr3, boolean shared) {
        return shared || pid == 0
                ? app.getMessages().get("memory.frames.owner.shared", hex(cr3))
                : app.getMessages().get("memory.frames.owner.pid", pid, hex(cr3));
    }

    private String tooltipFor(FrameRow frame) {
        Messages messages = app.getMessages();
        StringBuilder text = new StringBuilder("<html><b>")
                .append(messages.get("memory.frames.tooltip.title",
                        frame.getIndex(), hex(frame.getAddress())))
                .append("</b><br>")
                .append(stateText(frame.getState()))
                .append("<br>")
                .append(messages.get(frame.isPoolFrame()
                        ? "memory.frames.pool.yes" : "memory.frames.pool.no"));
        if (frame.isDirectMapMapped()) {
            text.append("<br>").append(messages.get("memory.frames.directMap",
                    hex(Loader.KERNEL_MAP_VA + frame.getAddress())));
        }
        int limit = Math.min(8, frame.getMappings().size());
        for (int index = 0; index < limit; index++) {
            MappingRow mapping = frame.getMappings().get(index);
            text.append("<br>").append(messages.get("memory.frames.mapping",
                    ownerText(mapping.getPid(), mapping.getCr3(),
                            mapping.isShared()),
                    hex(mapping.getVirtualAddress()), hex(mapping.getCr3())));
        }
        if (frame.getMappings().size() > limit) {
            text.append("<br>").append(messages.get("memory.frames.tooltip.more",
                    frame.getMappings().size() - limit));
        }
        Transition.Kind kind = latestFrameTransitions.get(frame.getAddress());
        if (kind != null) {
            text.append("<br>").append(messages.get(
                    kind == Transition.Kind.PAGE_IN
                            ? "memory.frames.transition.in"
                            : "memory.frames.transition.out"));
        }
        return text.append("</html>").toString();
    }

    private boolean darkColors() {
        return app.getTheme() == Theme.PHOSPHOR;
    }

    private Color colorFor(FrameState state) {
        boolean dark = darkColors();
        switch (state) {
            case LOADED:
                return dark ? new Color(0x25, 0x70, 0x50)
                        : new Color(0xA8, 0xD5, 0xBA);
            case FREE:
                return dark ? new Color(0x30, 0x38, 0x40)
                        : new Color(0xE8, 0xE8, 0xE8);
            case RESERVED:
                return dark ? new Color(0x80, 0x60, 0x20)
                        : new Color(0xE8, 0xCF, 0x98);
            default:
                throw new IllegalArgumentException("unknown state " + state);
        }
    }

    private Color colorForSwapped() {
        return darkColors() ? new Color(0x80, 0x40, 0x80)
                : new Color(0xD8, 0xB0, 0xD8);
    }

    private Color contrastingText(Color background) {
        int luminance = (background.getRed() * 299
                + background.getGreen() * 587 + background.getBlue() * 114)
                / 1000;
        return luminance < 128 ? Color.WHITE : Color.BLACK;
    }

    private static String hex(int value) {
        return String.format(Locale.ROOT, "%08X", value);
    }

    /** Paints only the visible part of the frame rectangle grid. */
    private final class FrameGrid extends JComponent {
        private static final long serialVersionUID = 1L;
        private static final int COLUMNS = 16;
        private static final int CELL_WIDTH = 30;
        private static final int CELL_HEIGHT = 18;
        private static final int GAP = 2;
        private static final Font INDEX_FONT =
                new Font(Font.MONOSPACED, Font.PLAIN, 8);

        private FrameGrid() {
            setOpaque(true);
        }

        private void refreshGeometry() {
            int rows = snapshot == null ? 0
                    : (snapshot.getFrameCount() + COLUMNS - 1) / COLUMNS;
            Dimension preferred = new Dimension(COLUMNS * (CELL_WIDTH + GAP),
                    Math.max(1, rows * (CELL_HEIGHT + GAP)));
            if (!preferred.equals(getPreferredSize())) {
                setPreferredSize(preferred);
                revalidate();
            }
        }

        private int frameAt(Point point) {
            if (snapshot == null || point == null
                    || point.x < 0 || point.y < 0) {
                return -1;
            }
            int column = point.x / (CELL_WIDTH + GAP);
            int row = point.y / (CELL_HEIGHT + GAP);
            if (column < 0 || column >= COLUMNS || row < 0
                    || point.x % (CELL_WIDTH + GAP) >= CELL_WIDTH
                    || point.y % (CELL_HEIGHT + GAP) >= CELL_HEIGHT) {
                return -1;
            }
            int index = row * COLUMNS + column;
            return index >= 0 && index < snapshot.getFrameCount() ? index : -1;
        }

        @Override
        public String getToolTipText(MouseEvent event) {
            int index = frameAt(event.getPoint());
            return index < 0 ? null
                    : tooltipFor(snapshot.getFrames().get(index));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (snapshot == null) {
                return;
            }
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setFont(INDEX_FONT);
                Rectangle clip = g2.getClipBounds();
                if (clip == null) {
                    clip = new Rectangle(0, 0, getWidth(), getHeight());
                }
                int firstRow = Math.max(0,
                        clip.y / (CELL_HEIGHT + GAP) - 1);
                int lastRow = Math.min((snapshot.getFrameCount() + COLUMNS - 1)
                        / COLUMNS - 1,
                        (clip.y + clip.height) / (CELL_HEIGHT + GAP) + 1);
                for (int row = firstRow; row <= lastRow; row++) {
                    for (int column = 0; column < COLUMNS; column++) {
                        int index = row * COLUMNS + column;
                        if (index >= snapshot.getFrameCount()) {
                            continue;
                        }
                        paintFrame(g2, snapshot.getFrames().get(index),
                                column * (CELL_WIDTH + GAP),
                                row * (CELL_HEIGHT + GAP));
                    }
                }
            } finally {
                g2.dispose();
            }
        }

        private void paintFrame(Graphics2D g2, FrameRow frame, int x, int y) {
            Color fill = colorFor(frame.getState());
            g2.setColor(fill);
            g2.fillRect(x, y, CELL_WIDTH, CELL_HEIGHT);
            g2.setColor(contrastingText(fill));
            String index = Integer.toString(frame.getIndex());
            g2.drawString(index, x + 2, y + CELL_HEIGHT - 4);
            if (frame.getIndex() == selectedFrame) {
                g2.setColor(darkColors() ? Color.WHITE : Color.BLACK);
                g2.setStroke(new BasicStroke(2f));
                g2.drawRect(x, y, CELL_WIDTH - 1, CELL_HEIGHT - 1);
            } else {
                g2.setColor(darkColors() ? new Color(0x70, 0x70, 0x70)
                        : new Color(0xA0, 0xA0, 0xA0));
                g2.setStroke(new BasicStroke(1f));
                g2.drawRect(x, y, CELL_WIDTH - 1, CELL_HEIGHT - 1);
            }
            Transition.Kind transition = latestFrameTransitions.get(
                    frame.getAddress());
            if (transition != null) {
                g2.setColor(transition == Transition.Kind.PAGE_IN
                        ? new Color(0x20, 0x70, 0xF0)
                        : new Color(0xD0, 0x40, 0x30));
                g2.setStroke(new BasicStroke(2f));
                g2.drawRect(x + 1, y + 1, CELL_WIDTH - 3, CELL_HEIGHT - 3);
            }
        }
    }

    /** Localized table of pages currently residing in swap slots. */
    private static final class SwappedTableModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private static final String[] HEADER_KEYS = {
                "memory.frames.column.pid", "memory.frames.column.va",
                "memory.frames.column.slot", "memory.frames.column.cr3"};
        private String[] headers = new String[HEADER_KEYS.length];
        private List<SwappedPageRow> rows = List.of();
        private Messages messages;

        private void setMessages(Messages newMessages) {
            messages = newMessages;
            for (int index = 0; index < headers.length; index++) {
                headers[index] = messages.get(HEADER_KEYS[index]);
            }
            fireTableStructureChanged();
        }

        private void setRows(List<SwappedPageRow> updated) {
            if (rows.equals(updated)) {
                return;
            }
            rows = List.copyOf(updated);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return headers.length;
        }

        @Override
        public String getColumnName(int column) {
            return headers[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            SwappedPageRow entry = rows.get(row);
            switch (column) {
                case 0:
                    return entry.isShared() ? messages.get(
                            "memory.frames.owner.sharedShort")
                            : Integer.toString(entry.getPid());
                case 1:
                    return hex(entry.getVirtualAddress());
                case 2:
                    return entry.getSwapSlot();
                case 3:
                    return hex(entry.getCr3());
                default:
                    throw new IllegalArgumentException("column " + column);
            }
        }
    }
}
