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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.ui.PageFaultStatsModel.Sample;

/** Headless rendering tests for {@link PageFaultChart}. */
class PageFaultChartTest {

    @Test
    void renderDrawsGlobalProcessAndWorkingSetSeries() {
        Loader loader = TestMachines.sampleLoader();
        int pid = loader.getKernel().getRunning().getPid();
        int cr3 = loader.getKernel().getRunning().getContext().getCr3();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.onPageAccess(cr3, 7, 50);
        model.onPageFault(cr3, 7, 50);
        model.onPageFault(0x0BAD0000, 9, 60);
        loader.getCpu().setLogicalTime(100);
        model.refresh();
        model.onPageAccess(cr3, 8, 150);
        model.onPageFault(cr3, 8, 150);
        loader.getCpu().setLogicalTime(200);
        model.refresh();

        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), pid,
                Messages.forLocale(Locale.ENGLISH));
        BufferedImage image = chart.render(640, 480);

        assertEquals(640, image.getWidth());
        assertEquals(480, image.getHeight());
        assertTrue(countColorBelow(image, PageFaultChart.GLOBAL_COLOR, 40) > 0,
                "the global rate series is painted below the legend");
        assertTrue(countColorBelow(image, PageFaultChart.PROCESS_COLOR, 40) > 0,
                "the selected-process rate series is painted below the legend");
        assertTrue(countColorBelow(image, PageFaultChart.WORKING_SET_COLOR, 40) > 0,
                "the selected-process working set is painted below the legend");
    }

    @Test
    void denseZeroSamplesFormAThinLineInsteadOfMarkerBlocks() {
        Loader loader = TestMachines.sampleLoader();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        for (int time = 1; time <= 80; time++) {
            loader.getCpu().setLogicalTime(time);
            model.refresh();
        }
        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), 0,
                Messages.forLocale(Locale.ENGLISH));

        BufferedImage image = chart.render(640, 480);
        int redPixels = countColorBelow(image, PageFaultChart.GLOBAL_COLOR, 40);
        assertTrue(redPixels > 500 && redPixels < 1800,
                "dense zero values need a present but thin line: " + redPixels);
    }

    @Test
    void isolatedProcessPointInLongerHistoryRemainsVisible() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        loader.getCpu().setLogicalTime(100);
        model.refresh();
        loader.createProcess(new Assembler().assemble(TestMachines.SAMPLE));
        int pid = loader.getKernel().getTable().getAll().get(1).getPid();
        int cr3 = loader.getKernel().getTable().getAll().get(1)
                .getContext().getCr3();
        model.onPageAccess(cr3, 7, 150);
        model.onPageFault(cr3, 7, 150);
        model.onPageFault(0x0BAD0000, 9, 150);
        loader.getCpu().setLogicalTime(200);
        model.refresh();

        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), pid,
                Messages.forLocale(Locale.ENGLISH));
        BufferedImage image = chart.render(640, 480);
        assertTrue(countColorBelow(image, PageFaultChart.PROCESS_COLOR, 40) > 0,
                "an isolated process rate point is not dropped");
        assertTrue(countColorBelow(image, PageFaultChart.WORKING_SET_COLOR, 40) > 0,
                "an isolated working-set point is not dropped");
    }

    @Test
    void coincidentIsolatedPointsKeepBothSeriesVisible() {
        Loader loader = TestMachines.sampleLoader();
        int pid = loader.getKernel().getRunning().getPid();
        int cr3 = loader.getKernel().getRunning().getContext().getCr3();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.onPageAccess(cr3, 7, 50);
        model.onPageFault(cr3, 7, 50);
        loader.getCpu().setLogicalTime(100);
        model.refresh();
        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), pid,
                Messages.forLocale(Locale.ENGLISH));

        BufferedImage image = chart.render(640, 480);
        assertTrue(countColorBelow(image, PageFaultChart.GLOBAL_COLOR, 40) > 0,
                "the global ring remains visible");
        assertTrue(countColorBelow(image, PageFaultChart.PROCESS_COLOR, 40) > 0,
                "the coincident process centre remains visible");
    }

    @Test
    void smallNonzeroRatesKeepVisiblePrecision() {
        Messages english = Messages.forLocale(Locale.ENGLISH);
        Messages german = Messages.forLocale(Locale.GERMAN);
        assertEquals("0.05", PageFaultChart.formatRate(english, 0.05));
        assertEquals("0.001", PageFaultChart.formatRate(english, 0.001));
        assertEquals("0.0005", PageFaultChart.formatRate(english, 0.0005));
        assertEquals("1.0", PageFaultChart.formatRate(english, 1.0));
        assertEquals("1.5",
                PageFaultChart.formatWorkingSetMiddle(english, 3));
        assertEquals("2.5",
                PageFaultChart.formatWorkingSetMiddle(english, 5));
        assertEquals("2.0",
                PageFaultChart.formatWorkingSetMiddle(english, 4));
        assertNull(PageFaultChart.formatWorkingSetMiddle(english, 1));
        assertEquals("0,05", PageFaultChart.formatRate(german, 0.05));
        assertEquals("1,5",
                PageFaultChart.formatWorkingSetMiddle(german, 3));
    }

    @Test
    void smallNonemptyChartShowsHintInsteadOfBlankImage() {
        Loader loader = TestMachines.sampleLoader();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        loader.getCpu().setLogicalTime(100);
        model.refresh();
        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), 0,
                Messages.forLocale(Locale.ENGLISH));

        BufferedImage image = chart.render(640, 219);
        assertTrue(countNonBackground(image, chart.getBackground()) > 0,
                "a small chart shows its resize hint instead of blank pixels");
        BufferedImage narrow = chart.render(200, 480);
        assertTrue(countNonBackground(narrow, chart.getBackground()) > 0,
                "the dynamic-margin guard also shows its resize hint");
    }

    @Test
    void emptyDataAndInvalidArgumentsAreHandled() {
        PageFaultChart chart = new PageFaultChart();
        Messages messages = Messages.forLocale(Locale.GERMAN);
        chart.setData(List.of(), 0, messages);
        BufferedImage image = chart.render(320, 240);
        assertEquals(320, image.getWidth());
        assertThrows(IllegalArgumentException.class,
                () -> chart.render(0, 100));
        assertThrows(IllegalArgumentException.class,
                () -> chart.render(100, -1));
        assertThrows(IllegalArgumentException.class,
                () -> chart.setData(null, 0, messages));
        List<Sample> samples = List.of();
        assertThrows(IllegalArgumentException.class,
                () -> chart.setData(samples, 0, null));
    }

    private static int countColorBelow(BufferedImage image, Color color,
            int startY) {
        int rgb = color.getRGB();
        int count = 0;
        for (int y = startY; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countNonBackground(BufferedImage image, Color background) {
        int rgb = background.getRGB();
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) != rgb) {
                    count++;
                }
            }
        }
        return count;
    }
}
