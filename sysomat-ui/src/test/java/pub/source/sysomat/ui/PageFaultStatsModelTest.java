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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.PageFaultHandler;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.ui.PageFaultStatsModel.ProcessStats;
import pub.source.sysomat.ui.PageFaultStatsModel.Sample;

/**
 * Headless tests for {@link PageFaultStatsModel}: the working-set and
 * rate math with manual events and a manually set logical time, the
 * per-process cr3 mapping, duplicate/window-change sample handling,
 * the event and sample bounds, the CSV export and the listener
 * attach/detach/reset behaviour against a real machine.
 */
class PageFaultStatsModelTest {

    /** A cr3 outside the RAM, mapped to no process context. */
    private static final int UNKNOWN_CR3 = 0x0BAD0000;

    private static Loader loader() {
        return TestMachines.sampleLoader();
    }

    private static int cr3Of(Loader loader, int index) {
        return loader.getKernel().getTable().getAll().get(index)
                .getContext().getCr3();
    }

    private static int pidOf(Loader loader, int index) {
        return loader.getKernel().getTable().getAll().get(index).getPid();
    }

    private static void time(Loader loader, long logicalTime) {
        loader.getCpu().setLogicalTime(logicalTime);
    }

    @Test
    @DisplayName("working set and rates follow the window semantics")
    void workingSetAndRateMath() {
        Loader loader = loader();
        int cr3 = cr3Of(loader, 0);
        int pid = pidOf(loader, 0);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);

        model.onPageAccess(cr3, 10, 50);
        model.onPageAccess(cr3, 11, 60);
        model.onPageAccess(cr3, 10, 70);
        model.onPageAccess(cr3, 20, 80);
        model.onPageFault(cr3, 20, 80);
        model.onPageFault(UNKNOWN_CR3, 5, 90);
        time(loader, 100);
        model.refresh();

        Sample sample = model.getLatestSample();
        assertNotNull(sample);
        assertEquals(100, sample.getLogicalTime());
        assertEquals(1000, sample.getWindowTicks());
        // duration = min(1000, max(1, 100)) = 100
        assertEquals(2, sample.getGlobalFaultsInWindow(),
                "the unknown cr3 counts globally too");
        assertEquals(20.0, sample.getGlobalRatePer1000Ticks(), 0.0001);

        assertEquals(1, sample.getProcesses().size());
        ProcessStats process = sample.getProcess(pid);
        assertNotNull(process);
        assertEquals(pid, process.getPid());
        assertEquals(cr3, process.getCr3());
        assertEquals(3, process.getWorkingSetSize(),
                "distinct pages 10, 11, 20");
        assertEquals(1, process.getFaultsInWindow(),
                "the unknown cr3 is not attributed to the process");
        assertEquals(10.0, process.getRatePer1000Ticks(), 0.0001);
        assertNull(sample.getProcess(999));
        assertEquals(0, sample.getDroppedEvents());
    }

    @Test
    @DisplayName("the window interval is inclusive and the duration capped")
    void windowSliceAndDuration() {
        Loader loader = loader();
        int cr3 = cr3Of(loader, 0);
        int pid = pidOf(loader, 0);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.setWindowTicks(30);

        model.onPageAccess(cr3, 30, 69);
        model.onPageAccess(cr3, 10, 70);
        model.onPageAccess(cr3, 11, 75);
        model.onPageAccess(cr3, 20, 80);
        model.onPageFault(cr3, 20, 80);
        model.onPageFault(UNKNOWN_CR3, 5, 90);
        model.onPageAccess(cr3, 31, 100);
        time(loader, 100);
        model.refresh();

        Sample sample = model.getLatestSample();
        // interval [70, 100] inclusive, duration = min(30, 100) = 30
        assertEquals(2, sample.getGlobalFaultsInWindow());
        assertEquals(2000.0 / 30, sample.getGlobalRatePer1000Ticks(), 0.0001);
        ProcessStats process = sample.getProcess(pid);
        assertEquals(4, process.getWorkingSetSize(),
                "page 30 at t=69 is outside, pages at t=70 and t=100 inside");
        assertEquals(1, process.getFaultsInWindow());
        assertEquals(1000.0 / 30, process.getRatePer1000Ticks(), 0.0001);

        Loader smallLoader = loader();
        PageFaultStatsModel small = new PageFaultStatsModel(smallLoader);
        small.onPageFault(cr3Of(smallLoader, 0), 1, 5);
        time(smallLoader, 10);
        small.refresh();
        assertEquals(100.0,
                small.getLatestSample().getGlobalRatePer1000Ticks(), 0.0001,
                "duration = min(1000, 10) = 10");

        Loader zero = loader();
        PageFaultStatsModel atZero = new PageFaultStatsModel(zero);
        atZero.onPageFault(cr3Of(zero, 0), 1, 0);
        time(zero, 0);
        atZero.refresh();
        assertEquals(1000.0,
                atZero.getLatestSample().getGlobalRatePer1000Ticks(), 0.0001,
                "duration = min(1000, max(1, 0)) = 1");
    }

    @Test
    @DisplayName("no duplicate samples while the machine is paused")
    void noDuplicateSamplesWhenPaused() {
        Loader loader = loader();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        time(loader, 100);
        model.refresh();
        assertEquals(1, model.getSamples().size());
        Sample first = model.getLatestSample();
        model.refresh();
        assertEquals(1, model.getSamples().size());
        assertSame(first, model.getLatestSample(),
                "an unchanged logical time publishes no new sample");
        time(loader, 101);
        model.refresh();
        assertEquals(2, model.getSamples().size());
    }

    @Test
    @DisplayName("a window change recomputes and replaces the latest sample")
    void windowChangeReplacesLatestSample() {
        Loader loader = loader();
        int cr3 = cr3Of(loader, 0);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.onPageAccess(cr3, 1, 50);
        model.onPageAccess(cr3, 2, 60);
        model.onPageFault(cr3, 2, 60);
        time(loader, 100);
        model.refresh();
        assertEquals(1, model.getSamples().size());
        assertEquals(1, model.getLatestSample().getGlobalFaultsInWindow());

        model.setWindowTicks(30);
        model.refresh();
        assertEquals(1, model.getSamples().size(),
                "the latest sample is replaced, not duplicated");
        Sample replaced = model.getLatestSample();
        assertEquals(30, replaced.getWindowTicks());
        assertEquals(100, replaced.getLogicalTime());
        assertEquals(0, replaced.getGlobalFaultsInWindow(),
                "the fault at t=60 is outside [70, 100]");

        model.onPageAccess(cr3, 5, 120);
        model.onPageFault(cr3, 5, 120);
        time(loader, 130);
        model.refresh();
        assertEquals(2, model.getSamples().size());
        Sample latest = model.getLatestSample();
        assertEquals(30, latest.getWindowTicks());
        assertEquals(1, latest.getGlobalFaultsInWindow());
        assertEquals(1000.0 / 30, latest.getGlobalRatePer1000Ticks(), 0.0001);
        assertEquals(1, latest.getProcess(pidOf(loader, 0))
                .getWorkingSetSize());
    }

    @Test
    @DisplayName("enlarging the window retains history outside the old window")
    void enlargingWindowRetainsHistory() {
        Loader loader = loader();
        int cr3 = cr3Of(loader, 0);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.onPageAccess(cr3, 42, 500);
        model.onPageFault(cr3, 42, 500);
        time(loader, 2000);
        model.refresh();
        assertEquals(0, model.getLatestSample().getGlobalFaultsInWindow(),
                "the default window starts at t=1000");

        model.setWindowTicks(2000);
        model.refresh();
        Sample enlarged = model.getLatestSample();
        assertEquals(1, enlarged.getGlobalFaultsInWindow(),
                "pruning under the old window must not lose history");
        assertEquals(1, enlarged.getProcess(pidOf(loader, 0))
                .getWorkingSetSize());
    }

    @Test
    @DisplayName("events map to processes via cr3 at sample time")
    void perProcessMapping() throws Exception {
        Loader loader = loader();
        loader.createProcess(new Assembler().assemble(TestMachines.SAMPLE));
        int cr3a = cr3Of(loader, 0);
        int cr3b = cr3Of(loader, 1);
        int pidA = pidOf(loader, 0);
        int pidB = pidOf(loader, 1);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);

        model.onPageAccess(cr3a, 1, 10);
        model.onPageAccess(cr3b, 2, 10);
        model.onPageAccess(cr3b, 2, 11);
        model.onPageAccess(cr3b, 3, 12);
        model.onPageFault(cr3b, 3, 12);
        model.onPageFault(UNKNOWN_CR3, 9, 13);
        time(loader, 100);
        model.refresh();

        Sample sample = model.getLatestSample();
        assertEquals(2, sample.getProcesses().size());
        ProcessStats a = sample.getProcess(pidA);
        assertEquals(cr3a, a.getCr3());
        assertEquals(1, a.getWorkingSetSize());
        assertEquals(0, a.getFaultsInWindow());
        ProcessStats b = sample.getProcess(pidB);
        assertEquals(cr3b, b.getCr3());
        assertEquals(2, b.getWorkingSetSize(), "pages 2 and 3");
        assertEquals(1, b.getFaultsInWindow());
        assertEquals(10.0, b.getRatePer1000Ticks(), 0.0001);
        assertEquals(2, sample.getGlobalFaultsInWindow(),
                "the unmapped cr3 fault counts globally");
        assertEquals(20.0, sample.getGlobalRatePer1000Ticks(), 0.0001);
    }

    @Test
    @DisplayName("a fault without a preceding access stays out of the working set")
    void faultWithoutAccessNotInWorkingSet() {
        Loader loader = loader();
        int cr3 = cr3Of(loader, 0);
        int pid = pidOf(loader, 0);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        // The handler reports the access before the fault of the same
        // translation; a bare fault event must not invent a working set.
        model.onPageFault(cr3, 77, 10);
        time(loader, 100);
        model.refresh();

        Sample sample = model.getLatestSample();
        assertEquals(1, sample.getGlobalFaultsInWindow());
        ProcessStats process = sample.getProcess(pid);
        assertEquals(0, process.getWorkingSetSize());
        assertEquals(1, process.getFaultsInWindow());
    }

    @Test
    @DisplayName("raw events are bounded and drops are counted")
    void boundedEventsAndDropped() {
        Loader loader = loader();
        int cr3 = cr3Of(loader, 0);
        int pid = pidOf(loader, 0);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        int total = PageFaultStatsModel.MAX_EVENTS + 25;
        for (int page = 0; page < total; page++) {
            model.onPageAccess(cr3, page, 5);
        }
        assertEquals(25, model.getDroppedEvents());
        time(loader, 5);
        model.refresh();
        Sample sample = model.getLatestSample();
        assertEquals(25, sample.getDroppedEvents());
        assertEquals(PageFaultStatsModel.MAX_EVENTS,
                sample.getProcess(pid).getWorkingSetSize(),
                "the oldest 25 events were dropped, the rest retained");
    }

    @Test
    @DisplayName("samples are bounded at 10000")
    void boundedSamples() {
        Loader loader = loader();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        int total = PageFaultStatsModel.MAX_SAMPLES + 5;
        for (int t = 1; t <= total; t++) {
            time(loader, t);
            model.refresh();
        }
        List<Sample> samples = model.getSamples();
        assertEquals(PageFaultStatsModel.MAX_SAMPLES, samples.size());
        assertEquals(6, samples.get(0).getLogicalTime(),
                "the oldest five samples were evicted");
        assertEquals(total, model.getLatestSample().getLogicalTime());
        assertEquals(0, model.getDroppedEvents(),
                "sample eviction is not an event drop");
    }

    @Test
    @DisplayName("CSV contains every sample with a global and per-process row")
    void csvContainsEverySampleAndProcess() throws Exception {
        Loader loader = loader();
        loader.createProcess(new Assembler().assemble(TestMachines.SAMPLE));
        int cr3a = cr3Of(loader, 0);
        int cr3b = cr3Of(loader, 1);
        int pidA = pidOf(loader, 0);
        int pidB = pidOf(loader, 1);
        PageFaultStatsModel model = new PageFaultStatsModel(loader);

        model.onPageAccess(cr3a, 1, 10);
        model.onPageAccess(cr3a, 2, 10);
        model.onPageFault(cr3a, 2, 10);
        model.onPageAccess(cr3b, 7, 20);
        time(loader, 100);
        model.refresh();
        model.onPageAccess(cr3b, 8, 150);
        model.onPageFault(cr3b, 8, 150);
        time(loader, 200);
        model.refresh();

        String hexA = String.format(java.util.Locale.ROOT, "%08X", cr3a);
        String hexB = String.format(java.util.Locale.ROOT, "%08X", cr3b);
        String expected = PageFaultStatsModel.CSV_HEADER + "\n"
                + "100,0,00000000,3,1,10.000,1000,0\n"
                + "100," + pidA + "," + hexA + ",2,1,10.000,1000,0\n"
                + "100," + pidB + "," + hexB + ",1,0,0.000,1000,0\n"
                + "200,0,00000000,4,2,10.000,1000,0\n"
                + "200," + pidA + "," + hexA + ",2,1,5.000,1000,0\n"
                + "200," + pidB + "," + hexB + ",2,1,5.000,1000,0\n";
        assertEquals(expected, model.toCsv());
    }

    @Test
    @DisplayName("invalid arguments are rejected")
    void invalidArguments() {
        Loader loader = loader();
        assertThrows(IllegalArgumentException.class,
                () -> new PageFaultStatsModel(null));
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        assertThrows(IllegalArgumentException.class,
                () -> model.setWindowTicks(0));
        assertThrows(IllegalArgumentException.class,
                () -> model.setWindowTicks(-5));
        assertThrows(IllegalArgumentException.class,
                () -> model.setWindowTicks(
                        PageFaultStatsModel.MAX_WINDOW_TICKS + 1));
        assertThrows(IllegalArgumentException.class,
                () -> model.setLoader(null));
        assertEquals(1000, model.getWindowTicks(),
                "the previous window survives rejected changes");
    }

    @Test
    @DisplayName("the listener attaches, detaches and resets with the loader")
    void listenerAttachDetachReset() throws Exception {
        Loader loaderA = poolLoader();
        Loader loaderB = poolLoader();
        int pidA = loaderA.getKernel().getRunning().getPid();
        int pidB = loaderB.getKernel().getRunning().getPid();
        PageFaultStatsModel model = new PageFaultStatsModel(loaderA);

        loaderA.getCpu().run(50);
        model.refresh();
        Sample first = model.getLatestSample();
        assertNotNull(first);
        assertTrue(first.getGlobalFaultsInWindow() > 0,
                "the real data fault reaches the model");
        assertTrue(first.getProcess(pidA).getWorkingSetSize() > 0,
                "real accesses reach the model");

        // Re-setting the same loader must detach first; otherwise
        // addStatisticsListener would reject the duplicate.
        model.setLoader(loaderA);
        assertTrue(model.getSamples().isEmpty(), "history is reset");
        assertEquals(0, model.getDroppedEvents());
        assertEquals(0, model.getSelectedPid());
        loaderA.getCpu().run(50);
        model.refresh();
        assertTrue(model.getLatestSample().getProcess(pidA)
                .getWorkingSetSize() > 0, "re-attached to the same machine");

        // Bind to B: A must no longer notify the model. A witness on
        // A's handler proves A really keeps generating events.
        model.setLoader(loaderB);
        assertTrue(model.getSamples().isEmpty());
        long[] witness = {0};
        loaderA.getPageFaultHandler().addStatisticsListener(
                new PageFaultHandler.StatisticsListener() {
                    @Override
                    public void onPageAccess(int cr3, int virtualPage,
                            long logicalTime) {
                        witness[0]++;
                    }
                });
        loaderA.getCpu().run(50);
        long timeA = loaderA.getCpu().getLogicalTime();
        assertTrue(witness[0] > 0, "A still generates events after detach");
        time(loaderB, timeA);
        model.refresh();
        String[] rows = model.toCsv().split("\n");
        String globalRow = null;
        for (String row : rows) {
            if (row.startsWith(timeA + ",0,")) {
                globalRow = row;
            }
        }
        assertNotNull(globalRow, "a global CSV row exists");
        String[] columns = globalRow.split(",");
        assertEquals("0", columns[3],
                "A's post-detach accesses never reached the model");
        assertEquals("0", columns[4],
                "A's post-detach faults never reached the model");

        // B is attached: its own events flow into the model.
        loaderB.getCpu().run(50);
        model.refresh();
        Sample fromB = model.getLatestSample();
        assertTrue(fromB.getGlobalFaultsInWindow() > 0);
        assertTrue(fromB.getProcess(pidB).getWorkingSetSize() > 0);
        assertEquals(cr3Of(loaderB, 0), fromB.getProcess(pidB).getCr3(),
                "B's row carries B's address space");
    }

    /**
     * @return a machine with a two-page frame pool running the sample
     *         program, whose first data write faults into the Java
     *         handler
     */
    private static Loader poolLoader() throws Exception {
        Loader loader = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(TestMachines.SAMPLE));
        return loader;
    }
}
