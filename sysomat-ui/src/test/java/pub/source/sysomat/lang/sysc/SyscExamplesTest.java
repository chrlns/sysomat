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
package pub.source.sysomat.lang.sysc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.ExampleSources;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.scheduler.RoundRobinScheduler;

/** End-to-end acceptance tests for the top-level SysC examples. */
class SyscExamplesTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int POOL_BYTES = 2 * Mmu.PAGE_SIZE;

    @Test
    void roundRobinSchedulerRunsThreeProcessesInPidOrder() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(userProgram("09-round-robin-1.sysc"));
        loader.createProcess(userProgram("09-round-robin-2.sysc"));
        loader.createProcess(userProgram("09-round-robin-3.sysc"));
        Program module = kernelModule("09-round-robin-scheduler.sysc");
        loader.loadKernelModule(module);
        EventLog log = new EventLog();
        loader.getKernel().setEventLog(log);
        loader.getKernel().setScheduler(new GuestScheduler(
                loader.getKernel(), new RoundRobinScheduler(),
                module.getSymbols().get("sched_pick")));

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first, 200000));
        assertEquals("123", loader.getConsole().getOutputText());
        assertEquals(6, readModuleWord(loader, module, "calls"));
        assertNoFallback(log);
        for (Process process : loader.getKernel().getTable().getAll()) {
            assertEquals(ProcessState.TERMINATED, process.getState());
        }
    }

    @Test
    void guestFifoVictimPreservesPagesAcrossEvictions() throws Exception {
        Loader loader = poolLoader();
        loader.load(userProgram("10-replacement-user.sysc"));
        Program module = kernelModule("10-replacement-victim.sysc");
        loader.loadKernelModule(module);
        EventLog log = new EventLog();
        loader.getKernel().setEventLog(log);
        loader.getPageFaultHandler().setVictimSelector(
                new GuestVictimSelector(loader.getKernel(),
                        module.getSymbols().get("page_victim")));

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first, 200000));
        assertEquals("O", loader.getConsole().getOutputText());
        assertEquals(4, loader.getPageFaultHandler().getServedFaultCount());
        assertEquals(2, loader.getPageFaultHandler().getEvictionCount());
        assertEquals(2, readModuleWord(loader, module, "calls"));
        assertNoFallback(log);
    }

    @Test
    void guestPageFaultHandlerServesAndEvictsWithoutJavaHandler()
            throws Exception {
        Loader loader = poolLoader();
        loader.load(userProgram("11-page-fault-handler-user.sysc"));
        Program module = kernelModule("11-page-fault-handler.sysc");
        LoadedKernelModule installed = loader.loadKernelModule(module);
        SyscUnit unit = parse("11-page-fault-handler.sysc");
        SyscKernelModules.installInterruptHandlers(loader, unit, installed);

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first, 200000));
        assertEquals("O", loader.getConsole().getOutputText());
        assertEquals(0, loader.getPageFaultHandler().getServedFaultCount(),
                "the guest IDT handler replaces the Java strategy");
        assertEquals(4, readModuleWord(loader, module, "faults"));
        assertEquals(2, readModuleWord(loader, module, "evictions"));
        assertEquals(2, readModuleWord(loader, module, "nLoaded"));
    }

    @Test
    void structsAndUnsignedExampleRuns() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(userProgram("13-structs-u32.sysc"));
        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first, 20000));
    }

    @Test
    void synchronizationExampleIsSharedAndDeterministic() throws Exception {
        Program program = userProgram("14-synchronisation.sysc");
        EventLog firstLog = new EventLog();
        Loader firstRun = runSynchronizationExample(program, firstLog);
        Process first = firstRun.getKernel().getTable().getByPid(1);
        Process second = firstRun.getKernel().getTable().getByPid(2);

        int sharedAddress = program.getSymbols().get("sharedAtomic");
        assertEquals(physicalAddress(firstRun, first, sharedAddress),
                physicalAddress(firstRun, second, sharedAddress),
                "both processes translate the shared virtual page identically");
        int privateAddress = program.getSymbols().get("output");
        assertNotEquals(physicalAddress(firstRun, first, privateAddress),
                physicalAddress(firstRun, second, privateAddress),
                "private data remains process-local");
        assertEquals(1, readSharedWord(firstRun, program, "sharedAtomic", 4));
        assertEquals(0, readSharedWord(firstRun, program, "sharedSemaphore", 4));
        assertEquals(0, readSharedWord(firstRun, program, "sharedDone", 4));

        EventLog secondLog = new EventLog();
        Loader secondRun = runSynchronizationExample(program, secondLog);
        assertEquals(firstLog.getTexts(), secondLog.getTexts());
        assertEquals(firstRun.getCpu().getLogicalTime(),
                secondRun.getCpu().getLogicalTime());
        for (int i = 0; i < firstLog.size(); i++) {
            assertEquals(firstLog.getEntries().get(i).getLogicalTime(),
                    secondLog.getEntries().get(i).getLogicalTime());
        }
    }

    @Test
    void producerConsumerExamplePreservesEveryItem() throws Exception {
        Program program = userProgram("15-producer-consumer.sysc");
        Loader loader = loadCopies(program, 2);
        Process first = loader.getKernel().getRunning();

        assertEquals(0, runToEnd(loader, first, 200000));

        assertEquals("ABC", loader.getConsole().getOutputText());
        assertEquals(3, readSharedWord(loader, program, "produced", 0));
        assertEquals(3, readSharedWord(loader, program, "consumed", 0));
        assertEquals(3, readSharedWord(loader, program, "sharedBuffer", 0));
        assertEquals(6, readSharedWord(loader, program, "sum", 0));
        assertEquals(1, readSharedWord(loader, program, "emptyCount", 0));
        assertEquals(0, readSharedWord(loader, program, "fullCount", 0));
        assertEquals(0, readSharedWord(loader, program, "failure", 0));
        assertAllProcessesStopped(loader);
    }

    @Test
    void readersWritersExampleCombinesReadersAndExcludesWriter()
            throws Exception {
        Program program = userProgram("16-readers-writers.sysc");
        Loader loader = loadCopies(program, 3);
        Process first = loader.getKernel().getRunning();

        assertEquals(0, runToEnd(loader, first, 200000));

        assertEquals("W", loader.getConsole().getOutputText());
        assertEquals(2, readSharedWord(loader, program, "maxActiveReaders", 0));
        assertEquals(10, readSharedWord(loader, program, "readTotal", 0));
        assertEquals(6, readSharedWord(loader, program, "resourceValue", 0));
        assertEquals(1, readSharedWord(loader, program, "writeCount", 0));
        assertEquals(0, readSharedWord(loader, program, "activeReaders", 0));
        assertEquals(0, readSharedWord(loader, program, "writerActive", 0));
        assertEquals(1, readSharedWord(loader, program, "resourceCount", 0));
        assertEquals(0, readSharedWord(loader, program, "violation", 0));
        assertAllProcessesStopped(loader);
    }

    @Test
    void diningPhilosophersExampleCompletesWithoutDeadlock() throws Exception {
        Program program = userProgram("17-dining-philosophers.sysc");
        Loader loader = loadCopies(program, 3);
        Process first = loader.getKernel().getRunning();

        assertEquals(0, runToEnd(loader, first, 200000));

        assertEquals("ABC", loader.getConsole().getOutputText());
        for (int role = 0; role < 3; role++) {
            assertEquals(1, readSharedWord(loader, program, "meals", role * 4));
            assertEquals(0, readSharedWord(loader, program, "eating", role * 4));
            assertEquals(0, readSharedWord(loader, program, "syncWaitFor",
                    role * 4));
        }
        assertEquals(0, readSharedWord(loader, program, "activeEaters", 0));
        assertEquals(1, readSharedWord(loader, program, "maxActiveEaters", 0));
        assertEquals(0, readSharedWord(loader, program, "violation", 0));
        assertEquals(0, readSharedWord(loader, program, "fork0", 4));
        assertEquals(0, readSharedWord(loader, program, "fork1", 4));
        assertEquals(0, readSharedWord(loader, program, "fork2", 4));
        assertAllProcessesStopped(loader);
    }

    @Test
    void deadlockExampleReachesAStableWaitCycle() throws Exception {
        Program program = userProgram("18-deadlock.sysc");
        Loader loader = loadCopies(program, 2);

        runSteps(loader, 20000);

        assertEquals("AB", loader.getConsole().getOutputText());
        assertTrue(loader.getCpu().getState() != CpuState.STOPPED);
        assertTrue(loader.getCpu().getState() != CpuState.CRASHED);
        assertEquals(1, readSharedWord(loader, program, "lock0", 4));
        assertEquals(2, readSharedWord(loader, program, "lock1", 4));
        assertEquals(2, readSharedWord(loader, program, "syncWaitFor", 0));
        assertEquals(1, readSharedWord(loader, program, "syncWaitFor", 4));
        for (Process process : loader.getKernel().getTable().getAll()) {
            assertTrue(process.getState() != ProcessState.TERMINATED);
        }
    }

    @Test
    void bankersAlgorithmExampleFindsTheUniqueSafeSequence() throws Exception {
        Program program = userProgram("19-bankers-algorithm.sysc");
        Loader loader = new Loader(RAM);
        Process first = loader.load(program);

        assertEquals(0, runToEnd(loader, first, 200000));

        assertEquals("S", loader.getConsole().getOutputText());
        assertEquals(1, readSharedWord(loader, program, "bankSafeResult", 0));
        assertEquals(3, readSharedWord(loader, program, "bankSafeLength", 0));
        assertEquals(1, readSharedWord(loader, program, "bankSafe", 0));
        assertEquals(0, readSharedWord(loader, program, "bankSafe", 4));
        assertEquals(2, readSharedWord(loader, program, "bankSafe", 8));
        assertEquals(2, readSharedWord(loader, program, "bankWork", 0));
        assertEquals(2, readSharedWord(loader, program, "bankWork", 4));
        for (int process = 0; process < 3; process++) {
            assertEquals(1, readSharedWord(loader, program, "bankFinish",
                    process * 4));
        }
        assertAllProcessesStopped(loader);
    }

    private static Loader loadCopies(Program program, int count) {
        Loader loader = new Loader(RAM);
        loader.load(program);
        for (int index = 1; index < count; index++) {
            loader.createProcess(program);
        }
        return loader;
    }

    private static void assertAllProcessesStopped(Loader loader) {
        for (Process process : loader.getKernel().getTable().getAll()) {
            assertEquals(ProcessState.TERMINATED, process.getState());
            assertEquals(0, process.getExitCode());
            assertEquals(0, process.getFaultVector());
        }
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
    }

    private static void runSteps(Loader loader, int steps) {
        for (int index = 0; index < steps; index++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                return;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
    }

    private static Loader runSynchronizationExample(Program program, EventLog log)
            throws Exception {
        Loader loader = new Loader(RAM);
        Process first = loader.load(program);
        loader.createProcess(program);
        log.attach(loader.getCpu());
        assertEquals(0, runToEnd(loader, first, 200000));
        assertEquals("ABC", loader.getConsole().getOutputText());
        for (Process process : loader.getKernel().getTable().getAll()) {
            assertEquals(ProcessState.TERMINATED, process.getState());
            assertEquals(0, process.getExitCode());
        }
        return loader;
    }

    private static int physicalAddress(Loader loader, Process process,
            int virtualAddress) {
        int cr3 = process.getContext().getCr3();
        loader.getMmu().getTlb().reload(cr3);
        return loader.getMmu().translateAddress(virtualAddress, 3, cr3, false);
    }

    private static int readSharedWord(Loader loader, Program program,
            String symbol, int fieldOffset) {
        int offset = program.getSymbols().get(symbol) - Loader.SHARED_VA + fieldOffset;
        return loader.getMemory().readWord(loader.getSharedUserFrame() + offset);
    }

    private static Program userProgram(String fileName) throws Exception {
        SyscUnit unit = parse(fileName);
        return new Assembler().assemble(SyscCodeGenerator.generate(unit));
    }

    private static Program kernelModule(String fileName) throws Exception {
        SyscUnit unit = parse(fileName);
        return new Assembler().assemble(SyscCodeGenerator.generate(unit, false));
    }

    private static SyscUnit parse(String fileName) throws Exception {
        SyscUnit unit = new SyscParser(ExampleSources.read(fileName)).parseUnit();
        SyscAnalyzer.analyze(unit);
        return unit;
    }

    private static Loader poolLoader() {
        return new Loader(RAM, 1024, BootInfo.DEFAULT_MAX_PROCESSES,
                POOL_BYTES);
    }

    private static int runToEnd(Loader loader, Process first, int maxSteps) {
        for (int index = 0; index < maxSteps; index++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        assertEquals(ProcessState.TERMINATED, first.getState(),
                "faultVector " + first.getFaultVector());
        assertEquals(0, first.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        return first.getExitCode();
    }

    private static int readModuleWord(Loader loader, Program program,
            String symbol) throws Exception {
        int virtual = program.getSymbols().get(symbol);
        int physical = loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
        return loader.getMemory().readWord(physical);
    }

    private static void assertNoFallback(EventLog log) {
        assertTrue(log.getTexts().stream().noneMatch(
                text -> text.contains("upcall fallback:")), log.getTexts()
                .toString());
    }
}
