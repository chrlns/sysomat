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

import pub.source.sysomat.machine.EventLog;
import java.awt.Component;
import java.awt.Container;
import java.util.Locale;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Headless wiring tests for {@link EventPanel}. */
class EventPanelTest {

    @Test
    @DisplayName("filters, rows and selection stay in sync with the model")
    void filtersAndSelection() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel();
        events.append(0, EventLog.Entry.Kind.REGISTER_WRITE, "reg EAX");
        events.append(0, EventLog.Entry.Kind.MEMORY_READ, "read memory");
        EventPanel panel = new EventPanel(model, events);

        JList<?> list = SwingTestSupport.find(panel, JList.class).get(0);
        JComboBox<?> kinds = SwingTestSupport.find(panel, JComboBox.class).get(0);
        JTextField text = SwingTestSupport.find(panel, JTextField.class).get(0);
        // Issue #96: default filter is STATE_CHANGE, so no rows initially.
        assertEquals(0, list.getModel().getSize());
        // Switch to "All" to see all events.
        kinds.setSelectedIndex(0);
        assertEquals(2, list.getModel().getSize());

        kinds.setSelectedIndex(1); // registers
        assertEquals(EventLog.Entry.Kind.REGISTER_WRITE,
                events.getFilterKind());
        assertEquals(1, list.getModel().getSize());

        kinds.setSelectedIndex(0); // all
        text.setText("EAX");
        assertEquals("eax", events.getFilterText());
        assertEquals(1, list.getModel().getSize());
        text.setText("");
        assertEquals(2, list.getModel().getSize());

        events.select(1);
        panel.refresh();
        assertEquals(0, list.getSelectedIndex());
        list.setSelectedIndex(1);
        assertEquals(2, events.getSelectedSequence(),
                "clicking a row selects its stable event");
        assertTrue(SwingTestSupport.find(panel, JLabel.class).stream()
                .anyMatch(label -> label.getText().startsWith("Ausgewählt:")));

        events.select(1);
        kinds.setSelectedIndex(2); // memory reads hide the selected register
        panel.refresh();
        assertEquals(1, events.getSelectedSequence(),
                "filtering must not destroy the micro-step selection");
        assertEquals(-1, list.getSelectedIndex());

        model.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertEquals("All", kinds.getItemAt(0));
    }

    @Test
    @DisplayName("paint keeps one snapshot when a filtered ring shrinks")
    void paintUsesStableSnapshot() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel(2);
        EventPanel panel = new EventPanel(model, events);
        events.append(0, EventLog.Entry.Kind.REGISTER_WRITE, "reg one");
        events.append(0, EventLog.Entry.Kind.REGISTER_WRITE, "reg two");
        events.setFilter(EventLog.Entry.Kind.REGISTER_WRITE, null);
        panel.refresh();
        JList<?> list = SwingTestSupport.find(panel, JList.class).get(0);
        assertEquals(2, list.getModel().getSize());

        // Evicts seq 1; the model's newest filtered snapshot has one row,
        // but the current Swing paint must finish with its old two rows.
        events.append(0, EventLog.Entry.Kind.MEMORY_READ, "read three");
        assertEquals(1, events.getRowCount());
        assertEquals(2, list.getModel().getSize(),
                "the paint snapshot must not change mid-paint");
        assertTrue(String.valueOf(list.getModel().getElementAt(1))
                .contains("reg two"));

        panel.refresh();
        assertEquals(1, list.getModel().getSize());
    }

    @Test
    @DisplayName("new events follow the tail unless an older row is selected")
    void newEventsFollowTail() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel();
        EventPanel panel = new EventPanel(model, events);
        panel.setSize(500, 120);
        layout(panel);
        JList<?> list = SwingTestSupport.find(panel, JList.class).get(0);
        JScrollPane scroll = (JScrollPane) list.getParent().getParent();
        for (int index = 0; index < 20; index++) {
            events.append(index, EventLog.Entry.Kind.STATE_CHANGE,
                    "event " + index);
        }

        panel.refresh();
        layout(panel);
        assertTrue(scroll.getViewport().getViewPosition().y > 0,
                "new events must scroll the tail into view");

        events.select(1);
        panel.refresh();
        layout(panel);
        int selectedPosition = scroll.getViewport().getViewPosition().y;
        events.append(20, EventLog.Entry.Kind.STATE_CHANGE, "event 20");
        panel.refresh();
        layout(panel);
        assertEquals(selectedPosition, scroll.getViewport().getViewPosition().y,
                "an explicit older selection must not be scrolled away");
    }

    @Test
    @DisplayName("clicking a stale row cannot select a new-generation record")
    void staleRowClickDoesNotSelectNewGeneration() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel();
        events.append(0, EventLog.Entry.Kind.STATE_CHANGE, "old");
        EventPanel panel = new EventPanel(model, events);
        JList<?> list = SwingTestSupport.find(panel, JList.class).get(0);

        events.clear();
        events.append(0, EventLog.Entry.Kind.STATE_CHANGE, "new");
        list.setSelectedIndex(0);

        assertEquals(-1, events.getSelectedSequence());
        assertTrue(String.valueOf(list.getModel().getElementAt(0))
                .contains("new"), "the stale Swing snapshot must be reloaded");
    }

    @Test
    @DisplayName("clear and reappend with identical sequences starts a new generation")
    void clearAndReappendStartsNewGeneration() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel();
        for (int index = 0; index < 20; index++) {
            events.append(index, EventLog.Entry.Kind.STATE_CHANGE,
                    "old " + index);
        }
        EventPanel panel = new EventPanel(model, events);
        panel.setSize(500, 120);
        layout(panel);
        JList<?> list = SwingTestSupport.find(panel, JList.class).get(0);
        JScrollPane scroll = (JScrollPane) list.getParent().getParent();
        panel.refresh();
        layout(panel);
        scroll.getViewport().setViewPosition(new java.awt.Point(0, 0));
        int[] notifications = {0};
        list.getModel().addListDataListener(new ListDataListener() {
            @Override
            public void intervalAdded(ListDataEvent event) {
                notifications[0]++;
            }

            @Override
            public void intervalRemoved(ListDataEvent event) {
                notifications[0]++;
            }

            @Override
            public void contentsChanged(ListDataEvent event) {
                notifications[0]++;
            }
        });

        events.clear();
        for (int index = 0; index < 20; index++) {
            events.append(index, EventLog.Entry.Kind.STATE_CHANGE,
                    "new " + index);
        }
        panel.refresh();
        layout(panel);

        assertTrue(String.valueOf(list.getModel().getElementAt(19))
                .contains("new 19"));
        assertTrue(notifications[0] > 0,
                "a generation restart must notify the list even with equal sequences");
        assertTrue(scroll.getViewport().getViewPosition().y > 0,
                "the restarted generation must follow its new tail");
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layout((Container) child);
            }
        }
    }

    @Test
    @DisplayName("an unchanged timer refresh fires no list event")
    void unchangedRefreshIsQuiet() {
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        EventListModel events = new EventListModel();
        events.append(0, EventLog.Entry.Kind.STATE_CHANGE, "state");
        EventPanel panel = new EventPanel(model, events);
        JList<?> list = SwingTestSupport.find(panel, JList.class).get(0);
        int[] notifications = {0};
        list.getModel().addListDataListener(new ListDataListener() {
            @Override
            public void intervalAdded(ListDataEvent event) {
                notifications[0]++;
            }

            @Override
            public void intervalRemoved(ListDataEvent event) {
                notifications[0]++;
            }

            @Override
            public void contentsChanged(ListDataEvent event) {
                notifications[0]++;
            }
        });

        panel.refresh();
        panel.refresh();
        assertEquals(0, notifications[0]);

        events.append(1, EventLog.Entry.Kind.STATE_CHANGE, "next");
        panel.refresh();
        assertEquals(1, notifications[0],
                "one precise addition for one new event");
    }
}