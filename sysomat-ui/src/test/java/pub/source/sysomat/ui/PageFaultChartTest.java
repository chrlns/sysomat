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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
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
    void zeroValuedIsolatedPointIsNotClippedAtBottom() {
        Loader loader = TestMachines.sampleLoader();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        loader.getCpu().setLogicalTime(100);
        model.refresh();

        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), 0,
                Messages.forLocale(Locale.ENGLISH));
        BufferedImage image = chart.render(640, 480);
        int[] axis = horizontalAxis(image, RetroPalette.WORKBENCH.ink(), 0);

        assertTrue(countColorBelow(image, PageFaultChart.GLOBAL_COLOR,
                axis[0] + 1) > 0,
                "the lower half of a zero-valued marker must remain visible");
    }

    @Test
    void maximumValuedIsolatedPointIsNotClippedAtTop() {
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
        int[] axis = verticalAxis(image, RetroPalette.WORKBENCH.ink(), 0);

        assertTrue(countColorAbove(image, PageFaultChart.GLOBAL_COLOR,
                axis[1]) > 0,
                "the upper half of a maximum-valued marker must remain visible");
    }

    @Test
    void isolatedProcessPointIsNotClippedAtLeft() {
        Loader loader = TestMachines.sampleLoader();
        int pid = loader.getKernel().getRunning().getPid();
        int cr3 = loader.getKernel().getRunning().getContext().getCr3();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.onPageAccess(cr3, 7, 50);
        model.onPageFault(cr3, 7, 50);
        model.onPageFault(0x0BAD0000, 9, 50);
        loader.getCpu().setLogicalTime(100);
        model.refresh();
        loader.getKernel().getTable().reset();
        loader.getCpu().setLogicalTime(200);
        model.refresh();

        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), pid,
                Messages.forLocale(Locale.ENGLISH));
        BufferedImage image = chart.render(640, 480);
        int[] axis = verticalAxis(image, RetroPalette.WORKBENCH.ink(), 0);

        assertTrue(countColorLeftOf(image, PageFaultChart.PROCESS_COLOR,
                axis[0]) > 0,
                "the left half of an isolated process marker must remain visible");
    }

    @Test
    void isolatedProcessPointIsNotClippedAtRight() throws Exception {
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
        loader.getCpu().setLogicalTime(200);
        model.refresh();

        PageFaultChart chart = new PageFaultChart();
        chart.setData(model.getSamples(), pid,
                Messages.forLocale(Locale.ENGLISH));
        BufferedImage image = chart.render(640, 480);
        int[] axis = horizontalAxis(image, RetroPalette.WORKBENCH.ink(), 0);

        assertTrue(countColorRightOf(image, PageFaultChart.PROCESS_COLOR,
                axis[1]) > 0,
                "the right half of an isolated process marker must remain visible");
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
        assertEquals(0, countColorBelow(narrow, PageFaultChart.GLOBAL_COLOR, 0),
                "the resize hint must not be mixed with a partial series");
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

    @Test
    void emptyChartKeepsThemeAwareAxesAndReadableMessage() {
        for (Theme theme : Theme.values()) {
            PageFaultChart chart = new PageFaultChart();
            chart.applyTheme(theme);
            chart.setData(List.of(), 0, Messages.forLocale(Locale.GERMAN));
            BufferedImage image = chart.render(320, 240);
            RetroPalette palette = RetroPalette.forTheme(theme);

            assertEquals(palette.panel().getRGB(), image.getRGB(0, 0),
                    "the empty chart background follows the theme");
            assertTrue(countColorBelow(image, palette.ink(), 0) > 0,
                    "axes and the empty-state message use theme ink");
            assertTrue(countNonBackground(image, palette.panel()) > 0,
                    "the empty state is not a blank image");
        }
    }

    @Test
    void chartSeriesFollowBothThemePalettes() {
        Loader loader = TestMachines.sampleLoader();
        int pid = loader.getKernel().getRunning().getPid();
        int cr3 = loader.getKernel().getRunning().getContext().getCr3();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        model.onPageAccess(cr3, 7, 50);
        model.onPageFault(cr3, 7, 50);
        loader.getCpu().setLogicalTime(100);
        model.refresh();

        for (Theme theme : Theme.values()) {
            PageFaultChart chart = new PageFaultChart();
            chart.applyTheme(theme);
            chart.setData(model.getSamples(), pid,
                    Messages.forLocale(Locale.ENGLISH));
            BufferedImage image = chart.render(640, 480);
            RetroPalette palette = RetroPalette.forTheme(theme);

            assertEquals(palette.panel().getRGB(), image.getRGB(0, 0));
            assertTrue(countColorBelow(image, palette.chartGlobal(), 40) > 0,
                    "global series uses the active palette");
            assertTrue(countColorBelow(image, palette.chartProcess(), 40) > 0,
                    "process series uses the active palette");
            assertTrue(countColorBelow(image, palette.chartWorkingSet(), 40) > 0,
                    "working-set series uses the active palette");
        }
    }

    @Test
    void chartColorsHaveSufficientContrast() {
        for (RetroPalette palette : new RetroPalette[] {
                RetroPalette.WORKBENCH, RetroPalette.PHOSPHOR}) {
            assertTrue(contrast(palette.ink(), palette.panel()) >= 4.5,
                    "axis and message text need at least 4.5:1 contrast");
            assertTrue(contrast(palette.chartGlobal(), palette.panel()) >= 3.0,
                    "global series needs at least 3:1 contrast");
            assertTrue(contrast(palette.chartProcess(), palette.panel()) >= 3.0,
                    "process series needs at least 3:1 contrast");
            assertTrue(contrast(palette.chartWorkingSet(), palette.panel()) >= 3.0,
                    "working-set series needs at least 3:1 contrast");
        }
    }

    @Test
    void timeAxisUsesASecondLineBeforeLabelsCollide() {
        BufferedImage image = new BufferedImage(1, 1,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            FontMetrics metrics = graphics.getFontMetrics();
            assertEquals(1, PageFaultChart.timeAxisRows(metrics, 300, 100, 200));
            assertEquals(2, PageFaultChart.timeAxisRows(metrics, 40,
                    1_000_000, 2_000_000));
        } finally {
            graphics.dispose();
        }
    }

    @Test
    void scaleLabelsUseTheSameRoundedScaleAsTheDrawing() {
        Messages english = Messages.forLocale(Locale.ENGLISH);
        Messages german = Messages.forLocale(Locale.GERMAN);
        double top = PageFaultChart.rateScaleTop(1.24);

        assertEquals(1.3, top);
        assertEquals("1.3",
                PageFaultChart.formatScaleRate(english, top, 1));
        assertEquals("0.65",
                PageFaultChart.formatScaleRate(english, top / 2.0, 2));
        assertEquals("0,65",
                PageFaultChart.formatScaleRate(german, top / 2.0, 2));
        assertEquals(0.05, PageFaultChart.rateScaleTop(0.05));
        assertEquals("0.025", PageFaultChart.formatScaleRate(english,
                PageFaultChart.rateScaleTop(0.05) / 2.0, 3));
    }

    @Test
    void timeAxisRejectsValuesThatWouldNeedEllipsizing() {
        BufferedImage image = new BufferedImage(1, 1,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            FontMetrics metrics = graphics.getFontMetrics();
            assertFalse(PageFaultChart.timeAxisFits(metrics, 40,
                    1_000_000, 2_000_000, 2));
            assertTrue(PageFaultChart.timeAxisFits(metrics, 300,
                    100, 200, 1));
        } finally {
            graphics.dispose();
        }
    }

    @Test
    void pngAndSwingRenderingUseTheSameFontMetrics() {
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
        chart.setSize(640, 480);
        chart.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 17));

        BufferedImage png = chart.render(640, 480);
        BufferedImage live = new BufferedImage(640, 480,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = live.createGraphics();
        try {
            // Deliberately use different incoming hints. paintChart must
            // normalize them just as it does for the PNG graphics context.
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(chart.getBackground());
            graphics.fillRect(0, 0, 640, 480);
            chart.paint(graphics);
        } finally {
            graphics.dispose();
        }

        assertArrayEquals(
                live.getRGB(0, 0, 640, 480, null, 0, 640),
                png.getRGB(0, 0, 640, 480, null, 0, 640),
                "PNG and live painting must use identical layout metrics");
    }

    @Test
    void denseIsolatedProcessPointsAreThinned() {
        Loader loader = TestMachines.sampleLoader();
        int pid = loader.getKernel().getRunning().getPid();
        var context = loader.getKernel().getRunning().getContext();
        PageFaultStatsModel model = new PageFaultStatsModel(loader);
        for (int time = 1; time <= 120; time++) {
            if (time % 2 == 0) {
                loader.getKernel().getTable().reset();
            } else if (loader.getKernel().getTable().size() == 0) {
                loader.getKernel().getTable().add(context);
            }
            loader.getCpu().setLogicalTime(time);
            model.refresh();
        }
        PageFaultChart chart = new PageFaultChart();
        // Keep the marker-thinning assertion independent of desktop font metrics.
        chart.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        chart.setData(model.getSamples(), pid,
                Messages.forLocale(Locale.ENGLISH));

        BufferedImage image = chart.render(240, 240);
        int processPixels = countColorBelow(image,
                PageFaultChart.PROCESS_COLOR, 40);
        assertTrue(processPixels > 0, "isolated process points remain visible");
        assertTrue(longestHorizontalRun(image, PageFaultChart.PROCESS_COLOR, 40)
                <= 6, "dense isolated markers must not form a continuous band");
    }

    @Test
    void leftMarginIncludesWiderMiddleLabels() {
        BufferedImage image = new BufferedImage(1, 1,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            FontMetrics metrics = graphics.getFontMetrics();
            int margin = PageFaultChart.leftMargin(metrics,
                    "0.001", "0.0005", "1", null);
            assertTrue(margin >= metrics.stringWidth("0.0005") + 12,
                    "the widest scale label must determine the left margin");
        } finally {
            graphics.dispose();
        }
    }

    private static double contrast(Color first, Color second) {
        double firstLuminance = luminance(first);
        double secondLuminance = luminance(second);
        double lighter = Math.max(firstLuminance, secondLuminance);
        double darker = Math.min(firstLuminance, secondLuminance);
        return (lighter + 0.05) / (darker + 0.05);
    }

    private static double luminance(Color color) {
        double red = linear(color.getRed() / 255.0);
        double green = linear(color.getGreen() / 255.0);
        double blue = linear(color.getBlue() / 255.0);
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
    }

    private static double linear(double value) {
        return value <= 0.04045 ? value / 12.92
                : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static int longestHorizontalRun(BufferedImage image, Color color,
            int startY) {
        int rgb = color.getRGB();
        int longest = 0;
        for (int y = startY; y < image.getHeight(); y++) {
            int current = 0;
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    current++;
                    longest = Math.max(longest, current);
                } else {
                    current = 0;
                }
            }
        }
        return longest;
    }

    private static int[] horizontalAxis(BufferedImage image, Color color,
            int occurrence) {
        int rgb = color.getRGB();
        int found = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            int count = 0;
            int end = -1;
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    count++;
                    end = x;
                }
            }
            if (count > image.getWidth() / 2) {
                if (found == occurrence) {
                    return new int[] {y, end};
                }
                found++;
            }
        }
        throw new AssertionError("horizontal axis not found");
    }

    private static int[] verticalAxis(BufferedImage image, Color color,
            int occurrence) {
        int rgb = color.getRGB();
        int found = 0;
        for (int x = 0; x < image.getWidth(); x++) {
            int longest = 0;
            int longestStart = -1;
            int start = -1;
            for (int y = 0; y < image.getHeight(); y++) {
                if (image.getRGB(x, y) == rgb) {
                    if (start < 0) {
                        start = y;
                    }
                    if (y - start + 1 > longest) {
                        longest = y - start + 1;
                        longestStart = start;
                    }
                } else {
                    start = -1;
                }
            }
            if (longest > image.getHeight() / 8) {
                if (found == occurrence) {
                    return new int[] {x, longestStart,
                        longestStart + longest - 1};
                }
                found++;
            }
        }
        throw new AssertionError("vertical axis not found");
    }

    private static int countColorAbove(BufferedImage image, Color color,
            int endY) {
        int rgb = color.getRGB();
        int count = 0;
        for (int y = 0; y < endY; y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countColorLeftOf(BufferedImage image, Color color,
            int endX) {
        int rgb = color.getRGB();
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < endX; x++) {
                if (image.getRGB(x, y) == rgb) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countColorRightOf(BufferedImage image, Color color,
            int startX) {
        int rgb = color.getRGB();
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = startX + 1; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    count++;
                }
            }
        }
        return count;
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
