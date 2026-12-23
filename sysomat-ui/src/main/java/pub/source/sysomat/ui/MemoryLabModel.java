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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;

/**
 * Headless view model for the memory laboratory (tasks T8.1 and T8.2).
 * One refresh captures the process table, the selected process's two-level
 * page tree and the current TLB into immutable rows. The caller holds
 * the machine controller's read lock while refreshing, so painting and
 * editing never race a run batch.
 *
 * <p>All 1024 directory entries are shown. A non-zero directory entry
 * expands to all 1024 leaf entries, including zero entries, so every
 * visible bit can be edited. Clearing P therefore does not make an
 * entry disappear. Editing a bit writes only that entry; in particular
 * it does <em>not</em> flush the TLB. The separate flush action is
 * intentional and makes stale translations observable (AGENTS.md
 * section 4.4).</p>
 */
public final class MemoryLabModel {

    /** The tree node id of the selected process's page directory. */
    public static final String ROOT_ID = "root";

    private static final int ENTRIES_PER_TABLE = 1024;
    private static final int[] EDITABLE_BITS = {
            Mmu.ENTRY_PRESENT, Mmu.ENTRY_RW, Mmu.ENTRY_US,
            Mmu.ENTRY_ACCESSED, Mmu.ENTRY_DIRTY, Mmu.ENTRY_SWAPPED};

    private Loader loader;
    private int selectedPid;
    private int lastRunningPid = -1;
    private boolean faultSelectionPinned;
    private Snapshot snapshot;
    private long refreshCount;

    /**
     * Creates a model bound to the given machine and captures the
     * initial snapshot.
     *
     * @param loader the machine to inspect, not {@code null}
     */
    public MemoryLabModel(Loader loader) {
        setLoader(loader);
    }

    /**
     * Binds a different machine and selects its running process.
     *
     * @param newLoader the new machine, not {@code null}
     */
    public final void setLoader(Loader newLoader) {
        if (newLoader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        loader = newLoader;
        selectedPid = 0;
        lastRunningPid = -1;
        faultSelectionPinned = false;
        refresh();
    }

    /**
     * Selects a process without reading the machine. The next locked
     * refresh publishes its page tree. A context switch automatically
     * selects the new running process; a manual selection otherwise
     * remains stable across refreshes. An explicit selection releases
     * the automatic fault pin; selecting another fault-terminated
     * process pins its cause again on the next refresh.
     *
     * @param pid the process identifier
     */
    public void selectProcess(int pid) {
        selectedPid = pid;
        faultSelectionPinned = false;
    }

    /** Captures a fresh consistent snapshot. */
    public void refresh() {
        List<Process> processes = loader.getKernel().getTable().getAll();
        Process running = loader.getKernel().getRunning();
        int runningPid = running == null ? 0 : running.getPid();
        Process previouslySelected = findProcess(processes, selectedPid);
        if (previouslySelected != null
                && previouslySelected.getState() == ProcessState.TERMINATED
                && previouslySelected.getFaultVector() != 0) {
            // The kernel dispatches the next ready process in the same
            // step that terminates a faulting one. Keep the fault and
            // its cause visible until the user explicitly selects
            // another process instead of following that dispatch.
            faultSelectionPinned = true;
        }
        if (!faultSelectionPinned && runningPid != lastRunningPid) {
            if (runningPid != 0) {
                selectedPid = runningPid;
            }
        }
        lastRunningPid = runningPid;
        Process selected = findProcess(processes, selectedPid);
        if (selected == null) {
            selected = running != null ? running
                    : processes.isEmpty() ? null : processes.get(0);
            selectedPid = selected == null ? 0 : selected.getPid();
        }

        PageFaultHandler faultHandler = loader.getPageFaultHandler();
        List<ProcessRow> processRows = new ArrayList<>(processes.size());
        for (Process process : processes) {
            int cr3 = process.getContext().getCr3();
            processRows.add(new ProcessRow(process.getPid(), process.getState(),
                    process.getExitCode(), process.getFaultVector(), cr3,
                    faultHandler == null ? 0L
                            : faultHandler.getPageFaultCount(cr3)));
        }
        int rootCr3 = selected == null ? 0 : selected.getContext().getCr3();
        List<EntryRow> entries = selected == null
                ? List.of() : readPageTree(loader.getMemory(), rootCr3);

        Tlb tlb = loader.getMmu().getTlb();
        List<TlbRow> tlbRows = new ArrayList<>();
        for (int slot = 0; slot < tlb.getCapacity(); slot++) {
            Tlb.Entry entry = tlb.getEntry(slot);
            if (entry.isValid()) {
                tlbRows.add(new TlbRow(slot, entry.getVirtualPage(),
                        entry.getVirtualPage() << 12, entry.getFrame(),
                        entry.getLeafEntry(), entry.getLeafAddress()));
            }
        }
        snapshot = new Snapshot(processRows, selectedPid, runningPid,
                rootCr3, entries, tlbRows, tlb.getCurrentCr3(),
                tlb.isCr3Loaded(), tlb.getCapacity(), tlb.getHitCount(),
                tlb.getMissCount(), tlb.getFlushCount(),
                tlb.getEvictionCount(),
                loader.getFramePool() == null ? 0
                        : loader.getFramePool().getCapacity(),
                faultHandler == null ? ReplacementStrategy.FIFO
                        : faultHandler.getReplacementStrategy(),
                faultHandler == null ? 0L : faultHandler.getPageFaultCount());
        refreshCount++;
    }

    /** Returns the machine currently inspected by this model. */
    Loader getLoader() {
        return loader;
    }

    /**
     * Returns the snapshot published by the last {@link #refresh()}.
     *
     * @return the last published immutable snapshot
     */
    public Snapshot getSnapshot() {
        return snapshot;
    }

    /**
     * Counts every snapshot capture, including the initial one.
     *
     * @return how often this model has captured a snapshot
     */
    public long getRefreshCount() {
        return refreshCount;
    }

    private static Process findProcess(List<Process> processes, int pid) {
        for (Process process : processes) {
            if (process.getPid() == pid) {
                return process;
            }
        }
        return null;
    }

    private static List<EntryRow> readPageTree(PhysicalMemory memory,
            int cr3) {
        int directoryBase = cr3 & Mmu.FRAME_MASK;
        List<EntryRow> result = new ArrayList<>();
        for (int directory = 0; directory < ENTRIES_PER_TABLE; directory++) {
            int directoryAddress = directoryBase + directory * 4;
            int directoryEntry = readWord(memory, directoryAddress);
            String directoryId = "D:" + directoryAddress;
            result.add(new EntryRow(directoryId, ROOT_ID, directoryAddress,
                    directory << 22, directoryEntry, false,
                    directory, -1));
            if (directoryEntry == 0) {
                continue;
            }
            int tableBase = directoryEntry & Mmu.FRAME_MASK;
            for (int table = 0; table < ENTRIES_PER_TABLE; table++) {
                int leafAddress = tableBase + table * 4;
                int leafEntry = readWord(memory, leafAddress);
                result.add(new EntryRow("P:" + leafAddress, directoryId,
                        leafAddress, (directory << 22) | (table << 12),
                        leafEntry, true, directory, table));
            }
        }
        return List.copyOf(result);
    }

    private static int readWord(PhysicalMemory memory, int address) {
        if (address < 0 || address > memory.size() - 4) {
            return 0;
        }
        return memory.readWord(address);
    }

    /**
     * Changes one editable bit of a physical page-table entry. This
     * method deliberately leaves the TLB untouched; callers execute it
     * under the controller's write lock.
     *
     * @param loader  the machine to edit, not {@code null}
     * @param address the physical entry address, four-byte aligned
     * @param mask    one of P, R/W, U/S, A, D or the swapped bit
     * @param set     whether to set or clear the bit
     * @return the new entry value
     */
    public static int writeEntryBit(Loader loader, int address,
            int mask, boolean set) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        if (!isEditableBit(mask)) {
            throw new IllegalArgumentException(
                    "not an editable page-table bit: " + mask);
        }
        if ((address & 3) != 0 || address < 0
                || address > loader.getMemory().size() - 4) {
            throw new IllegalArgumentException(
                    "invalid page-table entry address: " + address);
        }
        int oldValue = loader.getMemory().readWord(address);
        int newValue = set ? oldValue | mask : oldValue & ~mask;
        loader.getMemory().writeWord(address, newValue);
        return newValue;
    }

    /**
     * Tests whether the memory laboratory offers a checkbox for a bit.
     *
     * @param mask the bit mask
     * @return whether the memory laboratory exposes this bit as a checkbox
     */
    public static boolean isEditableBit(int mask) {
        for (int editable : EDITABLE_BITS) {
            if (editable == mask) {
                return true;
            }
        }
        return false;
    }

    /** One immutable process-table row. */
    public static final class ProcessRow {
        private final int pid;
        private final ProcessState state;
        private final int exitCode;
        private final int faultVector;
        private final int cr3;
        private final long pageFaults;

        private ProcessRow(int pid, ProcessState state, int exitCode,
                int faultVector, int cr3, long pageFaults) {
            this.pid = pid;
            this.state = state;
            this.exitCode = exitCode;
            this.faultVector = faultVector;
            this.cr3 = cr3;
            this.pageFaults = pageFaults;
        }

        /**
         * Identifies the process this row belongs to.
         *
         * @return the process identifier
         */
        public int getPid() {
            return pid;
        }

        /**
         * Reports the lifecycle state at capture time.
         *
         * @return the lifecycle state
         */
        public ProcessState getState() {
            return state;
        }

        /**
         * Holds the code the process ended with.
         *
         * @return the exit code or fault-specific cause code
         */
        public int getExitCode() {
            return exitCode;
        }

        /**
         * Identifies the exception that terminated the process.
         *
         * @return the fault vector that ended the process, 0 for exit
         */
        public int getFaultVector() {
            return faultVector;
        }

        /**
         * Holds the base address of the process's page directory.
         *
         * @return the process's page-directory base
         */
        public int getCr3() {
            return cr3;
        }

        /**
         * Counts the vector-14 faults the Java handler served for this
         * address space.
         *
         * @return this address space's Java-handler vector-14 faults
         */
        public long getPageFaults() {
            return pageFaults;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof ProcessRow)) {
                return false;
            }
            ProcessRow row = (ProcessRow) other;
            return pid == row.pid && state == row.state
                    && exitCode == row.exitCode
                    && faultVector == row.faultVector && cr3 == row.cr3
                    && pageFaults == row.pageFaults;
        }

        @Override
        public int hashCode() {
            return Objects.hash(pid, state, exitCode, faultVector, cr3,
                    pageFaults);
        }
    }

    /** One immutable page-directory or page-table entry. */
    public static final class EntryRow {
        private final String id;
        private final String parentId;
        private final int physicalAddress;
        private final int virtualAddress;
        private final int value;
        private final boolean leaf;
        private final int directoryIndex;
        private final int tableIndex;

        private EntryRow(String id, String parentId, int physicalAddress,
                int virtualAddress, int value, boolean leaf,
                int directoryIndex, int tableIndex) {
            this.id = id;
            this.parentId = parentId;
            this.physicalAddress = physicalAddress;
            this.virtualAddress = virtualAddress;
            this.value = value;
            this.leaf = leaf;
            this.directoryIndex = directoryIndex;
            this.tableIndex = tableIndex;
        }

        /**
         * Provides the id used to look this node up in a snapshot.
         *
         * @return the stable tree-node id
         */
        public String getId() {
            return id;
        }

        /**
         * References the parent node of the page-tree representation.
         *
         * @return the parent node id
         */
        public String getParentId() {
            return parentId;
        }

        /**
         * Gives the physical address of this entry in RAM.
         *
         * @return the physical address of this entry
         */
        public int getPhysicalAddress() {
            return physicalAddress;
        }

        /**
         * Gives the virtual page base this entry represents.
         *
         * @return the virtual page base represented by this entry
         */
        public int getVirtualAddress() {
            return virtualAddress;
        }

        /**
         * Exposes the raw 32-bit entry as read from memory.
         *
         * @return the raw 32-bit entry
         */
        public int getValue() {
            return value;
        }

        /**
         * Distinguishes leaf PTEs from directory PDEs.
         *
         * @return true for a leaf PTE, false for a directory PDE
         */
        public boolean isLeaf() {
            return leaf;
        }

        /**
         * Reports the index within the page directory.
         *
         * @return the directory index
         */
        public int getDirectoryIndex() {
            return directoryIndex;
        }

        /**
         * Reports the index within the page table.
         *
         * @return the table index, -1 for a directory entry
         */
        public int getTableIndex() {
            return tableIndex;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof EntryRow)) {
                return false;
            }
            EntryRow row = (EntryRow) other;
            return physicalAddress == row.physicalAddress
                    && virtualAddress == row.virtualAddress
                    && value == row.value && leaf == row.leaf
                    && directoryIndex == row.directoryIndex
                    && tableIndex == row.tableIndex
                    && id.equals(row.id) && parentId.equals(row.parentId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, parentId, physicalAddress,
                    virtualAddress, value, leaf, directoryIndex, tableIndex);
        }
    }

    /** One immutable valid TLB entry. */
    public static final class TlbRow {
        private final int slot;
        private final int virtualPage;
        private final int virtualAddress;
        private final int frame;
        private final int leafEntry;
        private final int leafAddress;

        private TlbRow(int slot, int virtualPage, int virtualAddress,
                int frame, int leafEntry, int leafAddress) {
            this.slot = slot;
            this.virtualPage = virtualPage;
            this.virtualAddress = virtualAddress;
            this.frame = frame;
            this.leafEntry = leafEntry;
            this.leafAddress = leafAddress;
        }

        /**
         * Identifies the physical TLB slot this row was read from.
         *
         * @return the physical TLB slot
         */
        public int getSlot() {
            return slot;
        }

        /**
         * Holds the virtual page number of the cached translation.
         *
         * @return the virtual page number
         */
        public int getVirtualPage() {
            return virtualPage;
        }

        /**
         * Derives the virtual page base address.
         *
         * @return the virtual page base address
         */
        public int getVirtualAddress() {
            return virtualAddress;
        }

        /**
         * Holds the cached physical frame base.
         *
         * @return the cached physical frame base
         */
        public int getFrame() {
            return frame;
        }

        /**
         * Exposes the cached leaf page-table entry.
         *
         * @return the cached leaf entry
         */
        public int getLeafEntry() {
            return leafEntry;
        }

        /**
         * Points to the source leaf entry in memory.
         *
         * @return the physical address of the source leaf entry
         */
        public int getLeafAddress() {
            return leafAddress;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof TlbRow)) {
                return false;
            }
            TlbRow row = (TlbRow) other;
            return slot == row.slot && virtualPage == row.virtualPage
                    && virtualAddress == row.virtualAddress
                    && frame == row.frame && leafEntry == row.leafEntry
                    && leafAddress == row.leafAddress;
        }

        @Override
        public int hashCode() {
            return Objects.hash(slot, virtualPage, virtualAddress, frame,
                    leafEntry, leafAddress);
        }
    }

    /** A complete immutable memory-laboratory snapshot. */
    public static final class Snapshot {
        private final List<ProcessRow> processes;
        private final int selectedPid;
        private final int runningPid;
        private final int rootCr3;
        private final List<EntryRow> entries;
        private final List<TlbRow> tlbEntries;
        private final int tlbCr3;
        private final boolean tlbCr3Loaded;
        private final int tlbCapacity;
        private final long hits;
        private final long misses;
        private final long flushes;
        private final long evictions;
        private final int frameCount;
        private final ReplacementStrategy replacementStrategy;
        private final long totalPageFaults;

        private Snapshot(List<ProcessRow> processes, int selectedPid,
                int runningPid, int rootCr3, List<EntryRow> entries,
                List<TlbRow> tlbEntries, int tlbCr3, boolean tlbCr3Loaded,
                int tlbCapacity, long hits, long misses, long flushes,
                long evictions, int frameCount,
                ReplacementStrategy replacementStrategy,
                long totalPageFaults) {
            this.processes = List.copyOf(processes);
            this.selectedPid = selectedPid;
            this.runningPid = runningPid;
            this.rootCr3 = rootCr3;
            this.entries = List.copyOf(entries);
            this.tlbEntries = List.copyOf(tlbEntries);
            this.tlbCr3 = tlbCr3;
            this.tlbCr3Loaded = tlbCr3Loaded;
            this.tlbCapacity = tlbCapacity;
            this.hits = hits;
            this.misses = misses;
            this.flushes = flushes;
            this.evictions = evictions;
            this.frameCount = frameCount;
            this.replacementStrategy = replacementStrategy;
            this.totalPageFaults = totalPageFaults;
        }

        /**
         * Lists every process known at capture time.
         *
         * @return all process rows, oldest first
         */
        public List<ProcessRow> getProcesses() {
            return processes;
        }

        /**
         * Identifies the process whose page tree is shown.
         *
         * @return the selected process identifier, 0 for none
         */
        public int getSelectedPid() {
            return selectedPid;
        }

        /**
         * Identifies the process running at capture time.
         *
         * @return the running process identifier, 0 for none
         */
        public int getRunningPid() {
            return runningPid;
        }

        /**
         * Holds the page-directory base of the selected process.
         *
         * @return the selected process's page-directory base
         */
        public int getRootCr3() {
            return rootCr3;
        }

        /**
         * Lists the page-tree rows of the selected process.
         *
         * @return the entries of the selected page tree
         */
        public List<EntryRow> getEntries() {
            return entries;
        }

        /**
         * Finds the process row matching the selected pid.
         *
         * @return the selected process row, or {@code null}
         */
        public ProcessRow getSelectedProcess() {
            for (ProcessRow process : processes) {
                if (process.pid == selectedPid) {
                    return process;
                }
            }
            return null;
        }

        /**
         * Looks up an entry by its stable tree-node id.
         *
         * @param id the entry node id
         * @return the entry, or {@code null} if it is not in this snapshot
         */
        public EntryRow findEntry(String id) {
            for (EntryRow entry : entries) {
                if (entry.id.equals(id)) {
                    return entry;
                }
            }
            return null;
        }

        /**
         * Lists the valid TLB rows captured at refresh time.
         *
         * @return the valid TLB rows in slot order
         */
        public List<TlbRow> getTlbEntries() {
            return tlbEntries;
        }

        /**
         * Identifies the address space the TLB contents belong to.
         *
         * @return the CR3 the current TLB belongs to
         */
        public int getTlbCr3() {
            return tlbCr3;
        }

        /**
         * Reports whether any CR3 has been loaded into the TLB yet.
         *
         * @return whether the TLB has seen a CR3 yet
         */
        public boolean isTlbCr3Loaded() {
            return tlbCr3Loaded;
        }

        /**
         * Reports the configured number of TLB slots.
         *
         * @return the TLB capacity
         */
        public int getTlbCapacity() {
            return tlbCapacity;
        }

        /**
         * Counts the TLB cache hits since the last reset.
         *
         * @return the number of cache hits
         */
        public long getHits() {
            return hits;
        }

        /**
         * Counts the TLB cache misses since the last reset.
         *
         * @return the number of cache misses
         */
        public long getMisses() {
            return misses;
        }

        /**
         * Computes the hit rate from the captured counters.
         *
         * @return the hit rate from 0.0 to 1.0, 0 without lookups
         */
        public double getHitRate() {
            long lookups = hits + misses;
            return lookups == 0 ? 0.0 : (double) hits / lookups;
        }

        /**
         * Counts the TLB flushes since the last reset.
         *
         * @return the number of flushes
         */
        public long getFlushes() {
            return flushes;
        }

        /**
         * Counts the TLB evictions since the last reset.
         *
         * @return the number of TLB evictions
         */
        public long getEvictions() {
            return evictions;
        }

        /**
         * Reports the configured frame-pool capacity.
         *
         * @return the physical frame-pool capacity, 0 when disabled
         */
        public int getFrameCount() {
            return frameCount;
        }

        /**
         * Names the active Java page-replacement strategy.
         *
         * @return the active Java replacement strategy
         */
        public ReplacementStrategy getReplacementStrategy() {
            return replacementStrategy;
        }

        /**
         * Totals the Java-handler vector-14 faults of all address spaces.
         *
         * @return the global total of Java-handler vector-14 faults
         */
        public long getTotalPageFaults() {
            return totalPageFaults;
        }
    }
}
