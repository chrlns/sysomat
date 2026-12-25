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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import pub.source.sysomat.machine.mmu.Mmu;

/** Acceptance tests for issue #8: isolated, atomic kernel-module lifetime. */
class LoaderKernelModuleIsolationTest {

    private static final int RAM = 4 * 1024 * 1024;

    private final Assembler assembler = new Assembler();

    private Loader boot() throws AssemblerException {
        Loader loader = new Loader(RAM);
        loader.load(assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80")));
        return loader;
    }

    /** A module with absolute data, a relative call and numeric constants. */
    private Program module() throws AssemblerException {
        return assembler.assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    mov eax, [value]",
                "    call helper",
                "    ret",
                "helper:",
                "    inc eax",
                "    ret",
                "MMIO equ 0xF0001000",
                "NUM equ 7",
                "section .data",
                "value:",
                "    dd 41",
                "pointer:",
                "    dd value"));
    }

    @Test
    void sameImageInstallsTwiceWithIndependentRelocatedState() throws Exception {
        Loader loader = boot();
        Program image = module();

        LoadedKernelModule first = loader.loadKernelModule(image);
        LoadedKernelModule second = loader.loadKernelModule(image);

        assertEquals(0, first.getLoadDelta());
        assertNotEquals(0, second.getLoadDelta());
        assertTrue(second.getBaseAddress() >= first.getEndAddress());
        assertNotEquals(first.getSymbolAddress("entry"),
                second.getSymbolAddress("entry"));
        assertEquals(41, readVirtualWord(loader,
                first.getSymbolAddress("value")));
        assertEquals(41, readVirtualWord(loader,
                second.getSymbolAddress("value")));

        int firstValue = physicalAddress(loader, first.getSymbolAddress("value"));
        loader.getMemory().writeWord(firstValue, 99);
        assertEquals(99, readVirtualWord(loader, first.getSymbolAddress("value")));
        assertEquals(41, readVirtualWord(loader, second.getSymbolAddress("value")),
                "globals are independent between installations");

        for (LoadedKernelModule installed : List.of(first, second)) {
            int entry = installed.getSymbolAddress("entry");
            assertEquals(installed.getSymbolAddress("value"),
                    readVirtualWord(loader, entry + 4),
                    "the absolute memory displacement was relocated");
            assertEquals(installed.getSymbolAddress("value"),
                    readVirtualWord(loader, installed.getSymbolAddress("pointer")),
                    "the data pointer was relocated");
            // call is the second instruction; its immediate is at +8.
            assertEquals(16, readVirtualWord(loader, entry + 16 + 8),
                    "the PC-relative call displacement must not change");
            assertEquals(0xF0001000, installed.getSymbolAddress("MMIO"));
            assertEquals(7, installed.getSymbolAddress("NUM"));
        }
    }

    @Test
    void unloadReclaimsFramesAndLaterInstallReusesRangeAndFrames()
            throws Exception {
        Loader loader = boot();
        Program image = module();
        LoadedKernelModule first = loader.loadKernelModule(image);
        LoadedKernelModule second = loader.loadKernelModule(image);
        int firstBase = first.getBaseAddress();
        List<Integer> firstFrames = first.getFrameAddresses();
        int tableIndex = (firstBase >>> 22) & 0x3FF;
        int table = loader.getSharedTablesCopy().get(tableIndex);

        loader.unloadKernelModule(first);

        assertEquals(1, loader.getKernelModules().size());
        for (int frame : firstFrames) {
            assertTrue(loader.isFrameFree(frame));
            assertEquals(0, loader.getMemory().readWord(frame));
            assertEquals(0, loader.getMemory().readWord(frame + Mmu.PAGE_SIZE - 4),
                    "released frames are cleared before reuse");
        }

        LoadedKernelModule third = loader.loadKernelModule(image);
        assertEquals(firstBase, third.getBaseAddress(),
                "the first free virtual range is reused");
        assertTrue(third.getFrameAddresses().stream().anyMatch(firstFrames::contains),
                "released physical frames are reused");

        loader.unloadKernelModule(second);
        loader.unloadKernelModule(third);
        assertFalse(loader.getSharedTablesCopy().containsKey(tableIndex),
                "an empty shared module table is removed");
        assertTrue(loader.isFrameFree(table),
                "the orphaned page-table frame is reclaimed");
    }

    @Test
    void lateSegmentFailureLeavesMachineAndAllocatorUntouched() throws Exception {
        Loader loader = boot();
        LoadedKernelModule existing = loader.loadKernelModule(module());
        int allocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> tables = loader.getSharedTablesCopy();
        Program invalid = assembler.assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    ret",
                "section .data",
                "org 0xF0001000",
                "bad:",
                "    dd 1"));

        assertThrows(IllegalArgumentException.class,
                () -> loader.loadKernelModule(invalid));

        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertEquals(tables, loader.getSharedTablesCopy());
        assertEquals(List.of(existing), loader.getKernelModules());
        assertEquals(41, readVirtualWord(loader, existing.getSymbolAddress("value")));
    }

    @Test
    void unsupportedLateRelocationAlsoLeavesNoPartialInstallation()
            throws Exception {
        Loader loader = boot();
        int allocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> tables = loader.getSharedTablesCopy();
        Program invalid = assembler.assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    ret",
                "section .data",
                "value:",
                "    dw entry"));

        assertThrows(IllegalArgumentException.class,
                () -> loader.loadKernelModule(invalid));

        assertEquals(allocatorNext, loader.getAllocatorNext());
        assertEquals(tables, loader.getSharedTablesCopy());
        assertTrue(loader.getKernelModules().isEmpty());
    }

    @Test
    void unloadRefusesChangedMappingsAndCurrentModuleEip() throws Exception {
        Loader loader = boot();
        LoadedKernelModule installed = loader.loadKernelModule(module());
        int virtual = installed.getVirtualPages().get(0);
        int table = loader.getSharedTablesCopy().get((virtual >>> 22) & 0x3FF);
        int leafAddress = table + ((virtual >>> 12) & 0x3FF) * 4;
        int leaf = loader.getMemory().readWord(leafAddress);
        int replacementFrame = installed.getFrameAddresses().get(0) + Mmu.PAGE_SIZE;
        loader.getMemory().writeWord(leafAddress,
                (leaf & ~Mmu.FRAME_MASK) | replacementFrame);

        assertThrows(IllegalStateException.class,
                () -> loader.unloadKernelModule(installed));
        assertEquals(List.of(installed), loader.getKernelModules());

        // A process-private directory change is refused just like a leaf edit.
        loader.getMemory().writeWord(leafAddress, leaf);
        int directory = loader.getKernel().getRunning().getContext().getCr3();
        int linkAddress = directory + ((virtual >>> 22) & 0x3FF) * 4;
        int link = loader.getMemory().readWord(linkAddress);
        loader.getMemory().writeWord(linkAddress, 0);
        assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(installed));
        loader.getMemory().writeWord(linkAddress, link);

        int oldEip = loader.getRegisters().getEip();
        loader.getRegisters().setEip(installed.getBaseAddress());
        assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(installed));
        loader.getRegisters().setEip(oldEip);
        loader.unloadKernelModule(installed);
    }

    @Test
    void processMappingsCannotOverwriteSharedKernelTables() throws Exception {
        Loader loader = boot();
        LoadedKernelModule installed = loader.loadKernelModule(module());
        int allocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> tables = loader.getSharedTablesCopy();
        byte[] ram = loader.getMemory().dump();
        int sameRegionAddress = installed.getBaseAddress() + 0x200000;
        assertEquals((installed.getBaseAddress() >>> 22) & 0x3FF,
                (sameRegionAddress >>> 22) & 0x3FF);

        int unusedMmioLeaf = 0xF0200000;
        assertEquals((0xF0000000 >>> 22) & 0x3FF,
                (unusedMmioLeaf >>> 22) & 0x3FF);
        for (int address : new int[] {installed.getBaseAddress(), sameRegionAddress,
                Loader.KERNEL_MAP_VA, 0xF0000000, unusedMmioLeaf}) {
            Program intrusion = assembler.assemble(String.join("\n",
                    "section .text",
                    "org 0x" + Integer.toHexString(address),
                    "start:",
                    "    nop"));
            assertThrows(IllegalArgumentException.class,
                    () -> loader.createProcess(intrusion));
            assertEquals(allocatorNext, loader.getAllocatorNext());
            assertEquals(tables, loader.getSharedTablesCopy());
            assertEquals(List.of(installed), loader.getKernelModules());
            assertEquals(1, loader.getKernel().getTable().getAll().size());
            assertArrayEquals(ram, loader.getMemory().dump());
        }
    }

    @Test
    void installationSkipsAPrivateDirectoryInsteadOfReplacingIt() throws Exception {
        Loader loader = boot();
        int directory = loader.getKernel().getRunning().getContext().getCr3();
        int moduleIndex = (Loader.KERNEL_MODULE_VA >>> 22) & 0x3FF;
        int userIndex = (Loader.TEXT_VA >>> 22) & 0x3FF;
        int privateLink = loader.getMemory().readWord(directory + userIndex * 4);
        int moduleLinkAddress = directory + moduleIndex * 4;
        loader.getMemory().writeWord(moduleLinkAddress, privateLink);
        int privateTable = privateLink & Mmu.FRAME_MASK;
        byte[] before = loader.getMemory().dump();

        LoadedKernelModule installed = loader.loadKernelModule(module());

        assertNotEquals(moduleIndex, (installed.getBaseAddress() >>> 22) & 0x3FF);
        assertEquals(privateLink, loader.getMemory().readWord(moduleLinkAddress));
        byte[] after = loader.getMemory().dump();
        assertArrayEquals(Arrays.copyOfRange(before, privateTable,
                        privateTable + Mmu.PAGE_SIZE),
                Arrays.copyOfRange(after, privateTable,
                        privateTable + Mmu.PAGE_SIZE));
    }

    @Test
    void installationSkipsADivergentSharedDirectoryLink() throws Exception {
        Loader loader = boot();
        LoadedKernelModule first = loader.loadKernelModule(module());
        int firstIndex = (first.getBaseAddress() >>> 22) & 0x3FF;
        int directory = loader.getKernel().getRunning().getContext().getCr3();
        int userIndex = (Loader.TEXT_VA >>> 22) & 0x3FF;
        int privateLink = loader.getMemory().readWord(directory + userIndex * 4);
        int moduleLinkAddress = directory + firstIndex * 4;
        loader.getMemory().writeWord(moduleLinkAddress, privateLink);

        LoadedKernelModule second = loader.loadKernelModule(module());

        assertNotEquals(firstIndex, (second.getBaseAddress() >>> 22) & 0x3FF);
        assertEquals(privateLink, loader.getMemory().readWord(moduleLinkAddress));
        assertEquals(List.of(first, second), loader.getKernelModules());
    }

    @Test
    void installationSkipsAFlagDivergentSharedDirectoryLink() throws Exception {
        Loader loader = boot();
        LoadedKernelModule first = loader.loadKernelModule(module());
        int firstIndex = (first.getBaseAddress() >>> 22) & 0x3FF;
        int directory = loader.getKernel().getRunning().getContext().getCr3();
        int linkAddress = directory + firstIndex * 4;
        int link = loader.getMemory().readWord(linkAddress);
        loader.getMemory().writeWord(linkAddress, link | Mmu.ENTRY_US);

        LoadedKernelModule second = loader.loadKernelModule(module());

        assertNotEquals(firstIndex, (second.getBaseAddress() >>> 22) & 0x3FF);
        assertEquals(link | Mmu.ENTRY_US,
                loader.getMemory().readWord(linkAddress));
        assertEquals(List.of(first, second), loader.getKernelModules());
    }

    @Test
    void unloadRefusesPermissionChangesButAllowsAccessedAndDirty() throws Exception {
        Loader loader = boot();
        LoadedKernelModule installed = loader.loadKernelModule(module());
        int virtual = installed.getVirtualPages().get(0);
        int directoryIndex = (virtual >>> 22) & 0x3FF;
        int table = loader.getSharedTablesCopy().get(directoryIndex);
        int leafAddress = table + ((virtual >>> 12) & 0x3FF) * 4;
        int leaf = loader.getMemory().readWord(leafAddress);
        int directory = loader.getKernel().getRunning().getContext().getCr3();
        int linkAddress = directory + directoryIndex * 4;
        int link = loader.getMemory().readWord(linkAddress);

        loader.getMemory().writeWord(linkAddress, link | Mmu.ENTRY_RW);
        assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(installed));
        loader.getMemory().writeWord(linkAddress, link);
        loader.getMemory().writeWord(leafAddress, leaf | Mmu.ENTRY_US);
        assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(installed));
        loader.getMemory().writeWord(leafAddress, leaf & ~Mmu.ENTRY_RW);
        assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(installed));
        assertEquals(List.of(installed), loader.getKernelModules());

        loader.getMemory().writeWord(leafAddress,
                leaf | Mmu.ENTRY_ACCESSED | Mmu.ENTRY_DIRTY);
        loader.unloadKernelModule(installed);
        assertTrue(loader.getKernelModules().isEmpty());
    }

    @Test
    void installationAvoidsCurrentAndSavedEipRanges() throws Exception {
        for (boolean savedEip : new boolean[] {false, true}) {
            Loader loader = boot();
            int candidate = Loader.KERNEL_MODULE_VA;
            if (savedEip) {
                loader.createProcess(assembler.assemble(
                        "section .text\nstart:\n    nop"));
                loader.getKernel().getTable().getByPid(2).getContext()
                        .setEip(candidate);
            } else {
                loader.getRegisters().setEip(candidate);
            }

            LoadedKernelModule installed = loader.loadKernelModule(module());

            assertFalse(installed.contains(candidate),
                    "the candidate range must not contain a live or saved EIP");
            assertTrue((installed.getBaseAddress() & 0xFFFFFFFFL)
                    > (candidate & 0xFFFFFFFFL));
        }
    }

    @Test
    void unloadRefusesDirectMapAliasesWithoutSideEffects() throws Exception {
        Loader loader = boot();
        loader.createProcess(assembler.assemble(String.join("\n",
                "section .text", "start:", "    nop")));
        LoadedKernelModule installed = loader.loadKernelModule(module());
        int moduleTable = loader.getSharedTablesCopy().get(
                (installed.getBaseAddress() >>> 22) & 0x3FF);
        int dataAlias = Loader.KERNEL_MAP_VA
                + installed.getFrameAddresses().get(0) + 16;
        int tableAlias = Loader.KERNEL_MAP_VA + moduleTable;
        int oldEip = loader.getRegisters().getEip();
        pub.source.sysomat.kernel.Process saved =
                loader.getKernel().getTable().getByPid(2);
        int oldSavedEip = saved.getContext().getEip();
        byte[] ram = loader.getMemory().dump();
        long hits = loader.getMmu().getTlb().getHitCount();
        long misses = loader.getMmu().getTlb().getMissCount();
        long flushes = loader.getMmu().getTlb().getFlushCount();

        for (int alias : new int[] {dataAlias, tableAlias}) {
            loader.getRegisters().setEip(alias);
            assertThrows(IllegalStateException.class,
                    () -> loader.validateKernelModuleUnload(installed));
            loader.getRegisters().setEip(oldEip);
            assertArrayEquals(ram, loader.getMemory().dump());
        }
        saved.getContext().setEip(dataAlias);
        assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(installed));
        saved.getContext().setEip(oldSavedEip);

        assertEquals(hits, loader.getMmu().getTlb().getHitCount());
        assertEquals(misses, loader.getMmu().getTlb().getMissCount());
        assertEquals(flushes, loader.getMmu().getTlb().getFlushCount());
        assertArrayEquals(ram, loader.getMemory().dump());
        assertEquals(List.of(installed), loader.getKernelModules());
        for (int frame : installed.getFrameAddresses()) {
            assertFalse(loader.isFrameFree(frame));
        }
    }

    @Test
    void unusedUnsupportedEquSurvivesBinaryButCannotBeInstalled() throws Exception {
        Loader loader = boot();
        LoadedKernelModule existing = loader.loadKernelModule(module());
        Program invalid = assembler.assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    mov eax, entry",
                "BAD equ entry*2"));
        List<Program> images = List.of(invalid,
                BinaryFormat.read(BinaryFormat.write(invalid)));

        for (Program image : images) {
            int allocatorNext = loader.getAllocatorNext();
            Map<Integer, Integer> tables = loader.getSharedTablesCopy();
            byte[] ram = loader.getMemory().dump();
            assertThrows(IllegalArgumentException.class,
                    () -> loader.loadKernelModule(image));
            assertEquals(allocatorNext, loader.getAllocatorNext());
            assertEquals(tables, loader.getSharedTablesCopy());
            assertEquals(List.of(existing), loader.getKernelModules());
            assertArrayEquals(ram, loader.getMemory().dump());
        }
    }

    @Test
    void abortRequiresSafeEipAndRestoresPreActivationState() throws Exception {
        Loader loader = boot();
        int initialAllocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> initialTables = loader.getSharedTablesCopy();
        List<String> initialFreeRanges = freeRanges(loader);
        byte[] initialRam = loader.getMemory().dump();
        int oldEip = loader.getRegisters().getEip();
        LoadedKernelModule pending = loader.loadKernelModuleForActivation(module());
        int pendingAllocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> pendingTables = loader.getSharedTablesCopy();
        List<String> pendingFreeRanges = freeRanges(loader);
        byte[] pendingRam = loader.getMemory().dump();
        loader.getRegisters().setEip(pending.getBaseAddress());

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> loader.validateKernelModuleUnload(pending));
        assertTrue(refusal.getMessage().contains("current EIP"));
        assertThrows(IllegalStateException.class,
                () -> loader.abortKernelModuleInstallation(pending));
        assertEquals(pendingAllocatorNext, loader.getAllocatorNext());
        assertEquals(pendingTables, loader.getSharedTablesCopy());
        assertEquals(pendingFreeRanges, freeRanges(loader));
        assertArrayEquals(pendingRam, loader.getMemory().dump());
        assertEquals(List.of(pending), loader.getKernelModules());

        loader.getRegisters().setEip(oldEip);
        loader.abortKernelModuleInstallation(pending);

        assertEquals(initialAllocatorNext, loader.getAllocatorNext());
        assertEquals(initialTables, loader.getSharedTablesCopy());
        assertEquals(initialFreeRanges, freeRanges(loader));
        assertArrayEquals(initialRam, loader.getMemory().dump());
        assertTrue(loader.getKernelModules().isEmpty());
        assertEquals(oldEip, loader.getRegisters().getEip());
    }

    @Test
    void pendingActivationRejectsInterleavedLifetimeChanges() throws Exception {
        Loader loader = boot();
        Program image = module();
        LoadedKernelModule first = loader.loadKernelModule(image);
        int firstAllocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> firstTables = loader.getSharedTablesCopy();
        List<String> firstFreeRanges = freeRanges(loader);
        byte[] firstRam = loader.getMemory().dump();
        LoadedKernelModule pending = loader.loadKernelModuleForActivation(image);
        int pendingAllocatorNext = loader.getAllocatorNext();
        Map<Integer, Integer> pendingTables = loader.getSharedTablesCopy();
        List<String> pendingFreeRanges = freeRanges(loader);
        byte[] pendingRam = loader.getMemory().dump();
        Program user = assembler.assemble("section .text\nstart:\n    nop");
        int processCount = loader.getKernel().getTable().getAll().size();

        assertThrows(IllegalStateException.class,
                () -> loader.loadKernelModule(image));
        assertThrows(IllegalStateException.class,
                () -> loader.unloadKernelModule(first));
        assertThrows(IllegalStateException.class,
                () -> loader.createProcess(user));
        assertEquals(processCount, loader.getKernel().getTable().getAll().size());
        assertEquals(pendingAllocatorNext, loader.getAllocatorNext());
        assertEquals(pendingTables, loader.getSharedTablesCopy());
        assertEquals(pendingFreeRanges, freeRanges(loader));
        assertArrayEquals(pendingRam, loader.getMemory().dump());
        assertEquals(List.of(first, pending), loader.getKernelModules());

        loader.abortKernelModuleInstallation(pending);

        assertEquals(firstAllocatorNext, loader.getAllocatorNext());
        assertEquals(firstTables, loader.getSharedTablesCopy());
        assertEquals(firstFreeRanges, freeRanges(loader));
        assertArrayEquals(firstRam, loader.getMemory().dump());
        assertEquals(List.of(first), loader.getKernelModules());
        loader.unloadKernelModule(first);
        assertTrue(loader.getKernelModules().isEmpty());
        loader.createProcess(user);
        assertEquals(processCount + 1,
                loader.getKernel().getTable().getAll().size());
    }

    @Test
    void snapshotPreservesRegistryAndFreeListForLaterChanges() throws Exception {
        Loader loader = boot();
        Program image = module();
        LoadedKernelModule first = loader.loadKernelModule(image);
        LoadedKernelModule second = loader.loadKernelModule(image);
        int firstBase = first.getBaseAddress();
        List<Integer> firstFrames = first.getFrameAddresses();
        loader.unloadKernelModule(first);

        Loader restored = MachineSnapshot.restore(
                MachineSnapshot.saveForSession(loader));

        assertEquals(1, restored.getKernelModules().size());
        LoadedKernelModule restoredSecond = restored.getKernelModules().get(0);
        assertEquals(second.getBaseAddress(), restoredSecond.getBaseAddress());
        assertEquals(second.getSymbolAddress("entry"),
                restoredSecond.getSymbolAddress("entry"));
        for (int frame : firstFrames) {
            assertEquals(loader.isFrameFree(frame), restored.isFrameFree(frame));
        }

        LoadedKernelModule third = restored.loadKernelModule(image);
        assertEquals(firstBase, third.getBaseAddress());
        assertTrue(third.getFrameAddresses().stream().anyMatch(firstFrames::contains));

        // Installation order and address order may now differ. A second
        // round trip must accept that valid registry layout.
        Loader restoredAgain = MachineSnapshot.restore(
                MachineSnapshot.saveForSession(restored));
        assertEquals(2, restoredAgain.getKernelModules().size());
        restoredAgain.unloadKernelModule(restoredAgain.getKernelModules().get(0));
        restoredAgain.unloadKernelModule(restoredAgain.getKernelModules().get(0));
        assertTrue(restoredAgain.getKernelModules().isEmpty());
    }

    private static List<String> freeRanges(Loader loader) {
        return loader.getAllocatorFreeRanges().stream()
                .map(range -> range[0] + ":" + range[1])
                .toList();
    }

    private static int physicalAddress(Loader loader, int virtual) throws Exception {
        return loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
    }

    private static int readVirtualWord(Loader loader, int virtual) throws Exception {
        return loader.getMemory().readWord(physicalAddress(loader, virtual));
    }
}
