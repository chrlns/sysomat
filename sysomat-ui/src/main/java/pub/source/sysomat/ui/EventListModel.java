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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The bounded, filterable event list of task T7.3. The machine executor
 * appends drained protocol entries while the Swing event dispatch thread
 * reads an immutable snapshot of the filtered rows. A ring buffer keeps
 * at most {@link #DEFAULT_CAPACITY} entries; older entries are evicted.
 * Selection is expressed as a stable sequence number so the micro-step
 * control can walk through the events of one atomically executed
 * instruction without executing it again.
 *
 * <p>The class is headless and safe for one writer and concurrent
 * readers. All mutable ring state is guarded by this object's monitor;
 * row readers use the volatile immutable {@link #visible} snapshot.
 * Cumulative data-access statistics are retained independently of the ring
 * so the hardware overview can show them after older rows are evicted.</p>
 */
public final class EventListModel {

    /** Default maximum number of retained events (task T7.3). */
    public static final int DEFAULT_CAPACITY = 100_000;

    /** Receives every appended record, independently of the bounded ring. */
    interface Listener {
        /**
         * Called synchronously after a record has been appended. Callbacks
         * are serialized with appends, clear and listener removal; they must
         * be short and must not wait for a thread needing the source monitor.
         */
        void onRecord(EventListModel source, Record record);
    }

    /** One immutable event and its stable position in the event stream. */
    public static final class Record {
        private final long sequence;
        private final long logicalTime;
        private final EventLog.Entry.Kind kind;
        private final String text;
        private final String normalizedText;
        private final long generation;

        private Record(long sequence, long logicalTime,
                EventLog.Entry.Kind kind, String text, long generation) {
            this.sequence = sequence;
            this.logicalTime = logicalTime;
            this.kind = kind;
            this.text = text;
            this.normalizedText = text.toLowerCase(Locale.ROOT);
            this.generation = generation;
        }

        /** Recreates an immutable record from session data. */
        static Record restored(long sequence, long logicalTime,
                EventLog.Entry.Kind kind, String text, long generation) {
            if (kind == null || text == null) {
                throw new IllegalArgumentException(
                        "kind and text must not be null");
            }
            return new Record(sequence, logicalTime, kind, text, generation);
        }

        /**
         * Returns the stable sequence number of this event. Numbering
         * is one-based and restarts when the list is cleared.
         *
         * @return the stable, one-based sequence number
         */
        public long getSequence() {
            return sequence;
        }

        /** @return the generation in which this record was appended */
        long getGeneration() {
            return generation;
        }

        /**
         * Returns the logical time of the machine at which this event
         * was recorded.
         *
         * @return the machine's logical time
         */
        public long getLogicalTime() {
            return logicalTime;
        }

        /**
         * Returns the category of this event, used by the list filter.
         *
         * @return the filter category
         */
        public EventLog.Entry.Kind getKind() {
            return kind;
        }

        /**
         * Returns the stable, unformatted description of this event.
         *
         * @return the stable event description
         */
        public String getText() {
            return text;
        }

        /**
         * Formats this event as the one-line representation shown in
         * the event list.
         *
         * @return the one-line representation shown in the event list
         */
        public String format() {
            return String.format("#%d %08d %s %s", sequence, logicalTime,
                    kind, text);
        }

        @Override
        public String toString() {
            return format();
        }
    }

    /** Immutable session snapshot of the retained event history. */
    static final class Snapshot {
        private final List<Record> records;
        private final long generation;
        private final long nextSequence;
        private final long memoryAccessCount;
        private final Record lastMemoryAccess;

        private Snapshot(List<Record> records, long generation,
                long nextSequence, long memoryAccessCount,
                Record lastMemoryAccess) {
            this.records = List.copyOf(records);
            this.generation = generation;
            this.nextSequence = nextSequence;
            this.memoryAccessCount = memoryAccessCount;
            this.lastMemoryAccess = lastMemoryAccess;
        }

        static Snapshot empty() {
            return new Snapshot(List.of(), 0, 1, 0, null);
        }

        static Snapshot restored(List<Record> records, long generation,
                long nextSequence, long memoryAccessCount,
                Record lastMemoryAccess) {
            return new Snapshot(records, generation, nextSequence,
                    memoryAccessCount, lastMemoryAccess);
        }

        List<Record> getRecords() {
            return records;
        }

        long getGeneration() {
            return generation;
        }

        long getNextSequence() {
            return nextSequence;
        }

        long getMemoryAccessCount() {
            return memoryAccessCount;
        }

        Record getLastMemoryAccess() {
            return lastMemoryAccess;
        }
    }

    private final int capacity;
    private final ArrayDeque<Record> ring = new ArrayDeque<>();
    private final List<Listener> listeners = new ArrayList<>();

    private long generation;
    private long nextSequence = 1;
    private long memoryAccessCount;
    private Record lastMemoryAccess;
    private EventLog.Entry.Kind filterKind;
    private String filterText = "";

    private volatile List<Record> visible = List.of();
    private volatile long selectedSequence = -1;
    private volatile Record selectedRecord;
    private volatile int selectedRow = -1;

    /** Creates a list with the default capacity of 100,000 events. */
    public EventListModel() {
        this(DEFAULT_CAPACITY);
    }

    /**
     * Creates a list with the given ring capacity. When the capacity
     * is exceeded, the oldest events are evicted.
     *
     * @param capacity the maximum number of retained events, positive
     * @throws IllegalArgumentException if {@code capacity} is not positive
     */
    public EventListModel(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException(
                    "capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
    }

    /** Returns an immutable copy of the retained history and its counters. */
    synchronized Snapshot snapshot() {
        return Snapshot.restored(new ArrayList<>(ring), generation,
                nextSequence, memoryAccessCount, lastMemoryAccess);
    }

    /**
     * Replaces the retained history without emitting new machine events.
     * An empty snapshot restores an empty history and its saved generation.
     *
     * @param snapshot the validated or deserialized history, not {@code null}
     */
    void restore(Snapshot snapshot) {
        validateSnapshot(snapshot);
        if (snapshot.records.size() > capacity) {
            throw new IllegalArgumentException(
                    "event history exceeds the model capacity");
        }
        synchronized (this) {
            ring.clear();
            ring.addAll(snapshot.records);
            generation = snapshot.generation;
            nextSequence = snapshot.nextSequence;
            memoryAccessCount = snapshot.memoryAccessCount;
            lastMemoryAccess = snapshot.lastMemoryAccess;
            clearSelectionLocked();
            rebuildVisibleLocked();
        }
    }

    /** Validates sequencing and counter invariants of a session snapshot. */
    static void validateSnapshot(Snapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("event history must not be null");
        }
        if (snapshot.records.size() > DEFAULT_CAPACITY
                || snapshot.generation < 0 || snapshot.nextSequence <= 0
                || snapshot.memoryAccessCount < 0) {
            throw new IllegalArgumentException("invalid event history bounds");
        }
        if (snapshot.records.isEmpty()
                && (snapshot.nextSequence != 1
                || snapshot.memoryAccessCount != 0
                || snapshot.lastMemoryAccess != null)) {
            throw new IllegalArgumentException(
                    "empty event history has inconsistent counters");
        }
        long previousSequence = 0;
        long retainedMemoryEvents = 0;
        long newestRetainedMemorySequence = -1;
        for (Record record : snapshot.records) {
            if (record == null || record.sequence <= 0
                    || record.sequence <= previousSequence
                    || record.logicalTime < 0
                    || record.generation != snapshot.generation
                    || record.kind == null || record.text == null) {
                throw new IllegalArgumentException(
                        "invalid event history record");
            }
            previousSequence = record.sequence;
            if (isMemoryAccess(record)) {
                retainedMemoryEvents++;
                newestRetainedMemorySequence = record.sequence;
            }
        }
        if (snapshot.nextSequence <= previousSequence
                || snapshot.memoryAccessCount < retainedMemoryEvents) {
            throw new IllegalArgumentException(
                    "inconsistent event history counters");
        }
        Record last = snapshot.lastMemoryAccess;
        if (snapshot.memoryAccessCount == 0) {
            if (last != null) {
                throw new IllegalArgumentException(
                        "memory access counter is zero");
            }
            return;
        }
        if (last == null || !isMemoryAccess(last) || last.sequence <= 0
                || last.sequence >= snapshot.nextSequence
                || last.generation != snapshot.generation
                || last.logicalTime < 0 || last.text == null
                || last.sequence < newestRetainedMemorySequence) {
            throw new IllegalArgumentException(
                    "invalid last memory access");
        }
    }

    private static boolean isMemoryAccess(Record record) {
        return record.kind == EventLog.Entry.Kind.MEMORY_READ
                || record.kind == EventLog.Entry.Kind.MEMORY_WRITE;
    }

    /**
     * Appends one drained protocol entry.
     *
     * @param entry the entry, not {@code null}
     */
    public void append(EventLog.Entry entry) {
        if (entry == null) {
            throw new IllegalArgumentException("entry must not be null");
        }
        append(entry.getLogicalTime(), entry.getKind(), entry.getText());
    }

    /**
     * Appends a batch and rebuilds the visible snapshot only once.
     *
     * @param entries the drained entries, oldest first
     */
    public void append(List<EventLog.Entry> entries) {
        if (entries == null) {
            throw new IllegalArgumentException("entries must not be null");
        }
        List<Record> added = new ArrayList<>();
        synchronized (this) {
            for (EventLog.Entry entry : entries) {
                added.add(addLocked(entry.getLogicalTime(), entry.getKind(),
                        entry.getText()));
            }
            rebuildVisibleLocked();
            notifyListenersLocked(added);
        }
    }

    /**
     * Appends one event directly; useful for external UI protocol
     * messages and headless tests.
     *
     * @param logicalTime the machine's logical time
     * @param kind the filter category, not {@code null}
     * @param text the event description, not {@code null}
     */
    public void append(long logicalTime,
            EventLog.Entry.Kind kind, String text) {
        Record record;
        synchronized (this) {
            if (kind == null || text == null) {
                throw new IllegalArgumentException(
                        "kind and text must not be null");
            }
            record = addLocked(logicalTime, kind, text);
            rebuildVisibleLocked();
            notifyListenersLocked(List.of(record));
        }
    }

    private Record addLocked(long logicalTime, EventLog.Entry.Kind kind,
            String text) {
        if (kind == null || text == null) {
            throw new IllegalArgumentException(
                    "kind and text must not be null");
        }
        Record record = new Record(nextSequence++, logicalTime, kind, text,
                generation);
        ring.addLast(record);
        if (kind == EventLog.Entry.Kind.MEMORY_READ
                || kind == EventLog.Entry.Kind.MEMORY_WRITE) {
            memoryAccessCount++;
            lastMemoryAccess = record;
        }
        while (ring.size() > capacity) {
            ring.removeFirst();
        }
        evictSelectionIfNecessaryLocked();
        return record;
    }

    /** Registers a listener for records that may already be evicted later. */
    void addListener(Listener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        synchronized (this) {
            if (!listeners.contains(listener)) {
                listeners.add(listener);
            }
        }
    }

    /** Removes a listener if it is currently registered. */
    void removeListener(Listener listener) {
        synchronized (this) {
            listeners.remove(listener);
        }
    }

    /** @return the generation incremented by every {@link #clear()} */
    synchronized long getGeneration() {
        return generation;
    }

    /**
     * Delivers records while holding this model's monitor. This serializes
     * callbacks with clear() and listener removal, so a removed listener
     * cannot receive a later callback from an already queued append.
     */
    private void notifyListenersLocked(List<Record> records) {
        if (records.isEmpty()) {
            return;
        }
        List<Listener> snapshot = List.copyOf(listeners);
        for (Listener listener : snapshot) {
            for (Record record : records) {
                if (!listeners.contains(listener)) {
                    continue;
                }
                try {
                    listener.onRecord(this, record);
                } catch (RuntimeException e) {
                    System.err.println("event listener failed: " + e);
                }
            }
        }
    }

    private void evictSelectionIfNecessaryLocked() {
        if (selectedRecord == null || ring.isEmpty()) {
            return;
        }
        long oldest = ring.peekFirst().sequence;
        long newest = ring.peekLast().sequence;
        if (selectedSequence < oldest || selectedSequence > newest) {
            clearSelectionLocked();
        }
    }

    /**
     * Sets the category and text filters. A {@code null} category and a
     * blank query each mean "no restriction".
     *
     * @param kind the required category, or {@code null} for all
     * @param query the case-insensitive text fragment, may be
     *        {@code null}
     */
    public synchronized void setFilter(EventLog.Entry.Kind kind,
            String query) {
        filterKind = kind;
        filterText = query == null ? ""
                : query.trim().toLowerCase(Locale.ROOT);
        rebuildVisibleLocked();
    }

    /**
     * Returns the active category filter.
     *
     * @return the category filter, {@code null} means all categories
     */
    public synchronized EventLog.Entry.Kind getFilterKind() {
        return filterKind;
    }

    /**
     * Returns the active text filter in normalized form (trimmed and
     * lower-cased).
     *
     * @return the normalized text filter
     */
    public synchronized String getFilterText() {
        return filterText;
    }

    private void rebuildVisibleLocked() {
        List<Record> matching = new ArrayList<>();
        for (Record record : ring) {
            if ((filterKind == null || record.kind == filterKind)
                    && (filterText.isEmpty()
                            || record.normalizedText.contains(filterText))) {
                matching.add(record);
            }
        }
        visible = Collections.unmodifiableList(matching);
        updateSelectedRowLocked();
    }

    private void updateSelectedRowLocked() {
        selectedRow = -1;
        if (selectedRecord == null) {
            return;
        }
        List<Record> snapshot = visible;
        for (int i = 0; i < snapshot.size(); i++) {
            if (snapshot.get(i).sequence == selectedSequence) {
                selectedRow = i;
                return;
            }
        }
    }

    /**
     * Returns the number of rows currently visible after filtering.
     *
     * @return the number of currently visible, filtered rows
     */
    public int getRowCount() {
        return visible.size();
    }

    /**
     * Returns the formatted line of the visible row at {@code index}.
     *
     * @param index the visible row index
     * @return the formatted event line
     */
    public String getRow(int index) {
        return visible.get(index).format();
    }

    /**
     * Returns the immutable event of the visible row at {@code index}.
     *
     * @param index the visible row index
     * @return the immutable event at that row
     */
    public Record getRecord(int index) {
        return visible.get(index);
    }

    /**
     * Returns the immutable snapshot of the currently visible rows,
     * oldest first.
     *
     * @return the immutable filtered snapshot, oldest first
     */
    public List<Record> getVisibleRecords() {
        return visible;
    }

    /**
     * Returns the number of events retained in the ring buffer,
     * before filtering.
     *
     * @return the number of retained events before filtering
     */
    public synchronized int size() {
        return ring.size();
    }

    /**
     * Returns the maximum number of events retained by the ring buffer.
     *
     * @return the ring capacity
     */
    public int getCapacity() {
        return capacity;
    }

    /**
     * Returns the sequence number assigned to the newest event.
     *
     * @return the newest assigned sequence number, zero when empty
     */
    public synchronized long getLastSequence() {
        return nextSequence - 1;
    }

    /**
     * Returns the number of data-memory access events since the model was
     * cleared. Unlike the ring size, this counter also includes events that
     * have already been evicted from the bounded display.
     *
     * @return the cumulative number of memory read and write events
     */
    public synchronized long getMemoryAccessCount() {
        return memoryAccessCount;
    }

    /**
     * Returns the newest data-memory access event, including one that has
     * already been evicted from the bounded display.
     *
     * @return the last memory event, or {@code null} before the first one
     */
    public synchronized Record getLastMemoryAccess() {
        return lastMemoryAccess;
    }

    /**
     * Returns retained events newer than a sequence number, without
     * applying the display filter. The controller uses this to collect
     * the events of one instruction for micro-stepping.
     *
     * @param sequence the exclusive lower sequence bound
     * @return the matching events, oldest first
     */
    public synchronized List<Record> recordsSince(long sequence) {
        List<Record> result = new ArrayList<>();
        for (Record record : ring) {
            if (record.sequence > sequence) {
                result.add(record);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Selects an event by its stable sequence number. A negative number
     * clears the selection. If the event has been evicted, the selection
     * is cleared as well.
     *
     * @param sequence the sequence number or a negative value
     */
    public synchronized void select(long sequence) {
        if (sequence < 0) {
            clearSelectionLocked();
            return;
        }
        for (Record record : ring) {
            if (record.sequence == sequence) {
                selectedSequence = sequence;
                selectedRecord = record;
                updateSelectedRowLocked();
                return;
            }
        }
        clearSelectionLocked();
    }

    /**
     * Selects exactly the supplied record. A record from an older generation
     * or one already evicted from the ring is rejected, preventing a stale
     * Swing row from selecting a newer record with the same sequence number.
     *
     * @param record the record represented by the clicked row
     * @return whether the record is current and was selected
     */
    synchronized boolean select(Record record) {
        if (record == null) {
            clearSelectionLocked();
            return false;
        }
        for (Record candidate : ring) {
            if (candidate == record) {
                selectedSequence = record.sequence;
                selectedRecord = candidate;
                updateSelectedRowLocked();
                return true;
            }
        }
        clearSelectionLocked();
        return false;
    }

    /** Clears the current event selection. */
    public synchronized void clearSelection() {
        clearSelectionLocked();
    }

    private void clearSelectionLocked() {
        selectedSequence = -1;
        selectedRecord = null;
        selectedRow = -1;
    }

    /**
     * Returns the sequence number of the current selection.
     *
     * @return the selected sequence number, negative when none
     */
    public long getSelectedSequence() {
        return selectedSequence;
    }

    /**
     * Returns the currently selected event.
     *
     * @return the selected event, or {@code null}
     */
    public Record getSelectedRecord() {
        return selectedRecord;
    }

    /**
     * Returns the index of the selected event within the visible,
     * filtered rows.
     *
     * @return the selected visible row, or {@code -1}
     */
    public int getSelectedRow() {
        return selectedRow;
    }

    /**
     * Drops all events and the selection and restarts sequence numbering.
     * The current filters are preserved. A new generation distinguishes the
     * restarted sequence from records of the previous generation.
     */
    public synchronized void clear() {
        ring.clear();
        nextSequence = 1;
        generation++;
        memoryAccessCount = 0;
        lastMemoryAccess = null;
        clearSelectionLocked();
        rebuildVisibleLocked();
    }
}