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

import static org.junit.jupiter.api.Assertions.assertEquals;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for issue #5: kernel-mediated memory accesses must
 * translate every virtual page instead of assuming physical contiguity.
 */
class KernelMemoryAccessTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int POOL_BYTES = 2 * Mmu.PAGE_SIZE;
    private static final int BUFFER = 0x00800FF0;
    private static final int SECOND_PAGE = BUFFER + (Mmu.PAGE_SIZE
            - (BUFFER & Mmu.OFFSET_MASK));

    private final Assembler assembler = new Assembler();

    private static void runToQuiescence(Loader loader, int maxSteps) {
        for (int i = 0; i < maxSteps; i++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                return;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
    }

    private static String expectedBuffer() {
        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            expected.append((char) (65 + i));
        }
        return expected.toString();
    }

    private Program crossingWriteProgram() throws Exception {
        return crossingWriteProgram(false);
    }

    private Program crossingWriteProgram(boolean touchFirstPage) throws Exception {
        StringBuilder bytes = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            if (i > 0) {
                bytes.append(", ");
            }
            bytes.append(65 + i);
        }
        return assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                touchFirstPage ? "    mov eax, [buffer]" : "",
                "    mov eax, 2",
                "    mov ebx, buffer",
                "    mov ecx, 32",
                "    int 0x80",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "org 0x00800FF0",
                "buffer:",
                "    db " + bytes));
    }

    /**
     * A cross-page read buffer in a present, non-writable text segment.
     * Writable segments would start swapped when the frame pool is active.
     */
    private Program crossingWriteProgramInText() throws Exception {
        StringBuilder bytes = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            if (i > 0) {
                bytes.append(", ");
            }
            bytes.append(65 + i);
        }
        return assembler.assemble(String.join("\n",
                "section .text",
                "org 0x00800000",
                "start:",
                "    mov eax, 2",
                "    mov ebx, buffer",
                "    mov ecx, 32",
                "    int 0x80",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "org 0x00800FF0",
                "buffer:",
                "    db " + bytes));
    }

    /**
     * Maps a page to a different frame and poisons the old frame. A
     * linear physical read would therefore produce the poison rather
     * than the bytes in the newly mapped frame.
     */
    private static int remapPage(Loader loader, int cr3, int virtualAddress,
            int newFrame) {
        PhysicalMemory memory = loader.getMemory();
        int directory = memory.readWord(cr3
                + ((virtualAddress >>> 22) & 0x3FF) * 4);
        int table = directory & Mmu.FRAME_MASK;
        int leafAddress = table + ((virtualAddress >>> 12) & 0x3FF) * 4;
        int leaf = memory.readWord(leafAddress);
        int oldFrame = leaf & Mmu.FRAME_MASK;
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(newFrame + i, memory.readByte(oldFrame + i));
        }
        for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
            memory.writeByte(oldFrame + i, 0x5A);
        }
        memory.writeWord(leafAddress, (leaf & ~Mmu.FRAME_MASK) | newFrame);
        loader.getMmu().getTlb().reload(cr3);
        return oldFrame;
    }

    private static void unmapPage(Loader loader, int cr3, int virtualAddress) {
        PhysicalMemory memory = loader.getMemory();
        int directory = memory.readWord(cr3
                + ((virtualAddress >>> 22) & 0x3FF) * 4);
        int table = directory & Mmu.FRAME_MASK;
        int leafAddress = table + ((virtualAddress >>> 12) & 0x3FF) * 4;
        int leaf = memory.readWord(leafAddress);
        memory.writeWord(leafAddress, leaf & ~Mmu.ENTRY_PRESENT);
        loader.getMmu().getTlb().reload(cr3);
    }

    /** Stages a present page in a free swap slot and marks its leaf swapped. */
    private static void swapPageOut(Loader loader, int cr3, int virtualAddress,
            int slot) {
        PhysicalMemory memory = loader.getMemory();
        int directory = memory.readWord(cr3
                + ((virtualAddress >>> 22) & 0x3FF) * 4);
        int table = directory & Mmu.FRAME_MASK;
        int leafAddress = table + ((virtualAddress >>> 12) & 0x3FF) * 4;
        int leaf = memory.readWord(leafAddress);
        int oldFrame = leaf & Mmu.FRAME_MASK;
        int staging = loader.getFramePool().acquire();
        if (staging < 0) {
            throw new IllegalStateException("no staging frame");
        }
        try {
            for (int i = 0; i < Mmu.PAGE_SIZE; i++) {
                memory.writeByte(staging + i, memory.readByte(oldFrame + i));
            }
            assertEquals(0, loader.getSwap().pageOut(slot, staging));
        } finally {
            loader.getFramePool().release(staging);
        }
        int permissions = leaf & (Mmu.ENTRY_RW | Mmu.ENTRY_US);
        loader.getPageFaultHandler().defineSwappedPage(cr3,
                virtualAddress >>> 12, slot, permissions);
        memory.writeWord(leafAddress,
                (slot << 12) | Mmu.ENTRY_SWAPPED | permissions);
        loader.getMmu().getTlb().reload(cr3);
    }

    private static int readVirtualWord(Loader loader, int cr3, int address) {
        int value = 0;
        for (int i = 0; i < 4; i++) {
            int physical = loader.getMmu().translateAddress(address + i, 0,
                    cr3, false);
            value |= loader.getMemory().readByte(physical) << (i * 8);
        }
        return value;
    }

    private static Program assembleModule(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return new Assembler().assemble(
                SyscCodeGenerator.generate(unit, false));
    }

    @Test
    void writeReadsPresentPagesFromDifferentFrames() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(crossingWriteProgram());
        Process first = loader.getKernel().getRunning();
        int cr3 = first.getContext().getCr3();
        remapPage(loader, cr3, SECOND_PAGE, RAM - 2 * Mmu.PAGE_SIZE);

        runToQuiescence(loader, 500);

        assertEquals(expectedBuffer(), loader.getConsole().getOutputText());
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0, first.getExitCode());
        assertEquals(0, first.getFaultVector());
    }

    @Test
    void writeToUnmappedSecondPageDoesNotPrintPrefix() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(crossingWriteProgram());
        Process first = loader.getKernel().getRunning();
        unmapPage(loader, first.getContext().getCr3(), SECOND_PAGE);

        runToQuiescence(loader, 500);

        assertEquals("", loader.getConsole().getOutputText(),
                "preflight prevents a partial console write");
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0xFF, first.getExitCode());
        assertEquals(14, first.getFaultVector());
    }

    @Test
    void writeFirstTouchOfSwappedPageIsServedAndRetried() throws Exception {
        Program program = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 2",
                "    mov ebx, msg",
                "    mov ecx, 3",
                "    int 0x80",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "msg:",
                "    db 72, 73, 33"));
        Loader loader = new Loader(RAM, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, POOL_BYTES);
        loader.load(program);
        Process first = loader.getKernel().getRunning();

        runToQuiescence(loader, 500);

        assertEquals("HI!", loader.getConsole().getOutputText());
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0, first.getExitCode());
        assertEquals(1, loader.getPageFaultHandler().getServedFaultCount(),
                "the first touch is served by the Java page-fault handler");
    }

    @Test
    void writeAcrossPresentAndSwappedPagesIsServedAndRetried() throws Exception {
        Loader loader = new Loader(RAM, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, POOL_BYTES);
        loader.load(crossingWriteProgram(true));
        Process first = loader.getKernel().getRunning();

        runToQuiescence(loader, 500);

        assertEquals(expectedBuffer(), loader.getConsole().getOutputText());
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0, first.getExitCode());
        assertEquals(2, loader.getPageFaultHandler().getServedFaultCount(),
                "one page is touched directly, the other by the syscall");
    }

    /**
     * A synthetic #PF from write() must prefer the guest IDT gate over the
     * registered Java strategy. The handler marks the existing frame present
     * again; the retried write then prints the complete buffer.
     */
    @Test
    void writeSyntheticFaultUsesGuestIdtHandlerAndRetries() throws Exception {
        Loader loader = new Loader(RAM, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, POOL_BYTES);
        loader.load(crossingWriteProgramInText());
        String moduleSource = String.join("\n",
                "int faults;",
                "__interrupt(14) void onFault() {",
                "  faults = faults + 1;",
                "  asm {",
                "    mov eax, cr2",
                "    mov ecx, eax",
                "    shr ecx, 12",
                "    and ecx, 0x3FF",
                "    shl ecx, 2",
                "    mov edx, eax",
                "    shr edx, 22",
                "    shl edx, 2",
                "    mov eax, cr3",
                "    add eax, 0xC0000000",
                "    add eax, edx",
                "    mov eax, [eax]",
                "    and eax, 0xFFFFF000",
                "    add eax, 0xC0000000",
                "    add eax, ecx",
                "    mov ecx, [eax]",
                "    or ecx, 1",
                "    mov [eax], ecx",
                "    mov eax, cr3",
                "    mov cr3, eax",
                "  }",
                "}");
        Program module = assembleModule(moduleSource);
        loader.loadKernelModule(module);
        loader.setIdtHandler(14, module.getSymbols().get("onFault"), 0);
        Process first = loader.getKernel().getRunning();
        int cr3 = first.getContext().getCr3();
        unmapPage(loader, cr3, SECOND_PAGE);

        runToQuiescence(loader, 2000);

        assertEquals(expectedBuffer(), loader.getConsole().getOutputText(),
                "the retried write must print the complete buffer");
        assertEquals(ProcessState.TERMINATED, first.getState());
        assertEquals(0, first.getExitCode());
        assertEquals(0, first.getFaultVector());
        assertEquals(1, readVirtualWord(loader, cr3,
                module.getSymbols().get("faults")),
                "the guest IDT handler must serve the synthetic write fault");
        assertEquals(0, loader.getPageFaultHandler().getServedFaultCount(),
                "the guest IDT handler must take precedence over Java");
    }

    @Test
    void upcallStackSetupServesASwappedPageDirectly() throws Exception {
        Program user = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80"));
        Loader loader = new Loader(RAM, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, POOL_BYTES);
        Process process = loader.load(user);
        Program module = assembleModule(String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  return current;",
                "}"));
        loader.loadKernelModule(module);

        int cr3 = process.getContext().getCr3();
        int oldKsp = process.getContext().getKsp();
        int frameBase = oldKsp - Loader.KERNEL_MAP_VA - 2 * Mmu.PAGE_SIZE;
        int lowPage = Loader.KERNEL_MAP_VA + frameBase;
        int highPage = lowPage + Mmu.PAGE_SIZE;
        swapPageOut(loader, cr3, lowPage, 0);

        Registers registers = loader.getRegisters();
        registers.setCr3(cr3);
        registers.setCpl(0);
        registers.setEsp(highPage + 6);
        int result = loader.getKernel().schedPick(
                module.getSymbols().get("sched_pick"), process.getPid(),
                new int[] {process.getPid()});

        assertEquals(process.getPid(), result);
        assertEquals(1, loader.getPageFaultHandler().getServedFaultCount(),
                "setup uses the Java handler without guest IDT dispatch");
        assertEquals(process.getPid(), readVirtualWord(loader, cr3,
                highPage - 6));
        assertEquals(0, readVirtualWord(loader, cr3, highPage - 10));
    }

    @Test
    void upcallStackCanCrossNonContiguousPagesAndUnalignedWords()
            throws Exception {
        Program user = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80"));
        Loader loader = new Loader(RAM);
        Process process = loader.load(user);
        Program module = assembleModule(String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  return current;",
                "}"));
        loader.loadKernelModule(module);

        int cr3 = process.getContext().getCr3();
        int oldKsp = process.getContext().getKsp();
        int frameBase = oldKsp - Loader.KERNEL_MAP_VA - 2 * Mmu.PAGE_SIZE;
        int lowPage = Loader.KERNEL_MAP_VA + frameBase;
        int highPage = lowPage + Mmu.PAGE_SIZE;
        int newFrame = RAM - 2 * Mmu.PAGE_SIZE;
        remapPage(loader, cr3, lowPage, newFrame);

        // The upcall pushes 16 bytes below esp0. This unaligned esp0
        // makes one argument word straddle the low/high page boundary.
        Registers registers = loader.getRegisters();
        registers.setCr3(cr3);
        registers.setCpl(0);
        registers.setEsp(highPage + 6);
        int result = loader.getKernel().schedPick(
                module.getSymbols().get("sched_pick"), process.getPid(),
                new int[] {process.getPid()});

        assertEquals(process.getPid(), result);
        assertEquals(process.getPid(), readVirtualWord(loader, cr3,
                highPage - 6), "current argument");
        assertEquals(0, readVirtualWord(loader, cr3, highPage - 10),
                "sentinel argument");
        assertEquals(1, readVirtualWord(loader, cr3, highPage + 2),
                "argument count");
    }
}
