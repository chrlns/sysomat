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

import pub.source.sysomat.machine.MemoryBus;
import pub.source.sysomat.machine.MemoryRangeException;
import pub.source.sysomat.machine.cpu.DoubleFaultException;
import pub.source.sysomat.machine.cpu.PageFaultException;
import java.util.ArrayList;
import java.util.List;

/**
 * The two-level paging unit of AGENTS.md section 4.4, shaped like the
 * 80386: 4 KiB pages, 4-byte entries, page directory at {@code cr3}
 * with 1024 entries, each pointing at a page table with 1024 entries.
 *
 * <p>Entry bits: P (0), R/W (1), U/S (2), A (5), D (6); the frame
 * address occupies bits 31-12. A swapped-out page has P=0, bit 9 set
 * and the swap slot in bits 31-12; this unit treats it as not present
 * (the swap device follows in task T3.3). Device MMIO regions are mapped
 * like RAM: the entry's frame field holds the device address, so the
 * U/S and R/W bits protect devices uniformly.</p>
 *
 * <p>Ring 0 ignores the R/W bit, like the 80386. A successful page walk
 * sets A in both the directory and leaf entries; writing sets D in the
 * leaf entry. Clearing A bits requires flushing the TLB
 * (task T3.2). The walk reads and updates page tables through the given bus
 * without emitting CPU events, like instruction fetch. A readable entry
 * with P=0 or a protection violation remains a {@link PageFaultException};
 * an unreadable entry or an A/D update that cannot be written is a
 * T386-SX paging-infrastructure failure and raises {@link DoubleFaultException}.</p>
 *
 * <p>Translations are cached in the fully associative {@link Tlb} with
 * FIFO replacement (default 16 entries); a hit answers protection and
 * translation without a walk, and a cr3 change flushes the cache. See
 * {@code docs/ISA.md} section 7.</p>
 *
 * <p>Simplifications compared to the 80386: the leaf entry alone decides
 * U/S and R/W (directory entries only need P), and there is no PWT/PCD
 * caching control.</p>
 */
public class Mmu {

    /** The page size in bytes. */
    public static final int PAGE_SIZE = 4096;

    /** The bits of a frame address (31-12). */
    public static final int FRAME_MASK = 0xFFFFF000;

    /** The offset bits within a page (11-0). */
    public static final int OFFSET_MASK = 0xFFF;

    /** Entry bit: present. */
    public static final int ENTRY_PRESENT = 1;
    /** Entry bit: writable (ignored by ring 0). */
    public static final int ENTRY_RW = 1 << 1;
    /** Entry bit: user page (accessible from ring 3). */
    public static final int ENTRY_US = 1 << 2;
    /** Entry bit: accessed. */
    public static final int ENTRY_ACCESSED = 1 << 5;
    /** Entry bit: dirty. */
    public static final int ENTRY_DIRTY = 1 << 6;
    /** Entry bit: the page sits in the swap device (P=0 pages). */
    public static final int ENTRY_SWAPPED = 1 << 9;

    private static final int ENTRIES_PER_TABLE = 1024;

    private final MemoryBus pageTableBus;
    private final Tlb tlb;

    /**
     * Creates an MMU with the default TLB capacity.
     *
     * @param pageTableBus the bus the page tables are read and updated
     *            through; it serves physical addresses; never
     *            {@code null}
     */
    public Mmu(MemoryBus pageTableBus) {
        this(pageTableBus, Tlb.DEFAULT_CAPACITY);
    }

    /**
     * Creates an MMU with the given TLB capacity.
     *
     * @param pageTableBus the bus the page tables are read and updated
     *            through; it serves physical addresses; never
     *            {@code null}
     * @param tlbCapacity  the number of TLB entries
     */
    public Mmu(MemoryBus pageTableBus, int tlbCapacity) {
        if (pageTableBus == null) {
            throw new IllegalArgumentException("page table bus must not be null");
        }
        this.pageTableBus = pageTableBus;
        this.tlb = new Tlb(tlbCapacity);
    }

    /**
     * The translation lookaside buffer of this MMU.
     *
     * @return the translation lookaside buffer, for counters, listeners
     *         and miss injection
     */
    public Tlb getTlb() {
        return tlb;
    }

    /**
     * Translates one byte of a virtual address. A successful page walk
     * updates the A bits of its directory and leaf entries and the D bit
     * of its leaf entry.
     *
     * @param virtualAddress the virtual address of the byte
     * @param cpl            the current privilege level, 0 or 3
     * @param cr3            the page directory base (physical)
     * @param write          true for a write access
     * @return the physical address of the byte
     * @throws PageFaultException if the page is not present or the
     *             access violates U/S or R/W
     * @throws DoubleFaultException if a page-table entry cannot be read
     *             or updated, or the table pointer is invalid
     */
    public int translateAddress(int virtualAddress, int cpl, int cr3, boolean write) {
        int offset = virtualAddress & OFFSET_MASK;
        Tlb.Entry cached = tlb.lookup(virtualAddress >>> 12, cr3);
        if (cached != null) {
            int cachedLeaf = cached.getLeafEntry();
            if (cpl == 3 && (cachedLeaf & ENTRY_US) == 0) {
                throw protection(virtualAddress, cpl, write,
                        "kernel page accessed from ring 3");
            }
            if (write && cpl != 0 && (cachedLeaf & ENTRY_RW) == 0) {
                throw protection(virtualAddress, cpl, write,
                        "read-only page written from ring 3");
            }
            if (write && (cachedLeaf & ENTRY_DIRTY) == 0) {
                // The cached D bit is clear: write D back to the page
                // table, like the walk on a miss would.
                int updatedLeaf = cachedLeaf | ENTRY_DIRTY;
                writeEntry(cached.getLeafAddress(), updatedLeaf, virtualAddress,
                        "page table entry");
                cached.setLeafEntry(updatedLeaf);
            }
            return cached.getFrame() | offset;
        }
        // Miss: walk the page tables, update A/D and cache the result.
        // Low CR3 bits are normalized deliberately (issue #12); an
        // unreadable resulting directory/table pointer is an
        // infrastructure failure, not a new reserved-bit rule.
        int directoryBase = cr3 & FRAME_MASK;
        int directoryAddress = directoryBase
                + ((virtualAddress >>> 22) & 0x3FF) * 4;
        int directoryEntry = readEntry(directoryAddress,
                virtualAddress, "page directory entry");
        if ((directoryEntry & ENTRY_PRESENT) == 0) {
            throw notPresent(virtualAddress, cpl, write, "no page directory entry");
        }
        int tableBase = directoryEntry & FRAME_MASK;
        int leafAddress = tableBase + ((virtualAddress >>> 12) & 0x3FF) * 4;
        int leafEntry = readEntry(leafAddress, virtualAddress, "page table entry");
        if ((leafEntry & ENTRY_PRESENT) == 0) {
            throw notPresent(virtualAddress, cpl, write, "page not present");
        }
        if (cpl == 3 && (leafEntry & ENTRY_US) == 0) {
            throw protection(virtualAddress, cpl, write, "kernel page accessed from ring 3");
        }
        if (write && cpl != 0 && (leafEntry & ENTRY_RW) == 0) {
            throw protection(virtualAddress, cpl, write, "read-only page written from ring 3");
        }
        // The 80386 marks both levels accessed during a page walk. D is
        // only defined for the leaf entry.
        if ((directoryEntry & ENTRY_ACCESSED) == 0) {
            directoryEntry |= ENTRY_ACCESSED;
            writeEntry(directoryAddress, directoryEntry, virtualAddress,
                    "page directory entry");
        }
        if ((leafEntry & ENTRY_ACCESSED) == 0) {
            leafEntry |= ENTRY_ACCESSED;
            writeEntry(leafAddress, leafEntry, virtualAddress, "page table entry");
        }
        if (write && (leafEntry & ENTRY_DIRTY) == 0) {
            leafEntry |= ENTRY_DIRTY;
            writeEntry(leafAddress, leafEntry, virtualAddress, "page table entry");
        }
        tlb.insert(virtualAddress >>> 12, leafEntry & FRAME_MASK, leafEntry, leafAddress);
        return (leafEntry & FRAME_MASK) | offset;
    }

    /**
     * The reverse translation for debugging: all virtual page base
     * addresses of the given page directory whose present leaf entry
     * maps to the given physical page (AGENTS.md task T3.1: physical to
     * virtual delivers all hits).
     *
     * @param physicalAddress any address inside the physical page
     * @param cr3             the page directory base (physical)
     * @return the virtual page base addresses, in ascending order
     */
    public List<Integer> findVirtualPages(int physicalAddress, int cr3) {
        int frame = physicalAddress & FRAME_MASK;
        List<Integer> result = new ArrayList<>();
        int directoryBase = cr3 & FRAME_MASK;
        for (int directory = 0; directory < ENTRIES_PER_TABLE; directory++) {
            int directoryEntry = pageTableBus.readWord(directoryBase + directory * 4);
            if ((directoryEntry & ENTRY_PRESENT) == 0) {
                continue;
            }
            int tableBase = directoryEntry & FRAME_MASK;
            for (int table = 0; table < ENTRIES_PER_TABLE; table++) {
                int leafEntry = pageTableBus.readWord(tableBase + table * 4);
                if ((leafEntry & ENTRY_PRESENT) != 0
                        && (leafEntry & FRAME_MASK) == frame) {
                    result.add((directory << 22) | (table << 12));
                }
            }
        }
        return result;
    }

    /**
     * Reads one page-table entry and classifies a bus failure as a
     * paging-infrastructure #DF. A readable P=0 entry is handled by the
     * caller as an ordinary #PF instead.
     */
    private int readEntry(int address, int virtualAddress, String entryKind) {
        try {
            return pageTableBus.readWord(address);
        } catch (MemoryRangeException fault) {
            throw infrastructure("read", entryKind, address, virtualAddress, fault);
        }
    }

    /** Writes one A/D update with the same infrastructure classification. */
    private void writeEntry(int address, int value, int virtualAddress,
            String entryKind) {
        try {
            pageTableBus.writeWord(address, value);
        } catch (MemoryRangeException fault) {
            throw infrastructure("write", entryKind, address, virtualAddress, fault);
        }
    }

    private static DoubleFaultException infrastructure(String operation,
            String entryKind, int address, int virtualAddress,
            MemoryRangeException cause) {
        return new DoubleFaultException("paging infrastructure failure during "
                + operation + " of " + entryKind + " at physical 0x"
                + Integer.toHexString(address) + " for virtual 0x"
                + Integer.toHexString(virtualAddress) + ": " + cause.getMessage(),
                cause);
    }

    private static PageFaultException notPresent(int virtualAddress, int cpl,
            boolean write, String reason) {
        return new PageFaultException(errorCode(false, write, cpl), virtualAddress,
                reason + ": 0x" + Integer.toHexString(virtualAddress));
    }

    private static PageFaultException protection(int virtualAddress, int cpl,
            boolean write, String reason) {
        return new PageFaultException(errorCode(true, write, cpl), virtualAddress,
                reason + ": 0x" + Integer.toHexString(virtualAddress));
    }

    /**
     * The #PF error code of AGENTS.md section 4.3: bit 0 protection
     * violation (else not present), bit 1 write access, bit 2 from ring 3.
     *
     * @param protectionViolation true for a protection violation, false
     *            for a not-present page
     * @param write               true for a write access
     * @param cpl                 the current privilege level, 0 or 3
     * @return the 32-bit #PF error code
     */
    static int errorCode(boolean protectionViolation, boolean write, int cpl) {
        int code = 0;
        if (protectionViolation) {
            code |= 1;
        }
        if (write) {
            code |= 2;
        }
        if (cpl == 3) {
            code |= 4;
        }
        return code;
    }
}