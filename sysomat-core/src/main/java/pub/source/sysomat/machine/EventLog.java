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
package pub.source.sysomat.machine;

import pub.source.sysomat.machine.cpu.Cpu;
import pub.source.sysomat.machine.cpu.CpuEvent;
import pub.source.sysomat.machine.cpu.CpuListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The run protocol of AGENTS.md section 4.7 (task T5.4): an ordered
 * record of every machine event with the logical time at which it
 * happened. External interventions — a breakpoint hit, a changed timer
 * reload, a loaded session — join the same record through
 * {@link #recordExternal(String)} with the current logical time, so
 * the protocol fully describes what the machine did and when.
 *
 * <p>Two runs from the same start state, with the same configuration
 * and the same protocol, produce the same event sequence; the log is
 * the artifact that makes this checkable. The log is headless and
 * append-only between drains; the UI controller uses {@link
 * #drainEntries()} to move entries into its bounded event list.</p>
 */
public class EventLog implements CpuListener {

    private Cpu cpu;
    private final List<Entry> entries = new ArrayList<>();

    /**
     * One protocol entry: an event text and the logical time at which
     * the machine produced it.
     */
    public static final class Entry {

        /** The event categories shown by the filterable UI event list. */
        public enum Kind {
            /** A register changed. */
            REGISTER_WRITE,
            /** A data memory operand was read. */
            MEMORY_READ,
            /** A data memory operand was written. */
            MEMORY_WRITE,
            /** The CPU execution state changed. */
            STATE_CHANGE,
            /** Delivery of an exception vector was attempted. */
            EXCEPTION_DELIVERY,
            /** An intervention outside the instruction stream. */
            EXTERNAL
        }

        private final long logicalTime;
        private final Kind kind;
        private final String text;

        Entry(long logicalTime, Kind kind, String text) {
            this.logicalTime = logicalTime;
            this.kind = kind;
            this.text = text;
        }

        /**
         * Returns the logical time at which the machine produced this
         * entry.
         *
         * @return the logical time of the entry
         */
        public long getLogicalTime() {
            return logicalTime;
        }

        /**
         * Returns the category of this entry, as used by the event
         * filters of the UI.
         *
         * @return the category used by event filters
         */
        public Kind getKind() {
            return kind;
        }

        /**
         * Returns the human-readable event text.
         *
         * @return the event text
         */
        public String getText() {
            return text;
        }

        /**
         * Returns a single-line representation: the zero-padded logical
         * time followed by the event text.
         *
         * @return the formatted entry
         */
        @Override
        public String toString() {
            return String.format("%08d %s", logicalTime, text);
        }
    }

    /**
     * Creates a detached log. {@link #attach(Cpu)} must be called
     * before the machine runs; the two-step form keeps the
     * construction free of {@code this}-escapes.
     */
    public EventLog() {
    }

    /**
     * Attaches the log to a CPU and starts recording its events.
     *
     * @param cpu the machine whose events are recorded, not
     *        {@code null}
     */
    public void attach(Cpu cpu) {
        if (cpu == null) {
            throw new IllegalArgumentException("cpu must not be null");
        }
        if (this.cpu != null) {
            throw new IllegalStateException("log already attached");
        }
        this.cpu = cpu;
        cpu.addCpuListener(this);
    }

    /**
     * Records a CPU event with the current logical time. The CPU calls
     * this method synchronously after every state-relevant step.
     *
     * @param event the CPU event to record, not {@code null}
     */
    @Override
    public void onCpuEvent(CpuEvent event) {
        entries.add(new Entry(cpu.getLogicalTime(), kindOf(event.getKind()),
                event.describe()));
    }

    private static Entry.Kind kindOf(CpuEvent.Kind kind) {
        switch (kind) {
            case REGISTER_WRITE:
                return Entry.Kind.REGISTER_WRITE;
            case MEMORY_READ:
                return Entry.Kind.MEMORY_READ;
            case MEMORY_WRITE:
                return Entry.Kind.MEMORY_WRITE;
            case STATE_CHANGE:
                return Entry.Kind.STATE_CHANGE;
            case EXCEPTION_DELIVERY:
                return Entry.Kind.EXCEPTION_DELIVERY;
            default:
                throw new IllegalArgumentException(
                        "unsupported CPU event kind: " + kind);
        }
    }

    /**
     * Records an external intervention with the current logical time.
     * When the log is not yet attached to a CPU, the entry uses logical
     * time 0 so that early interventions (before the first run) do not
     * cause a {@link NullPointerException}.
     *
     * @param description what happened outside the instruction stream
     */
    public void recordExternal(String description) {
        long time = cpu == null ? 0 : cpu.getLogicalTime();
        entries.add(new Entry(time, Entry.Kind.EXTERNAL,
                "external: " + description));
    }

    /**
     * Returns all currently recorded entries and clears the log. The UI
     * controller calls this on its machine executor after each step or
     * run batch and moves the entries into its bounded ring buffer, so
     * the append-only protocol log itself cannot grow without bound
     * during a long run. Like the other methods of this class, this
     * method must be called from one thread at a time.
     *
     * @return the drained entries, oldest first
     */
    public List<Entry> drainEntries() {
        List<Entry> drained = new ArrayList<>(entries);
        entries.clear();
        return drained;
    }

    /**
     * Returns all currently recorded entries without clearing the log.
     *
     * @return an unmodifiable view of the entries, oldest first
     */
    public List<Entry> getEntries() {
        return Collections.unmodifiableList(entries);
    }

    /**
     * Returns the number of currently recorded entries.
     *
     * @return the number of entries
     */
    public int size() {
        return entries.size();
    }

    /** Drops all entries (a new run starts a new protocol). */
    public void clear() {
        entries.clear();
    }

    /**
     * Returns the event texts in order, without the time stamps — the
     * sequence that a save/load continuation must reproduce.
     *
     * @return the event texts in order, without the time stamps
     */
    public List<String> getTexts() {
        List<String> texts = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            texts.add(entry.text);
        }
        return texts;
    }
}