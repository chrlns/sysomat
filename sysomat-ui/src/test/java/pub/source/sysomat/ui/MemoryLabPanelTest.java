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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.MachineSnapshot;
import pub.source.sysomat.machine.mmu.Mmu;

/** Headless Swing wiring tests for {@link MemoryLabPanel}. */
class MemoryLabPanelTest {

    @Test
    @DisplayName("entry bits and TLB flush invoke the locked action handler")
    void editingActionsAreWired() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        MemoryLabModel model = new MemoryLabModel(loader);
        MemoryLabPanel panel = new MemoryLabPanel(app, model);
        RecordingHandler handler = new RecordingHandler();
        panel.setActionHandler(handler);

        JTree tree = SwingTestSupport.find(panel, JTree.class).get(0);
        MemoryLabModel.EntryRow data = findData(model.getSnapshot());
        TreePath dataPath = findPath(tree,
                String.format(Locale.ROOT, "VA=%08X", TestMachines.TOTAL_VA));
        assertNotNull(dataPath);
        tree.setSelectionPath(dataPath);

        List<JCheckBox> boxes = SwingTestSupport.find(panel, JCheckBox.class);
        assertEquals(6, boxes.size());
        assertTrue(boxes.get(0).isSelected(), "the data page is present");
        boxes.get(0).doClick();
        assertEquals(data.getPhysicalAddress(), handler.address);
        assertEquals(Mmu.ENTRY_PRESENT, handler.mask);
        assertFalse(handler.set);

        JButton flush = SwingTestSupport.find(panel, JButton.class).stream()
                .filter(button -> "TLB leeren".equals(button.getText()))
                .findFirst().orElseThrow();
        flush.doClick();
        assertEquals(1, handler.flushes);

        app.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertEquals("Flush TLB", flush.getText());
        JTable tlb = SwingTestSupport.find(panel, JTable.class).get(0);
        assertEquals("Slot", tlb.getColumnName(0));
        long refreshes = panel.getRefreshCount();
        panel.refresh();
        assertEquals(refreshes + 1, panel.getRefreshCount());
    }

    @Test
    @DisplayName("pool apply is disabled when no programs are retained")
    void poolApplyRequiresRetainedPrograms() {
        Loader restored = MachineSnapshot.restore(
                MachineSnapshot.save(TestMachines.sampleLoader()));
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, restored);
        MemoryLabPanel panel = new MemoryLabPanel(app,
                new MemoryLabModel(restored));
        panel.setActionHandler(new RecordingHandler());

        JButton apply = SwingTestSupport.find(panel, JButton.class).stream()
                .filter(button -> "Übernehmen/Reset".equals(button.getText()))
                .findFirst().orElseThrow();
        assertFalse(apply.isEnabled());
        assertEquals(app.getMessages().get("memory.frames.unavailable.tip"),
                apply.getToolTipText());
        assertEquals(1, SwingTestSupport.find(panel, JComboBox.class).size(),
                "only the process selector remains; FIFO is a read-only label");
        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText).anyMatch("FIFO"::equals));
    }

    @Test
    @DisplayName("the TLB hit rate follows the runtime interface locale")
    void tlbHitRateFollowsRuntimeLocale() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        MemoryLabPanel panel = new MemoryLabPanel(app,
                new MemoryLabModel(loader));
        panel.refresh();

        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText)
                .anyMatch(text -> text != null
                        && text.contains("Trefferquote=0,0 %")));

        app.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText)
                .anyMatch(text -> text != null
                        && text.contains("hit rate=0.0 %")));
    }

    @Test
    @DisplayName("a terminated process shows its concrete fault cause")
    void faultCauseIsVisible() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        MemoryLabPanel panel = new MemoryLabPanel(app,
                new MemoryLabModel(loader));
        loader.getKernel().terminate(loader.getKernel().getRunning(), 4, 14);
        panel.refresh();

        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .map(JLabel::getText)
                .anyMatch(text -> text != null && text.contains("#PF")
                        && text.contains("14") && text.contains("4")),
                "the process detail names #PF, its vector and error code");
    }

    private static MemoryLabModel.EntryRow findData(
            MemoryLabModel.Snapshot snapshot) {
        for (MemoryLabModel.EntryRow entry : snapshot.getEntries()) {
            if (entry.isLeaf()
                    && entry.getVirtualAddress() == TestMachines.TOTAL_VA) {
                return entry;
            }
        }
        throw new AssertionError("data page not found");
    }

    private static TreePath findPath(JTree tree, String labelFragment) {
        Object root = tree.getModel().getRoot();
        if (!(root instanceof DefaultMutableTreeNode)) {
            return null;
        }
        return findPath((DefaultMutableTreeNode) root, labelFragment);
    }

    private static TreePath findPath(DefaultMutableTreeNode node,
            String labelFragment) {
        if (node.toString().contains(labelFragment)) {
            return new TreePath(node.getPath());
        }
        for (int index = 0; index < node.getChildCount(); index++) {
            TreePath result = findPath(
                    (DefaultMutableTreeNode) node.getChildAt(index),
                    labelFragment);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    private static final class RecordingHandler
            implements MemoryLabPanel.ActionHandler {
        private int address;
        private int mask;
        private boolean set;
        private int flushes;

        @Override
        public void setEntryBit(int physicalAddress, int bitMask,
                boolean selected) {
            address = physicalAddress;
            mask = bitMask;
            set = selected;
        }

        @Override
        public void flushTlb() {
            flushes++;
        }

        @Override
        public void configureFramePool(int frameCount) {
            // Not needed in this wiring test.
        }
    }
}
