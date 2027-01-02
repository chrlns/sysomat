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

import pub.source.sysomat.machine.EventLog;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;
import javax.swing.AbstractListModel;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import java.awt.Component;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The thin Swing event list of task T7.3. Filtering, bounding and event
 * selection live in {@link EventListModel}; this panel only supplies
 * filter controls and a virtualized {@link JList}. New visible events scroll
 * the list to the tail while no older event is selected; an explicit selection
 * stays visible so micro-stepping does not lose its context.
 */
public final class EventPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 12);

    private static final EventLog.Entry.Kind[] KINDS = {
            null,
            EventLog.Entry.Kind.REGISTER_WRITE,
            EventLog.Entry.Kind.MEMORY_READ,
            EventLog.Entry.Kind.MEMORY_WRITE,
            EventLog.Entry.Kind.STATE_CHANGE,
            EventLog.Entry.Kind.EXCEPTION_DELIVERY,
            EventLog.Entry.Kind.EXTERNAL};
    private static final String[] KIND_KEYS = {
            "event.filter.all",
            "event.filter.register",
            "event.filter.memoryRead",
            "event.filter.memoryWrite",
            "event.filter.state",
            "event.filter.exceptionDelivery",
            "event.filter.external"};

    /** The application model supplying messages and shared state. */
    private final AppModel model;
    /** The shared event list model holding records, filter and selection. */
    private final EventListModel events;
    /** Combo box selecting the event kind filter; index 0 means all kinds. */
    private final JComboBox<String> kindFilter = new JComboBox<>();
    /** Text field for free-text filtering of the event rows. */
    private final JTextField textFilter = new JTextField(18);
    /** Label captions the kind filter combo box. */
    private final JLabel kindCaption = new JLabel();
    /** Label captions the text filter field. */
    private final JLabel textCaption = new JLabel();
    /** Label showing the visible and total event counts. */
    private final JLabel countLabel = new JLabel();
    /** Label showing the selected event or a no-selection hint. */
    private final JLabel selectionLabel = new JLabel();
    /** Virtualized list rendering the visible event rows. */
    private final JList<String> eventList;
    /** List model backing the event list with one stable snapshot per refresh. */
    private final SwingEventListModel listModel;

    /** Sequence of the last selection handled by the list; -1 if none. */
    private long lastSelectedSequence = -1;
    /** Generation of the last selection handled by the list. */
    private long lastSelectedGeneration = -1;
    /** Newest visible sequence seen by the previous refresh. */
    private long lastVisibleSequence = -1;
    /** Generation of the previous visible snapshot. */
    private long lastVisibleGeneration = -1;
    /** Guard flag suppressing selection events during programmatic refresh. */
    private boolean updatingSelection;

    /**
     * Creates the event list panel with its filter controls and the
     * virtualized list, and applies the current texts and filter.
     *
     * @param model the application model supplying messages
     * @param events the shared event model, not {@code null}
     * @throws IllegalArgumentException if {@code model} or
     *         {@code events} is {@code null}
     */
    public EventPanel(AppModel model, EventListModel events) {
        if (model == null || events == null) {
            throw new IllegalArgumentException(
                    "model and events must not be null");
        }
        this.model = model;
        this.events = events;
        setLayout(new BorderLayout());

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        filters.add(kindCaption);
        filters.add(kindFilter);
        filters.add(textCaption);
        filters.add(textFilter);
        filters.add(countLabel);
        add(filters, BorderLayout.NORTH);

        listModel = new SwingEventListModel();
        eventList = new JList<>(listModel);
        eventList.setFont(MONO);
        eventList.setFixedCellHeight(18);
        // Issue #98: color-code event rows by kind for fast scanning.
        eventList.setCellRenderer(new EventKindCellRenderer());
        eventList.addListSelectionListener(event -> {
            if (event.getValueIsAdjusting() || updatingSelection) {
                return;
            }
            int row = eventList.getSelectedIndex();
            boolean staleRow = false;
            if (row >= 0 && row < listModel.getSize()) {
                staleRow = !events.select(listModel.getRecordAt(row));
            } else {
                events.clearSelection();
            }
            if (staleRow) {
                // The model has advanced since this Swing snapshot was
                // painted. Reload it instead of selecting a new-generation
                // record that merely has the same sequence number.
                refresh();
            }
            lastSelectedSequence = events.getSelectedSequence();
            EventListModel.Record selected = events.getSelectedRecord();
            lastSelectedGeneration = selected == null ? -1
                    : selected.getGeneration();
            updateSelectionLabel();
        });
        add(new JScrollPane(eventList), BorderLayout.CENTER);
        add(selectionLabel, BorderLayout.SOUTH);

        kindFilter.addActionListener(event -> applyFilter());
        textFilter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                applyFilter();
            }
        });
        applyTexts();
        refresh();
    }

    /** Re-reads all visible filter and status texts. */
    public void applyTexts() {
        Messages messages = model.getMessages();
        if (eventList.getAccessibleContext() != null) {
            eventList.getAccessibleContext().setAccessibleName(
                    messages.get("access.eventList"));
        }
        int selected = kindFilter.getSelectedIndex();
        if (selected < 0) {
            // Issue #96: default to STATE_CHANGE instead of "All" for a
            // less noisy initial view. User choice persists in session.
            selected = 4; // STATE_CHANGE
        }
        kindFilter.removeAllItems();
        for (String key : KIND_KEYS) {
            kindFilter.addItem(messages.get(key));
        }
        kindFilter.setSelectedIndex(Math.min(selected, KINDS.length - 1));
        kindCaption.setText(messages.get("event.filter.kind"));
        textCaption.setText(messages.get("event.filter.text"));
        textFilter.setToolTipText(messages.get("event.filter.text.tip"));
        applyFilter();
    }

    private void applyFilter() {
        int selected = Math.max(0, kindFilter.getSelectedIndex());
        events.setFilter(KINDS[selected], textFilter.getText());
        refresh();
    }

    /** Updates rows, count, selection and selected-event detail. */
    public void refresh() {
        updatingSelection = true;
        try {
            doRefresh();
        } finally {
            updatingSelection = false;
        }
    }

    private void doRefresh() {
        List<EventListModel.Record> snapshot = events.getVisibleRecords();
        listModel.updateSnapshot(snapshot);
        int size = snapshot.size();
        long generation = size == 0 ? events.getGeneration()
                : snapshot.get(size - 1).getGeneration();
        boolean generationChanged = generation != lastVisibleGeneration;
        if (generationChanged) {
            // Sequence numbers restart after clear(); do not carry the old
            // selection or tail high-water mark into the new generation.
            lastSelectedSequence = -1;
            lastSelectedGeneration = -1;
            lastVisibleSequence = -1;
        }
        EventListModel.Record selected = events.getSelectedRecord();
        long selectedSequence = selected == null ? -1
                : selected.getSequence();
        long selectedGeneration = selected == null ? -1
                : selected.getGeneration();
        int selectedRow = selected == null ? -1
                : indexOf(snapshot, selectedSequence, selectedGeneration);
        if (selectedRow >= 0) {
            if (eventList.getSelectedIndex() != selectedRow) {
                eventList.setSelectedIndex(selectedRow);
            }
        } else if (eventList.getSelectedIndex() >= 0) {
            eventList.clearSelection();
        }
        long newestVisibleSequence = size == 0 ? -1
                : snapshot.get(size - 1).getSequence();
        boolean newVisibleEvents = generationChanged
                || newestVisibleSequence > lastVisibleSequence;
        if (selectedRow >= 0) {
            if (generationChanged || selectedSequence != lastSelectedSequence
                    || selectedGeneration != lastSelectedGeneration) {
                eventList.ensureIndexIsVisible(selectedRow);
            }
        } else if (newVisibleEvents && size > 0) {
            // Follow the tail while the user is not inspecting an older event.
            // An explicit selection remains visible for micro-stepping.
            eventList.ensureIndexIsVisible(size - 1);
        }
        lastSelectedSequence = selectedSequence;
        lastSelectedGeneration = selectedGeneration;
        lastVisibleSequence = newestVisibleSequence;
        lastVisibleGeneration = generation;

        Messages messages = model.getMessages();
        countLabel.setText(messages.get("event.count", size, events.size()));
        updateSelectionLabel();
    }

    private static int indexOf(List<EventListModel.Record> snapshot,
            long sequence, long generation) {
        for (int i = 0; i < snapshot.size(); i++) {
            EventListModel.Record record = snapshot.get(i);
            if (record.getSequence() == sequence
                    && record.getGeneration() == generation) {
                return i;
            }
        }
        return -1;
    }

    private void updateSelectionLabel() {
        EventListModel.Record selected = events.getSelectedRecord();
        selectionLabel.setText(selected == null
                ? model.getMessages().get("event.noSelection")
                : model.getMessages().get("event.selected", selected.format()));
    }

    /** List model with one stable snapshot per refresh and precise events. */
    private final class SwingEventListModel extends AbstractListModel<String> {
        private static final long serialVersionUID = 1L;

        private List<EventListModel.Record> snapshot = List.of();

        @Override
        public int getSize() {
            return snapshot.size();
        }

        @Override
        public String getElementAt(int index) {
            return snapshot.get(index).format();
        }

        EventListModel.Record getRecordAt(int index) {
            return snapshot.get(index);
        }

        void updateSnapshot(List<EventListModel.Record> updated) {
            List<EventListModel.Record> previous = snapshot;
            if (sameRows(previous, updated)) {
                snapshot = updated;
                return;
            }
            if (previous.size() == updated.size()) {
                snapshot = updated;
                if (!updated.isEmpty()) {
                    fireContentsChanged(this, 0, updated.size() - 1);
                }
                return;
            }
            if (isPrefix(previous, updated)) {
                snapshot = updated;
                fireIntervalAdded(this, previous.size(), updated.size() - 1);
                return;
            }

            // Arbitrary filter/eviction changes are a full replacement.
            // Publish the intermediate empty size required by the removal
            // event, then the new size required by the addition event.
            snapshot = List.of();
            if (!previous.isEmpty()) {
                fireIntervalRemoved(this, 0, previous.size() - 1);
            }
            snapshot = updated;
            if (!updated.isEmpty()) {
                fireIntervalAdded(this, 0, updated.size() - 1);
            }
        }

        private static boolean sameRows(
                List<EventListModel.Record> first,
                List<EventListModel.Record> second) {
            if (first.size() != second.size()) {
                return false;
            }
            for (int i = 0; i < first.size(); i++) {
                EventListModel.Record left = first.get(i);
                EventListModel.Record right = second.get(i);
                if (left.getSequence() != right.getSequence()
                        || left.getGeneration() != right.getGeneration()) {
                    return false;
                }
            }
            return true;
        }

        private static boolean isPrefix(List<EventListModel.Record> prefix,
                List<EventListModel.Record> rows) {
            if (prefix.size() > rows.size()) {
                return false;
            }
            for (int i = 0; i < prefix.size(); i++) {
                EventListModel.Record left = prefix.get(i);
                EventListModel.Record right = rows.get(i);
                if (left.getSequence() != right.getSequence()
                        || left.getGeneration() != right.getGeneration()) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * Cell renderer that tints event rows by kind (issue #98). Colors are
     * subtle and respect both themes; text contrast is preserved.
     */
    private final class EventKindCellRenderer implements ListCellRenderer<String> {

        private final javax.swing.JLabel label = new javax.swing.JLabel();

        @Override
        public Component getListCellRendererComponent(JList<? extends String> list,
                String value, int index, boolean isSelected, boolean cellHasFocus) {
            label.setText(value);
            label.setFont(list.getFont());
            label.setOpaque(true);

            if (isSelected) {
                label.setBackground(list.getSelectionBackground());
                label.setForeground(list.getSelectionForeground());
            } else {
                label.setBackground(list.getBackground());
                label.setForeground(list.getForeground());
                // Tint the row background by event kind.
                if (index >= 0 && index < listModel.getSize()) {
                    EventListModel.Record record = listModel.getRecordAt(index);
                    Color tint = kindTint(record.getKind());
                    if (tint != null) {
                        label.setBackground(tint);
                    }
                }
            }
            return label;
        }

        private Color kindTint(EventLog.Entry.Kind kind) {
            if (kind == null) {
                return null;
            }
            boolean dark = isDarkTheme();
            return switch (kind) {
                case REGISTER_WRITE -> dark
                        ? new Color(40, 60, 100) : new Color(200, 220, 255);
                case MEMORY_READ -> dark
                        ? new Color(40, 80, 40) : new Color(220, 255, 220);
                case MEMORY_WRITE -> dark
                        ? new Color(80, 70, 40) : new Color(255, 240, 200);
                case STATE_CHANGE -> dark
                        ? new Color(70, 40, 80) : new Color(240, 220, 255);
                case EXCEPTION_DELIVERY -> dark
                        ? new Color(100, 40, 40) : new Color(255, 220, 220);
                case EXTERNAL -> dark
                        ? new Color(60, 60, 60) : new Color(220, 220, 220);
            };
        }

        private boolean isDarkTheme() {
            // Check if the list background is dark.
            Color bg = eventList.getBackground();
            int luminance = (bg.getRed() * 299 + bg.getGreen() * 587
                    + bg.getBlue() * 114) / 1000;
            return luminance < 128;
        }
    }
}
