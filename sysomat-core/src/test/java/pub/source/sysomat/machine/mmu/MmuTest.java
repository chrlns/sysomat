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
package pub.source.sysomat.machine.mmu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.DoubleFaultException;
import pub.source.sysomat.machine.cpu.PageFaultException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the paging unit of task T3.1 (AGENTS.md section 4.4):
 * translation, #PF error codes, U/S and R/W including the ring-0
 * behaviour, the A/D bits and the reverse lookup.
 */
class MmuTest {

    /** Physical base of the page directory. */
    private static final int PD = 0x3000;
    /** Physical base of the second page directory, for the flush test. */
    private static final int PD2 = 0x5000;
    /** Physical base of the page table. */
    private static final int PT = 0x4000;
    /** A virtual page used by the tests. */
    private static final int VIRT = 0x00400000;
    /** A physical page used by the tests. */
    private static final int PHYS = 0x1000;

    private PhysicalMemory memory;
    private Mmu mmu;

    @BeforeEach
    void setUpMmu() {
        memory = new PhysicalMemory(64 * 1024);
        mmu = new Mmu(memory);
    }

    @Test
    void translatesPresentPage() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        assertEquals(PHYS + 0x123, mmu.translateAddress(VIRT + 0x123, 0, PD, false));
        assertEquals(PHYS + 0xFFF, mmu.translateAddress(VIRT + 0xFFF, 3, PD, false),
                "ring 3 may read a user page");
    }

    @Test
    void missingDirectoryEntryFaultsAsNotPresent() {
        PageFaultException fault = assertThrows(PageFaultException.class,
                () -> mmu.translateAddress(VIRT, 0, PD, false));
        assertEquals(14, fault.getVector());
        assertEquals(0, fault.getErrorCode(), "read from ring 0, not present");
        assertEquals(VIRT, fault.getFaultAddress());
    }

    @Test
    void missingLeafEntryFaultsAsNotPresent() {
        // directory present, leaf not present
        memory.writeWord(PD + ((VIRT >>> 22) & 0x3FF) * 4, PT | Mmu.ENTRY_PRESENT);
        PageFaultException fault = assertThrows(PageFaultException.class,
                () -> mmu.translateAddress(VIRT, 3, PD, true));
        assertEquals(6, fault.getErrorCode(), "write from ring 3: bits 1 and 2");
    }

    @Test
    void unreadableDirectoryRaisesDoubleFault() {
        DoubleFaultException fault = assertThrows(DoubleFaultException.class,
                () -> mmu.translateAddress(VIRT, 0, 0x20000, false));

        assertEquals(8, fault.getVector());
        assertEquals(0, fault.getErrorCode());
    }

    @Test
    void unreadablePageTableRaisesDoubleFault() {
        memory.writeWord(PD + ((VIRT >>> 22) & 0x3FF) * 4,
                0x20000 | Mmu.ENTRY_PRESENT);

        DoubleFaultException fault = assertThrows(DoubleFaultException.class,
                () -> mmu.translateAddress(VIRT, 0, PD, false));

        assertEquals(8, fault.getVector());
        assertEquals(0, fault.getErrorCode());
    }

    @Test
    void kernelPageFromRing3FaultsAsProtectionViolation() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW); // no U/S
        PageFaultException fault = assertThrows(PageFaultException.class,
                () -> mmu.translateAddress(VIRT, 3, PD, false));
        assertEquals(5, fault.getErrorCode(),
                "read from ring 3: protection (bit 0) and ring (bit 2)");
        // ring 0 may read the same page
        assertEquals(PHYS, mmu.translateAddress(VIRT, 0, PD, false));
    }

    @Test
    void readOnlyPageWriteFromRing3Faults() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US); // no R/W
        PageFaultException fault = assertThrows(PageFaultException.class,
                () -> mmu.translateAddress(VIRT, 3, PD, true));
        assertEquals(7, fault.getErrorCode(),
                "write from ring 3: protection, write and ring bits");
        assertEquals(PHYS, mmu.translateAddress(VIRT, 3, PD, false),
                "reading a read-only user page works");
    }

    @Test
    void ring0IgnoresReadWriteBit() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US); // no R/W
        assertEquals(PHYS, mmu.translateAddress(VIRT, 0, PD, true),
                "ring 0 writes read-only pages, like the 80386");
    }

    @Test
    void readSetsAccessedBit() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mmu.translateAddress(VIRT, 0, PD, false);
        int directory = directoryEntry();
        int leaf = leafEntry();
        assertTrue((directory & Mmu.ENTRY_ACCESSED) != 0,
                "directory A bit set");
        assertTrue((leaf & Mmu.ENTRY_ACCESSED) != 0, "leaf A bit set");
        assertTrue((directory & Mmu.ENTRY_DIRTY) == 0,
                "directory D bit untouched");
        assertTrue((leaf & Mmu.ENTRY_DIRTY) == 0, "leaf D bit untouched");
    }

    @Test
    void writeSetsAccessedAndDirtyBits() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mmu.translateAddress(VIRT, 0, PD, true);
        int directory = directoryEntry();
        int leaf = leafEntry();
        assertTrue((directory & Mmu.ENTRY_ACCESSED) != 0,
                "directory A bit set");
        assertTrue((leaf & Mmu.ENTRY_ACCESSED) != 0, "leaf A bit set");
        assertTrue((directory & Mmu.ENTRY_DIRTY) == 0,
                "directory D bit remains undefined and untouched");
        assertTrue((leaf & Mmu.ENTRY_DIRTY) != 0, "leaf D bit set");
    }

    @Test
    void directoryAccessedBitIsUpdatedIndependentlyOfLeaf() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        int leafAddress = PT + ((VIRT >>> 12) & 0x3FF) * 4;
        memory.writeWord(leafAddress,
                memory.readWord(leafAddress) | Mmu.ENTRY_ACCESSED);

        mmu.translateAddress(VIRT, 0, PD, false);

        assertTrue((directoryEntry() & Mmu.ENTRY_ACCESSED) != 0,
                "directory A bit set although leaf A was already set");
    }

    @Test
    void swappedPageFaultsAsNotPresent() {
        // P=0, bit 9 set, swap slot 7 in bits 31-12
        map(VIRT, 0x7 << 12, Mmu.ENTRY_SWAPPED);
        PageFaultException fault = assertThrows(PageFaultException.class,
                () -> mmu.translateAddress(VIRT, 0, PD, false));
        assertEquals(0, fault.getErrorCode(), "not present, ring 0 read");
    }

    @Test
    void reverseLookupDeliversAllHits() {
        // Two virtual pages map to the same physical page.
        map(0x00400000, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US);
        map(0x00401000, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US);
        List<Integer> hits = mmu.findVirtualPages(PHYS + 0x50, PD);
        assertEquals(List.of(0x00400000, 0x00401000), hits,
                "all virtual pages of the frame, ascending");
        assertEquals(List.of(), mmu.findVirtualPages(0x2000, PD),
                "an unmapped frame has no hits");
    }

    @Test
    void constructorRejectsNull() {
        assertThrows(IllegalArgumentException.class, () -> new Mmu(null));
    }

    // --- TLB integration (task T3.2) ---

    @Test
    void secondTranslationOfAPageHitsTheTlb() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mmu.translateAddress(VIRT, 0, PD, false);
        mmu.translateAddress(VIRT + 0x100, 0, PD, false);
        assertEquals(1, mmu.getTlb().getMissCount());
        assertEquals(1, mmu.getTlb().getHitCount());
    }

    @Test
    void staleEntryRemainsEffectiveUntilCr3Changes() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mmu.translateAddress(VIRT, 0, PD, false); // miss, caches the leaf
        // software clears the A bit behind the TLB's back
        int leafAddress = PT + ((VIRT >>> 12) & 0x3FF) * 4;
        memory.writeWord(leafAddress,
                memory.readWord(leafAddress) & ~Mmu.ENTRY_ACCESSED);
        // the hit serves from the stale entry: A is not written back
        mmu.translateAddress(VIRT, 0, PD, false);
        assertEquals(0, memory.readWord(leafAddress) & Mmu.ENTRY_ACCESSED,
                "the stale TLB entry masks the cleared A bit");
        assertEquals(1, mmu.getTlb().getHitCount());
        // a new cr3 flushes; the walk sets A again
        memory.writeWord(PD2 + ((VIRT >>> 22) & 0x3FF) * 4,
                PT | Mmu.ENTRY_PRESENT);
        mmu.translateAddress(VIRT, 0, PD2, false);
        assertEquals(1, mmu.getTlb().getFlushCount());
        assertEquals(Mmu.ENTRY_ACCESSED,
                memory.readWord(leafAddress) & Mmu.ENTRY_ACCESSED,
                "the walk after the flush sets A again");
    }

    @Test
    void writeHitWritesTheDirtyBitBack() {
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_US); // no R/W: ring 0 writes
        mmu.translateAddress(VIRT, 0, PD, false); // miss: read, D stays clear
        int leafAddress = PT + ((VIRT >>> 12) & 0x3FF) * 4;
        assertEquals(0, memory.readWord(leafAddress) & Mmu.ENTRY_DIRTY);
        mmu.translateAddress(VIRT, 0, PD, true); // hit: D written back
        assertEquals(Mmu.ENTRY_DIRTY,
                memory.readWord(leafAddress) & Mmu.ENTRY_DIRTY,
                "the hit writes D back to the page table");
    }

    @Test
    void capacityEvictsTheOldestPage() {
        Mmu small = new Mmu(memory, 2);
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        map(VIRT + 0x1000, 0x5000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        map(VIRT + 0x2000, 0x6000, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        small.translateAddress(VIRT, 0, PD, false); // miss, fills slot 0
        small.translateAddress(VIRT + 0x1000, 0, PD, false); // miss, fills slot 1
        small.translateAddress(VIRT + 0x2000, 0, PD, false); // evicts VIRT
        assertEquals(1, small.getTlb().getEvictionCount());
        // unmap the evicted page: only a miss can reveal the eviction
        memory.writeWord(PT + ((VIRT >>> 12) & 0x3FF) * 4, 0);
        assertThrows(PageFaultException.class,
                () -> small.translateAddress(VIRT, 0, PD, false),
                "the evicted page walks and faults");
        // the surviving page still hits
        small.translateAddress(VIRT + 0x1000, 0, PD, false);
        assertEquals(1, small.getTlb().getHitCount());
    }

    @Test
    void nonPresentPagesAreNeverCached() {
        assertThrows(PageFaultException.class,
                () -> mmu.translateAddress(VIRT, 0, PD, false), "not present faults");
        assertEquals(0, mmu.getTlb().snapshot().size(), "nothing cached");
        map(VIRT, PHYS, Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        mmu.translateAddress(VIRT, 0, PD, false); // now it maps
        assertEquals(1, mmu.getTlb().snapshot().size());
    }

    // --- helpers ---

    /**
     * Maps one virtual page to a physical page and builds the directory
     * and table entries for it.
     */
    private void map(int virtualBase, int physicalBase, int leafFlags) {
        memory.writeWord(PD + ((virtualBase >>> 22) & 0x3FF) * 4,
                PT | Mmu.ENTRY_PRESENT);
        memory.writeWord(PT + ((virtualBase >>> 12) & 0x3FF) * 4,
                physicalBase | leafFlags);
    }

    private int directoryEntry() {
        return memory.readWord(PD + ((VIRT >>> 22) & 0x3FF) * 4);
    }

    private int leafEntry() {
        return memory.readWord(PT + ((VIRT >>> 12) & 0x3FF) * 4);
    }
}