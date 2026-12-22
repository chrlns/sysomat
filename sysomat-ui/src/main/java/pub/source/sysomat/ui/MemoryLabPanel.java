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
import java.awt.GridLayout;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.ScrollPaneConstants;
import javax.swing.SpinnerNumberModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.table.AbstractTableModel;

import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.machine.mmu.Mmu;

/** Thin Swing view of {@link MemoryLabModel} (tasks T8.1 and T8.2). */
final class MemoryLabPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 12);
    private static final int[] BIT_MASKS = {
            Mmu.ENTRY_PRESENT, Mmu.ENTRY_RW, Mmu.ENTRY_US,
            Mmu.ENTRY_ACCESSED, Mmu.ENTRY_DIRTY, Mmu.ENTRY_SWAPPED};
    private static final String[] BIT_NAMES = {"P", "R/W", "U/S", "A", "D", "SW"};

    /** Machine mutations, executed by the controller under its write lock. */
    interface ActionHandler {
        /** Changes one page-table entry bit. */
        void setEntryBit(int physicalAddress, int mask, boolean set);

        /** Drops all TLB entries. */
        void flushTlb();

        /** Selects the Java replacement strategy. */
        void setReplacementStrategy(ReplacementStrategy strategy);

        /** Rebuilds the machine with a new frame-pool capacity. */
        void configureFramePool(int frameCount, ReplacementStrategy strategy);
    }

    private final AppModel app;
    private MemoryLabModel model;
    private MemoryLabModel.Snapshot snapshot;
    private ActionHandler actionHandler;
    private String selectedId = MemoryLabModel.ROOT_ID;
    private boolean updating;
    private long refreshCount;
    private int lastConfiguredFrames = -1;

    private final JLabel processCaption = new JLabel();
    private final JComboBox<String> processCombo = new JComboBox<>();
    private final JLabel processDetail = new JLabel();
    private final JButton flushButton = new JButton();
    private final JLabel strategyCaption = new JLabel();
    private final JComboBox<ReplacementStrategy> strategyCombo =
            new JComboBox<>(ReplacementStrategy.values());
    private final JLabel framesCaption = new JLabel();
    private final JSpinner framesSpinner = new JSpinner(
            new SpinnerNumberModel(4, 1, 65536, 1));
    private final JButton applyFramesButton = new JButton();
    private final JLabel pageFaultStats = new JLabel();
    private final JTree pageTree = new JTree();
    private final JLabel entryDetail = new JLabel();
    private final JLabel bitsCaption = new JLabel();
    private final JLabel tlbStats = new JLabel();
    private final JCheckBox[] bitBoxes = new JCheckBox[BIT_MASKS.length];
    private final TlbTableModel tlbModel = new TlbTableModel();
    private final JTable tlbTable = new JTable(tlbModel);
    private final PageFrameMapModel frameMap;
    private PageFramePanel framePanel;
    private JTabbedPane rightTabs;

    MemoryLabPanel(AppModel app, MemoryLabModel model) {
        if (app == null || model == null) {
            throw new IllegalArgumentException("app and model must not be null");
        }
        this.app = app;
        this.model = model;
        frameMap = new PageFrameMapModel(model.getLoader());
        setLayout(new BorderLayout(4, 4));
        buildContent();
        applyTexts();
        refresh();
    }

    private void buildContent() {
        JPanel top = new JPanel(new BorderLayout());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        controls.add(processCaption);
        controls.add(processCombo);
        controls.add(flushButton);
        controls.add(strategyCaption);
        controls.add(strategyCombo);
        controls.add(framesCaption);
        controls.add(framesSpinner);
        controls.add(applyFramesButton);
        top.add(controls, BorderLayout.NORTH);
        processDetail.setBorder(BorderFactory.createEmptyBorder(0, 6, 4, 6));
        pageFaultStats.setBorder(BorderFactory.createEmptyBorder(0, 6, 4, 6));
        JPanel details = new JPanel(new GridLayout(2, 1));
        details.add(processDetail);
        details.add(pageFaultStats);
        top.add(details, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        pageTree.setFont(MONO);
        pageTree.setRootVisible(true);
        pageTree.addTreeSelectionListener(event -> {
            if (updating) {
                return;
            }
            Object item = event.getPath().getLastPathComponent();
            if (item instanceof DefaultMutableTreeNode) {
                Object value = ((DefaultMutableTreeNode) item).getUserObject();
                if (value instanceof TreeItem) {
                    selectedId = ((TreeItem) value).id;
                    updateEditor();
                }
            }
        });
        JScrollPane treeScroll = new JScrollPane(pageTree,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());

        tlbTable.setFont(MONO);
        tlbTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        tlbTable.setFillsViewportHeight(true);
        JPanel tlbPanel = new JPanel(new BorderLayout());
        tlbStats.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        tlbPanel.add(tlbStats, BorderLayout.NORTH);
        tlbPanel.add(new JScrollPane(tlbTable), BorderLayout.CENTER);

        JPanel editor = new JPanel(new BorderLayout());
        entryDetail.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        editor.add(entryDetail, BorderLayout.NORTH);
        JPanel bits = new JPanel(new GridLayout(2, 4, 6, 2));
        bits.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        bits.add(bitsCaption);
        for (int index = 0; index < bitBoxes.length; index++) {
            bitBoxes[index] = new JCheckBox(BIT_NAMES[index]);
            final int bitIndex = index;
            bitBoxes[index].addActionListener(event -> {
                if (updating || actionHandler == null) {
                    return;
                }
                MemoryLabModel.EntryRow entry =
                        snapshot.findEntry(selectedId);
                if (entry != null) {
                    actionHandler.setEntryBit(entry.getPhysicalAddress(),
                            BIT_MASKS[bitIndex], bitBoxes[bitIndex].isSelected());
                }
            });
            bits.add(bitBoxes[index]);
        }
        editor.add(bits, BorderLayout.CENTER);

        rightTabs = new JTabbedPane();
        rightTabs.addTab(null, tlbPanel);
        framePanel = new PageFramePanel(app, frameMap);
        rightTabs.addTab(null, framePanel);
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                rightTabs, editor);
        right.setResizeWeight(0.65);
        right.setContinuousLayout(true);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                treeScroll, right);
        split.setResizeWeight(0.48);
        split.setContinuousLayout(true);
        add(split, BorderLayout.CENTER);

        processCombo.addActionListener(event -> {
            if (updating || snapshot == null) {
                return;
            }
            int index = processCombo.getSelectedIndex();
            if (index >= 0 && index < snapshot.getProcesses().size()) {
                model.selectProcess(snapshot.getProcesses().get(index).getPid());
            }
        });
        flushButton.addActionListener(event -> {
            if (actionHandler != null) {
                actionHandler.flushTlb();
            }
        });
        strategyCombo.addActionListener(event -> {
            ReplacementStrategy strategy =
                    (ReplacementStrategy) strategyCombo.getSelectedItem();
            if (!updating && actionHandler != null && strategy != null) {
                actionHandler.setReplacementStrategy(strategy);
            }
        });
        applyFramesButton.addActionListener(event -> {
            ReplacementStrategy strategy =
                    (ReplacementStrategy) strategyCombo.getSelectedItem();
            if (actionHandler != null && strategy != null) {
                try {
                    actionHandler.configureFramePool(
                            ((Number) framesSpinner.getValue()).intValue(),
                            strategy);
                } catch (RuntimeException invalid) {
                    JOptionPane.showMessageDialog(this,
                            app.getMessages().get("memory.config.failed.text"),
                            app.getMessages().get("memory.config.failed"),
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        });
    }

    void setModel(MemoryLabModel newModel) {
        if (newModel == null) {
            throw new IllegalArgumentException("model must not be null");
        }
        model = newModel;
        frameMap.setLoader(model.getLoader());
        snapshot = null;
        selectedId = MemoryLabModel.ROOT_ID;
        lastConfiguredFrames = -1;
        refresh();
    }

    void setActionHandler(ActionHandler handler) {
        actionHandler = handler;
        updateEditor();
        updateConfiguration();
    }

    /** Re-reads every visible label from the current resource bundle. */
    void applyTexts() {
        Messages messages = app.getMessages();
        processCaption.setText(messages.get("memory.process"));
        flushButton.setText(messages.get("memory.tlb.flush"));
        strategyCaption.setText(messages.get("memory.strategy"));
        framesCaption.setText(messages.get("memory.frames"));
        applyFramesButton.setText(messages.get("memory.frames.apply"));
        applyFramesButton.setToolTipText(messages.get("memory.frames.apply.tip"));
        bitsCaption.setText(messages.get("memory.entry.bits"));
        tlbModel.setHeaders(messages);
        rightTabs.setTitleAt(0, messages.get("memory.tlb.tab"));
        rightTabs.setTitleAt(1, messages.get("memory.frames.tab"));
        framePanel.applyTexts();
        if (snapshot != null) {
            updating = true;
            try {
                rebuildProcesses();
                rebuildTree();
                updateProcessDetail();
                updateConfiguration();
                updateTlb();
                updateEditor();
            } finally {
                updating = false;
            }
        }
    }

    /** Publishes a fresh model snapshot; called under the read lock. */
    void refresh() {
        model.refresh();
        framePanel.refresh();
        MemoryLabModel.Snapshot updated = model.getSnapshot();
        MemoryLabModel.Snapshot previous = snapshot;
        boolean processesChanged = previous == null
                || !previous.getProcesses().equals(updated.getProcesses())
                || previous.getSelectedPid() != updated.getSelectedPid()
                || previous.getRunningPid() != updated.getRunningPid();
        boolean pageChanged = previous == null
                || previous.getRootCr3() != updated.getRootCr3()
                || previous.getSelectedPid() != updated.getSelectedPid()
                || !previous.getEntries().equals(updated.getEntries());
        boolean tlbChanged = previous == null
                || !previous.getTlbEntries().equals(updated.getTlbEntries())
                || previous.getHits() != updated.getHits()
                || previous.getMisses() != updated.getMisses()
                || previous.getFlushes() != updated.getFlushes()
                || previous.getEvictions() != updated.getEvictions()
                || previous.getTlbCr3() != updated.getTlbCr3()
                || previous.isTlbCr3Loaded() != updated.isTlbCr3Loaded();
        snapshot = updated;
        refreshCount++;
        updating = true;
        try {
            if (processesChanged) {
                rebuildProcesses();
            }
            if (pageChanged) {
                rebuildTree();
            }
            if (tlbChanged) {
                updateTlb();
            }
            updateProcessDetail();
            updateConfiguration();
            updateEditor();
            flushButton.setEnabled(actionHandler != null);
        } finally {
            updating = false;
        }
    }

    long getRefreshCount() {
        return refreshCount;
    }

    /** Reapplies custom colours after a theme or variant change. */
    void applyVariant() {
        framePanel.applyVariant();
    }

    private void rebuildProcesses() {
        List<MemoryLabModel.ProcessRow> processes = snapshot.getProcesses();
        processCombo.removeAllItems();
        Messages messages = app.getMessages();
        int selectedIndex = -1;
        for (int index = 0; index < processes.size(); index++) {
            MemoryLabModel.ProcessRow process = processes.get(index);
            processCombo.addItem(messages.get("memory.process.item",
                    process.getPid(), stateText(process)));
            if (process.getPid() == snapshot.getSelectedPid()) {
                selectedIndex = index;
            }
        }
        if (selectedIndex >= 0) {
            processCombo.setSelectedIndex(selectedIndex);
        }
        processCombo.setEnabled(!processes.isEmpty());
    }

    private String stateText(MemoryLabModel.ProcessRow process) {
        return app.getMessages().get("memory.process.state."
                + process.getState().name().toLowerCase(Locale.ROOT));
    }

    private void updateProcessDetail() {
        MemoryLabModel.ProcessRow process = snapshot.getSelectedProcess();
        if (process == null) {
            processDetail.setText(app.getMessages().get("memory.process.none"));
            return;
        }
        Messages messages = app.getMessages();
        String cause = process.getFaultVector() == 0
                ? messages.get("memory.process.cause.none")
                : messages.get("memory.process.cause.fault",
                        faultName(process.getFaultVector()),
                        process.getFaultVector(), process.getExitCode());
        processDetail.setText(messages.get("memory.process.detail",
                hex(process.getCr3()), process.getExitCode(), cause,
                process.getPageFaults()));
    }

    private void updateConfiguration() {
        if (snapshot == null) {
            return;
        }
        boolean wasUpdating = updating;
        updating = true;
        try {
            ReplacementStrategy strategy = snapshot.getFrameCount() > 0
                    ? snapshot.getReplacementStrategy()
                    : app.getReplacementStrategy();
            strategyCombo.setSelectedItem(strategy);
            int configured = app.getFramePoolFrames();
            if (configured != lastConfiguredFrames) {
                if (configured > 0) {
                    framesSpinner.setValue(configured);
                }
                lastConfiguredFrames = configured;
            }
            pageFaultStats.setText(app.getMessages().get("memory.faults.global",
                    snapshot.getTotalPageFaults(), snapshot.getFrameCount(),
                    strategy));
            boolean enabled = actionHandler != null;
            flushButton.setEnabled(enabled);
            strategyCombo.setEnabled(enabled);
            framesSpinner.setEnabled(enabled);
            applyFramesButton.setEnabled(enabled && app.canConfigureMemory());
            applyFramesButton.setToolTipText(app.getMessages().get(
                    app.canConfigureMemory() ? "memory.frames.apply.tip"
                            : "memory.frames.unavailable.tip"));
        } finally {
            updating = wasUpdating;
        }
    }

    private static String faultName(int vector) {
        switch (vector) {
            case 0:
                return "#DE";
            case 6:
                return "#UD";
            case 13:
                return "#GP";
            case 14:
                return "#PF";
            case 0x80:
                return "#SYSCALL";
            default:
                return "#" + vector;
        }
    }

    private void rebuildTree() {
        Set<String> expanded = expandedIds();
        DefaultMutableTreeNode root = new DefaultMutableTreeNode(
                new TreeItem(MemoryLabModel.ROOT_ID, rootText()));
        Map<String, DefaultMutableTreeNode> nodes = new HashMap<>();
        nodes.put(MemoryLabModel.ROOT_ID, root);
        for (MemoryLabModel.EntryRow entry : snapshot.getEntries()) {
            DefaultMutableTreeNode parent = nodes.get(entry.getParentId());
            if (parent == null) {
                continue;
            }
            DefaultMutableTreeNode node = new DefaultMutableTreeNode(
                    new TreeItem(entry.getId(), entryText(entry)));
            parent.add(node);
            nodes.put(entry.getId(), node);
        }
        pageTree.setModel(new DefaultTreeModel(root));
        if (expanded.isEmpty()) {
            expanded.add(MemoryLabModel.ROOT_ID);
        }
        for (String id : expanded) {
            DefaultMutableTreeNode node = nodes.get(id);
            if (node != null) {
                pageTree.expandPath(new TreePath(node.getPath()));
            }
        }
        DefaultMutableTreeNode selected = nodes.get(selectedId);
        if (selected == null) {
            selected = root;
            selectedId = MemoryLabModel.ROOT_ID;
        }
        pageTree.setSelectionPath(new TreePath(selected.getPath()));
    }

    private String rootText() {
        Messages messages = app.getMessages();
        return snapshot.getSelectedPid() == 0
                ? messages.get("memory.pageTable.empty")
                : messages.get("memory.pageTable.root",
                        snapshot.getSelectedPid(), hex(snapshot.getRootCr3()));
    }

    private String entryText(MemoryLabModel.EntryRow entry) {
        int index = entry.isLeaf() ? entry.getTableIndex()
                : entry.getDirectoryIndex();
        return app.getMessages().get("memory.pageTable.entry",
                entry.isLeaf() ? "PTE" : "PDE", Integer.toString(index),
                hex(entry.getVirtualAddress()), hex(entry.getValue()));
    }

    private Set<String> expandedIds() {
        Set<String> result = new HashSet<>();
        Object root = pageTree.getModel().getRoot();
        if (root instanceof DefaultMutableTreeNode) {
            Enumeration<?> nodes = ((DefaultMutableTreeNode) root).depthFirstEnumeration();
            while (nodes.hasMoreElements()) {
                DefaultMutableTreeNode node =
                        (DefaultMutableTreeNode) nodes.nextElement();
                TreePath path = new TreePath(node.getPath());
                if (pageTree.isExpanded(path)
                        && node.getUserObject() instanceof TreeItem) {
                    result.add(((TreeItem) node.getUserObject()).id);
                }
            }
        }
        return result;
    }

    private void updateEditor() {
        MemoryLabModel.EntryRow entry = snapshot == null
                ? null : snapshot.findEntry(selectedId);
        Messages messages = app.getMessages();
        if (entry == null) {
            entryDetail.setText(messages.get("memory.entry.none"));
        } else {
            entryDetail.setText(messages.get("memory.entry.detail",
                    entry.isLeaf() ? "PTE" : "PDE",
                    hex(entry.getPhysicalAddress()),
                    hex(entry.getVirtualAddress()), hex(entry.getValue())));
        }
        for (int index = 0; index < bitBoxes.length; index++) {
            bitBoxes[index].setSelected(entry != null
                    && (entry.getValue() & BIT_MASKS[index]) != 0);
            bitBoxes[index].setEnabled(entry != null && actionHandler != null);
        }
    }

    private void updateTlb() {
        tlbModel.setRows(snapshot.getTlbEntries());
        String cr3 = snapshot.isTlbCr3Loaded()
                ? hex(snapshot.getTlbCr3()) : "-";
        String hitRate = String.format(Locale.ROOT, "%.1f %%",
                snapshot.getHitRate() * 100.0);
        tlbStats.setText(app.getMessages().get("memory.tlb.stats", cr3,
                snapshot.getTlbCapacity(), snapshot.getHits(),
                snapshot.getMisses(), hitRate, snapshot.getFlushes(),
                snapshot.getEvictions()));
    }

    private static String hex(int value) {
        return String.format(Locale.ROOT, "%08X", value);
    }

    /** A tree label with a stable id independent of the locale. */
    private static final class TreeItem {
        private final String id;
        private final String label;

        private TreeItem(String id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** Immutable TLB rows with localized column headers. */
    private static final class TlbTableModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private static final String[] HEADER_KEYS = {
                "memory.tlb.column.slot", "memory.tlb.column.va",
                "memory.tlb.column.frame", "memory.tlb.column.entry",
                "memory.tlb.column.leaf", "memory.tlb.column.p",
                "memory.tlb.column.rw", "memory.tlb.column.us",
                "memory.tlb.column.a", "memory.tlb.column.d"};

        private String[] headers = new String[HEADER_KEYS.length];
        private List<MemoryLabModel.TlbRow> rows = List.of();

        void setHeaders(Messages messages) {
            for (int index = 0; index < headers.length; index++) {
                headers[index] = messages.get(HEADER_KEYS[index]);
            }
            fireTableStructureChanged();
        }

        void setRows(List<MemoryLabModel.TlbRow> updated) {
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
        public Class<?> getColumnClass(int column) {
            return column >= 5 ? Boolean.class
                    : column == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int column) {
            MemoryLabModel.TlbRow entry = rows.get(row);
            switch (column) {
                case 0:
                    return entry.getSlot();
                case 1:
                    return hex(entry.getVirtualAddress());
                case 2:
                    return hex(entry.getFrame());
                case 3:
                    return hex(entry.getLeafEntry());
                case 4:
                    return hex(entry.getLeafAddress());
                case 5:
                    return (entry.getLeafEntry() & Mmu.ENTRY_PRESENT) != 0;
                case 6:
                    return (entry.getLeafEntry() & Mmu.ENTRY_RW) != 0;
                case 7:
                    return (entry.getLeafEntry() & Mmu.ENTRY_US) != 0;
                case 8:
                    return (entry.getLeafEntry() & Mmu.ENTRY_ACCESSED) != 0;
                case 9:
                    return (entry.getLeafEntry() & Mmu.ENTRY_DIRTY) != 0;
                default:
                    throw new IllegalArgumentException("column " + column);
            }
        }
    }
}
