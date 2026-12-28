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
package pub.source.sysomat.lang;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.mmu.Mmu;

/** Tests for the user-shared page and its atomic instruction boundary. */
class SharedMemoryTest {

    private static final int RAM = 4 * 1024 * 1024;

    private final Assembler assembler = new Assembler();

    private Program program(int sharedValue) throws AssemblerException {
        return assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "privateValue:",
                "    dd 11",
                "section .shared",
                "sharedValue:",
                "    dd " + sharedValue));
    }

    private Program privateProgram() throws AssemblerException {
        return assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80"));
    }

    private static int physicalAddress(Loader loader, Process process,
            int virtualAddress) {
        int cr3 = process.getContext().getCr3();
        loader.getMmu().getTlb().reload(cr3);
        return loader.getMmu().translateAddress(virtualAddress, 3, cr3, false);
    }

    @Test
    void sharedSegmentSurvivesAssemblerAndBinaryRoundTrips() throws Exception {
        Program program = program(42);
        Segment shared = program.getSegment(".shared");
        assertEquals(Loader.SHARED_VA, shared.getVirtualAddress());
        assertEquals(Segment.FLAG_WRITABLE | Segment.FLAG_SHARED, shared.getFlags());
        assertArrayEquals(new byte[] {42, 0, 0, 0}, shared.getData());

        Program binary = BinaryFormat.read(BinaryFormat.write(program));
        Segment restored = null;
        for (Segment segment : binary.getSegments()) {
            if ((segment.getFlags() & Segment.FLAG_SHARED) != 0) {
                restored = segment;
            }
        }
        assertNotNull(restored);
        assertEquals(shared.getVirtualAddress(), restored.getVirtualAddress());
        assertEquals(shared.getFlags(), restored.getFlags());
        assertArrayEquals(shared.getData(), restored.getData());
        assertThrows(IllegalArgumentException.class, () -> program.relocate(0));
        assertThrows(AssemblerException.class, () -> assembler.assemble(
                "section .shared\n    nop"));
    }

    @Test
    void sharedPageIsCommonAndPrivateDataStaysPrivate() throws Exception {
        Loader loader = new Loader(RAM);
        Process first = loader.load(program(42));
        int sharedFrame = loader.getSharedUserFrame();
        assertTrue(sharedFrame >= 0);
        loader.getMemory().writeWord(sharedFrame, 99);
        Process second = loader.createProcess(program(42));

        assertEquals(99, loader.getMemory().readWord(sharedFrame),
                "creating another process does not reinitialize shared data");
        int sharedAddress = Loader.SHARED_VA;
        assertEquals(physicalAddress(loader, first, sharedAddress),
                physicalAddress(loader, second, sharedAddress));
        int privateAddress = loader.getRetainedPrograms().get(0)
                .getSymbols().get("privateValue");
        assertNotEquals(physicalAddress(loader, first, privateAddress),
                physicalAddress(loader, second, privateAddress));
    }

    @Test
    void mismatchedLateAndOverlappingDeclarationsAreRejected() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(program(42));
        int allocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> tables = loader.getSharedTablesCopy();
        assertThrows(IllegalArgumentException.class,
                () -> loader.createProcess(program(43)));
        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertEquals(tables, loader.getSharedTablesCopy());

        Loader late = new Loader(RAM);
        late.load(privateProgram());
        assertThrows(IllegalArgumentException.class,
                () -> late.createProcess(program(42)));

        Program overlap = new Program(List.of(
                new Segment(".text", Loader.TEXT_VA,
                        Segment.FLAG_EXECUTABLE, new byte[16]),
                new Segment(".data", Loader.SHARED_VA,
                        Segment.FLAG_WRITABLE, new byte[4]),
                new Segment(".shared", Loader.SHARED_VA,
                        Segment.FLAG_WRITABLE | Segment.FLAG_SHARED, new byte[4])),
                Loader.TEXT_VA, Map.of(), Listing.empty());
        Loader invalid = new Loader(RAM);
        assertThrows(IllegalArgumentException.class, () -> invalid.load(overlap));
        assertEquals(-1, invalid.getSharedUserFrame(),
                "layout validation happens before shared-frame allocation");
    }

    @Test
    void sharedStateSurvivesMachineAndSessionSnapshots() throws Exception {
        for (boolean session : new boolean[] {false, true}) {
            Loader loader = new Loader(RAM);
            loader.load(program(42));
            loader.createProcess(program(42));
            loader.getMemory().writeWord(loader.getSharedUserFrame(), 99);
            byte[] image = session ? MachineSnapshot.saveForSession(loader)
                    : MachineSnapshot.save(loader);

            Loader restored = MachineSnapshot.restore(image);
            assertEquals(99, restored.getMemory().readWord(
                    restored.getSharedUserFrame()));
            assertArrayEquals(new byte[] {42, 0, 0, 0},
                    restored.getSharedUserSegment().getData());
            restored.createProcess(program(42));
            assertEquals(99, restored.getMemory().readWord(
                    restored.getSharedUserFrame()));
            assertThrows(IllegalArgumentException.class,
                    () -> restored.createProcess(program(43)));
        }
    }

    @Test
    void snapshotValidationRejectsUnexpectedSharedMappings() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(program(42));
        Loader restored = MachineSnapshot.restore(MachineSnapshot.save(loader));
        assertThrows(IllegalArgumentException.class,
                () -> restored.restoreSharedUserState(-1, null));

        int directoryIndex = (Loader.SHARED_VA >>> 22) & 0x3FF;
        int table = restored.getSharedTablesCopy().get(directoryIndex);
        restored.getMemory().writeWord(table + 4,
                0x1000 | Mmu.ENTRY_PRESENT | Mmu.ENTRY_RW | Mmu.ENTRY_US);
        assertThrows(IllegalArgumentException.class,
                () -> restored.restoreSharedUserState(
                        restored.getSharedUserFrame(),
                        restored.getSharedUserSegment()));
    }

    @Test
    void sharedSegmentSurvivesSessionPoolRebuild() throws Exception {
        Loader loader = new Loader(RAM, 1024, BootInfo.DEFAULT_MAX_PROCESSES,
                2 * Mmu.PAGE_SIZE);
        loader.load(program(42));
        Loader restored = MachineSnapshot.restore(
                MachineSnapshot.saveForSession(loader));

        Loader rebuilt = restored.rebuildWithFramePool(2, ReplacementStrategy.FIFO);

        assertTrue(rebuilt.getSharedUserFrame() >= 0);
        assertEquals(42, rebuilt.getMemory().readWord(
                rebuilt.getSharedUserFrame()));
    }

    @Test
    void xchgSharedMemoryIsAtomicWithinOneLogicalInstruction() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    xchg eax, [ebx]",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .shared",
                "sharedValue:",
                "    dd 0"));
        Loader loader = new Loader(RAM);
        loader.load(program);
        loader.getRegisters().setEax(0xAA);
        loader.getRegisters().setEbx(Loader.SHARED_VA);
        loader.getRegisters().setEflags(loader.getRegisters().getEflags()
                | Registers.FLAG_IF);
        loader.getTimer().setReload(1);
        loader.getTimer().setCounter(1);
        loader.getTimer().setEnabled(true);
        EventLog log = new EventLog();
        log.attach(loader.getCpu());

        loader.getCpu().step();

        assertEquals(0, loader.getRegisters().getEax());
        assertEquals(0xAA, loader.getMemory().readWord(
                loader.getSharedUserFrame()));
        assertEquals(List.of(
                "read [D0000000] size=4 value=00000000",
                "write [D0000000] size=4 00000000 -> 000000AA",
                "reg EAX 000000AA -> 00000000",
                "reg EIP 00400000 -> 00400010"), log.getTexts());
        for (EventLog.Entry entry : log.getEntries()) {
            assertEquals(0, entry.getLogicalTime());
        }

        loader.getCpu().step();

        assertTrue(log.size() > 4);
        assertEquals(1, log.getEntries().get(4).getLogicalTime(),
                "the timer interrupt is delivered only after the XCHG step");
    }
}
