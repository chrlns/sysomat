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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.Tlb;

/** End-to-end acceptance tests for the top-level Assembler examples. */
class ExamplesTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int POOL_BYTES = 2 * Mmu.PAGE_SIZE;

    @Test
    void helloWorldWritesMessageAndExits() throws Exception {
        Loader loader = new Loader(RAM);
        Process process = loader.load(assemble("01-hello.asm"));
        runToQuiescence(loader, 1000);

        assertEquals("Hello World\n", loader.getConsole().getOutputText());
        assertCleanStop(loader, process, 0);
    }

    @Test
    void loopComputesSumAndExits() throws Exception {
        Loader loader = new Loader(RAM);
        Process process = loader.load(assemble("02-loops.asm"));
        runToQuiescence(loader, 1000);

        assertCleanStop(loader, process, 15);
    }

    @Test
    void functionCallUsesTheStackConvention() throws Exception {
        Loader loader = new Loader(RAM);
        Process process = loader.load(assemble("03-function-call.asm"));
        runToQuiescence(loader, 1000);

        assertCleanStop(loader, process, 42);
    }

    @Test
    void pageFaultIsServedAndTheInstructionRetries() throws Exception {
        Loader loader = poolLoader();
        Process process = loader.load(assemble("04-page-fault.asm"));
        runToQuiescence(loader, 2000);

        assertCleanStop(loader, process, 7);
        assertEquals(1, loader.getPageFaultHandler().getServedFaultCount());
        assertEquals(0, loader.getPageFaultHandler().getEvictionCount());
    }

    @Test
    void workingSetTracksDistinctPagesAcrossEvictions() throws Exception {
        Loader loader = poolLoader();
        Process process = loader.load(assemble("05-working-set.asm"));
        int cr3 = process.getContext().getCr3();
        Set<Integer> dataPages = new HashSet<>();
        loader.getPageFaultHandler().addStatisticsListener(
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageAccess(int eventCr3, int virtualPage,
                            long logicalTime) {
                        if (eventCr3 == cr3 && virtualPage >= 0x401
                                && virtualPage <= 0x403) {
                            dataPages.add(virtualPage);
                        }
                    }
                });
        runToQuiescence(loader, 2000);

        assertEquals(Set.of(0x401, 0x402, 0x403), dataPages);
        assertCleanStop(loader, process, 0);
        assertEquals(4, loader.getPageFaultHandler().getServedFaultCount());
        assertEquals(2, loader.getPageFaultHandler().getEvictionCount());
    }

    @Test
    void tlbHitMissAndExternalFlushAreVisible() throws Exception {
        Loader loader = poolLoader();
        Program program = assemble("06-tlb.asm");
        Process process = loader.load(program);
        int[] hits = {0};
        int[] misses = {0};
        Tlb tlb = loader.getMmu().getTlb();
        tlb.addTlbListener(new Tlb.TlbListener() {
            @Override
            public void onTlbHit(int virtualPage) {
                if (virtualPage == 0x401) {
                    hits[0]++;
                }
            }

            @Override
            public void onTlbMiss(int virtualPage) {
                if (virtualPage == 0x401) {
                    misses[0]++;
                }
            }
        });

        runUntilEip(loader, program.getSymbols().get("afterSecond"), 2000);
        long flushes = tlb.getFlushCount();
        tlb.flush();
        runToQuiescence(loader, 2000);

        assertEquals(1, hits[0], "the second read is a TLB hit");
        assertTrue(misses[0] >= 2,
                "the initial fault/retry and post-flush read miss");
        assertEquals(flushes + 1, tlb.getFlushCount());
        assertEquals(1, loader.getPageFaultHandler().getServedFaultCount(),
                "a TLB flush alone does not cause a page fault");
        assertCleanStop(loader, process, 7);
    }

    @Test
    void timerWakesTheSleepingProcess() throws Exception {
        Loader loader = new Loader(RAM);
        Process process = loader.load(assemble("07-timer.asm"));
        loader.getTimer().setReload(1);
        loader.getTimer().setEnabled(true);
        runToQuiescence(loader, 5000);

        assertEquals("T", loader.getConsole().getOutputText());
        assertCleanStop(loader, process, 0);
        assertTrue(loader.getKernel().getTimingTracker().get(process.getPid())
                .getBlockedTicks() > 0);
    }

    @Test
    void yieldSwitchesBetweenTwoAddressSpaces() throws Exception {
        Loader loader = new Loader(RAM);
        Process first = loader.load(assemble("08-context-switch.asm"));
        Process second = loader.createProcess(
                assemble("08-context-switch.asm"));
        runToQuiescence(loader, 2000);

        assertEquals("AABB", loader.getConsole().getOutputText());
        assertNotEquals(first.getContext().getCr3(),
                second.getContext().getCr3());
        assertCleanStop(loader, first, 0);
        assertCleanStop(loader, second, 0);
    }

    @Test
    void ringThreePortAccessEndsWithGeneralProtection() throws Exception {
        Loader loader = new Loader(RAM);
        Process process = loader.load(assemble("12-ring3-conflict.asm"));
        runToQuiescence(loader, 1000);

        assertEquals(ProcessState.TERMINATED, process.getState());
        assertEquals(13, process.getFaultVector());
        assertEquals(0, process.getExitCode(), "the #GP error code is zero");
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        assertEquals("", loader.getConsole().getOutputText());
    }

    @Test
    void ringThreeByteMmioAccessEndsWithGeneralProtection() throws Exception {
        Loader loader = new Loader(RAM);
        Program program = new Assembler().assemble(
                "section .text\n"
                + "start:\n"
                + "    mov eax, 65\n"
                + "    mov [0xF0001000], al\n"
                + "    mov eax, 1\n"
                + "    xor ebx, ebx\n"
                + "    int 0x80\n");
        Process process = loader.load(program);
        runToQuiescence(loader, 1000);

        assertEquals(ProcessState.TERMINATED, process.getState());
        assertEquals(13, process.getFaultVector());
        assertEquals(0, process.getExitCode(), "the #GP error code is zero");
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        assertEquals("", loader.getConsole().getOutputText(),
                "the illegal byte access never reaches the console");
    }

    private static Program assemble(String fileName) throws Exception {
        return new Assembler().assemble(ExampleSources.read(fileName));
    }

    private static Loader poolLoader() {
        return new Loader(RAM, 1024, BootInfo.DEFAULT_MAX_PROCESSES,
                POOL_BYTES);
    }

    private static void runToQuiescence(Loader loader, int maxSteps) {
        for (int index = 0; index < maxSteps; index++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                return;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        fail("machine did not reach a terminal state within " + maxSteps);
    }

    private static void runUntilEip(Loader loader, int target, int maxSteps) {
        for (int index = 0; index < maxSteps; index++) {
            if (loader.getRegisters().getEip() == target) {
                return;
            }
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                fail("machine stopped before EIP " + Integer.toHexString(target));
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        fail("EIP " + Integer.toHexString(target) + " was not reached");
    }

    private static void assertCleanStop(Loader loader, Process process,
            int exitCode) {
        assertEquals(ProcessState.TERMINATED, process.getState());
        assertEquals(exitCode, process.getExitCode());
        assertEquals(0, process.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }
}
