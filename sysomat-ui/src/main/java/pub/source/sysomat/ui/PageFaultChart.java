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

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;

import pub.source.sysomat.ui.PageFaultStatsModel.ProcessStats;
import pub.source.sysomat.ui.PageFaultStatsModel.Sample;

/**
 * The live page-fault chart of task T8.3: one or two labelled plots over
 * logical time — the global and selected-process fault rate (per 1000
 * ticks) on top and the selected-process working-set size below. All
 * natural-language texts come from the message bundle; the component
 * paints without any external chart dependency and can render itself
 * into a {@link BufferedImage} for the PNG export.
 *
 * <p>The data are the immutable {@link Sample} list of {@link
 * PageFaultStatsModel}; the component never touches the machine. Dense
 * contiguous series are drawn as clipped polylines without per-sample
 * markers. Isolated markers are spacing-limited and deterministically
 * downsampled in dense null-gap histories so they do not form marker bands;
 * CSV remains the authoritative representation of every sample. Axes, labels
 * and series use the active
 * {@link RetroPalette}; the layout reserves space for wrapped legends,
 * y-axis labels and logical-time labels instead of painting over them.</p>
 */
final class PageFaultChart extends JComponent {

    private static final long serialVersionUID = 1L;

    /** The Workbench colour of the global fault-rate polyline. */
    static final Color GLOBAL_COLOR = new Color(0xC0, 0x39, 0x2B);
    /** The Workbench colour of the selected-process fault-rate polyline. */
    static final Color PROCESS_COLOR = new Color(0x1F, 0x4E, 0xC4);
    /** The Workbench colour of the working-set polyline. */
    static final Color WORKING_SET_COLOR = new Color(0x1E, 0x7B, 0x34);

    private static final int MIN_LEFT = 56;
    private static final int RIGHT = 18;
    private static final int LEGEND_TOP = 16;
    private static final int LEGEND_ENTRY_GAP = 18;
    private static final int PLOT_GAP = 12;
    private static final int MIN_PLOT_WIDTH = 80;
    private static final int MIN_PLOT_HEIGHT = 36;
    private static final int MARKER_PADDING = 6;
    private static final int MIN_WIDTH = 240;
    private static final int MIN_HEIGHT = 160;

    private List<Sample> samples = List.of();
    private int selectedPid;
    private Messages messages;
    private RetroPalette palette = RetroPalette.WORKBENCH;

    PageFaultChart() {
        setOpaque(true);
        applyTheme(Theme.WORKBENCH);
        setPreferredSize(new Dimension(480, 360));
    }

    /** Applies the colours of the selected application theme. */
    void applyTheme(Theme newTheme) {
        palette = RetroPalette.forTheme(newTheme);
        setBackground(palette.panel());
        setForeground(palette.ink());
        repaint();
    }

    /**
     * Publishes new data and texts.
     *
     * @param newSamples  the retained samples, oldest first
     * @param newSelectedPid the process whose series are drawn, 0 for
     *        global only
     * @param newMessages the interface texts, not {@code null}
     */
    void setData(List<Sample> newSamples, int newSelectedPid,
            Messages newMessages) {
        if (newSamples == null || newMessages == null) {
            throw new IllegalArgumentException(
                    "samples and messages must not be null");
        }
        samples = List.copyOf(newSamples);
        selectedPid = newSelectedPid;
        messages = newMessages;
        repaint();
    }

    /**
     * Renders the current data into a new image, used for the PNG
     * export.
     *
     * @param width  the image width, at least 1
     * @param height the image height, at least 1
     * @return the rendered image
     * @throws IllegalArgumentException if a dimension is not positive
     */
    BufferedImage render(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException(
                    "dimensions must be positive: " + width + "x" + height);
        }
        BufferedImage image = new BufferedImage(
                width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = image.createGraphics();
        try {
            Color background = getBackground();
            g2.setColor(background != null ? background : palette.panel());
            g2.fillRect(0, 0, width, height);
            paintChart(g2, width, height);
        } finally {
            g2.dispose();
        }
        return image;
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        paintChart((Graphics2D) g, getWidth(), getHeight());
    }

    private void paintChart(Graphics2D g2, int width, int height) {
        // Use identical text metrics in both Swing painting and PNG rendering,
        // regardless of the hints installed by a look and feel.
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g2.setFont(getFont());
        Messages texts = messages;
        if (texts == null) {
            return;
        }
        if (width < MIN_WIDTH || height < MIN_HEIGHT) {
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }

        FontMetrics metrics = g2.getFontMetrics();
        boolean empty = samples.isEmpty();
        long minTime = 0;
        long maxTime = 0;
        double maxRate = 0.0;
        int maxWorkingSet = 0;
        boolean processSeen = false;
        if (!empty) {
            minTime = samples.get(0).getLogicalTime();
            maxTime = samples.get(samples.size() - 1).getLogicalTime();
            for (Sample sample : samples) {
                maxRate = Math.max(maxRate, sample.getGlobalRatePer1000Ticks());
                ProcessStats process = sample.getProcess(selectedPid);
                if (process != null) {
                    processSeen = true;
                    maxRate = Math.max(maxRate, process.getRatePer1000Ticks());
                    maxWorkingSet = Math.max(maxWorkingSet,
                            process.getWorkingSetSize());
                }
            }
        }
        boolean showProcess = !empty && selectedPid != 0 && processSeen;
        boolean showWorkingSet = showProcess;
        int rateDecimals = rateScaleDecimals(maxRate);
        double rateTop = rateScaleTop(maxRate);
        int workingSetTop = Math.max(1, maxWorkingSet);
        String rateValue = formatScaleRate(texts, rateTop, rateDecimals);
        String setValue = Integer.toString(workingSetTop);
        String rateMaximum = texts.get("pagefault.scaleMaximum", rateValue);
        String rateMiddle = formatScaleRate(texts, rateTop / 2.0,
                rateDecimals + 1);
        String setMaximum = texts.get("pagefault.scaleMaximum", setValue);
        String setMiddle = formatWorkingSetMiddle(texts, workingSetTop);

        int right = width - RIGHT;
        int left = leftMargin(metrics, rateMaximum, rateMiddle, setMaximum, setMiddle);
        int requiredPlotWidth = Math.max(MIN_PLOT_WIDTH,
                Math.max(metrics.stringWidth(texts.get("pagefault.rateAxis")),
                        metrics.stringWidth(texts.get("pagefault.timeAxis"))));
        if (showWorkingSet) {
            requiredPlotWidth = Math.max(requiredPlotWidth,
                    metrics.stringWidth(texts.get("pagefault.workingSetAxis")));
        }
        if (right - left < requiredPlotWidth) {
            // Long localized scale captions must not squeeze the plot or
            // truncate its unit-bearing title. Numeric-only extremes are
            // an understandable compact representation; the titles still
            // carry the units.
            rateMaximum = rateValue;
            setMaximum = setValue;
            left = leftMargin(metrics, rateMaximum, rateMiddle, setMaximum, setMiddle);
        }
        if (right - left < requiredPlotWidth) {
            // Never ellipsize a unit-bearing title to make a narrow plot
            // appear usable; ask for more space instead.
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }

        int timeRows = timeAxisRows(metrics, right - left, minTime, maxTime);
        if (!timeAxisFits(metrics, right - left, minTime, maxTime, timeRows)) {
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }
        List<LegendEntry> legendEntries = legendEntries(texts, showProcess);
        if (!empty && !legendFits(metrics, legendEntries, left, right)) {
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }
        int legendRows = empty ? 0
                : legendRows(metrics, legendEntries, left, right);
        int legendBottom = empty ? LEGEND_TOP
                : LEGEND_TOP + metrics.getAscent()
                        + (legendRows - 1) * metrics.getHeight()
                        + metrics.getDescent();
        int rateTitleBaseline = legendBottom + 6 + metrics.getAscent();
        int rateTopY = rateTitleBaseline + 6;
        int timeReserve = metrics.getAscent() + metrics.getDescent()
                + timeRows * metrics.getHeight() + 12;
        int gapAndTitle = showWorkingSet
                ? PLOT_GAP + metrics.getAscent() + 6 : 0;
        int plotCount = showWorkingSet ? 2 : 1;
        int plotHeight = (height - rateTopY - timeReserve - gapAndTitle)
                / plotCount;
        int minimumPlotHeight = Math.max(MIN_PLOT_HEIGHT,
                metrics.getHeight() + 8);
        if (plotHeight < minimumPlotHeight) {
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }

        int rateBottomY = rateTopY + plotHeight;
        int setTitleBaseline = 0;
        int setTopY = 0;
        int setBottomY = 0;
        int timeBottom = rateBottomY;
        if (showWorkingSet) {
            setTitleBaseline = rateBottomY + PLOT_GAP + metrics.getAscent();
            setTopY = setTitleBaseline + 6;
            setBottomY = setTopY + plotHeight;
            timeBottom = setBottomY;
        }
        boolean showMiddle = plotHeight >= 3 * metrics.getHeight();

        if (!empty) {
            drawLegend(g2, metrics, legendEntries, left, right);
        }
        drawPlotTitle(g2, texts.get("pagefault.rateAxis"), left,
                rateTitleBaseline);
        drawPlotFrame(g2, left, right, rateTopY, rateBottomY,
                rateMaximum, rateMiddle, showMiddle);
        if (showWorkingSet) {
            drawPlotTitle(g2, texts.get("pagefault.workingSetAxis"), left,
                    setTitleBaseline);
            drawPlotFrame(g2, left, right, setTopY, setBottomY,
                    setMaximum, setMiddle, showMiddle);
        }
        drawTimeAxis(g2, texts, left, right, timeBottom, minTime, maxTime,
                timeRows);

        if (empty) {
            drawWrappedCenteredMessage(g2, texts.get("pagefault.noData"),
                    left, right, rateTopY, rateBottomY);
        } else {
            drawRateSeries(g2, left, right, rateTopY, rateBottomY,
                    minTime, maxTime, rateTop, showProcess);
            if (showWorkingSet) {
                drawWorkingSetSeries(g2, left, right, setTopY, setBottomY,
                        minTime, maxTime, workingSetTop);
            }
        }
    }

    static int leftMargin(FontMetrics metrics, String... labels) {
        int widest = 0;
        for (String label : labels) {
            if (label != null) {
                widest = Math.max(widest, metrics.stringWidth(label));
            }
        }
        return Math.max(MIN_LEFT, widest + 12);
    }

    private void drawCenteredMessage(Graphics2D g2, String message,
            int width, int height) {
        drawWrappedCenteredMessage(g2, message, 0, width, 0, height);
    }

    /** Draws wrapped text without letting it cross the supplied bounds. */
    private void drawWrappedCenteredMessage(Graphics2D g2, String message,
            int left, int right, int top, int bottom) {
        FontMetrics metrics = g2.getFontMetrics();
        int availableWidth = Math.max(1, right - left - 8);
        List<String> lines = wrapText(metrics, message, availableWidth);
        int availableLines = Math.max(1, (bottom - top) / metrics.getHeight());
        if (lines.size() > availableLines) {
            lines = new ArrayList<>(lines.subList(0, availableLines));
            int last = lines.size() - 1;
            lines.set(last, fitText(metrics, lines.get(last) + " …",
                    availableWidth));
        }
        if (lines.isEmpty()) {
            return;
        }
        g2.setColor(palette.ink());
        int textHeight = lines.size() * metrics.getHeight();
        int baseline = top + Math.max(metrics.getAscent(),
                (bottom - top - textHeight) / 2 + metrics.getAscent());
        for (String line : lines) {
            int x = left + Math.max(0, (right - left
                    - metrics.stringWidth(line)) / 2);
            g2.drawString(line, x, baseline);
            baseline += metrics.getHeight();
        }
    }

    private static List<String> wrapText(FontMetrics metrics, String text,
            int maxWidth) {
        List<String> lines = new ArrayList<>();
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return lines;
        }
        StringBuilder line = new StringBuilder();
        for (String word : trimmed.split("\\s+")) {
            String candidate = line.length() == 0
                    ? word : line + " " + word;
            if (line.length() > 0
                    && metrics.stringWidth(candidate) > maxWidth) {
                lines.add(fitText(metrics, line.toString(), maxWidth));
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(candidate);
            }
        }
        if (line.length() > 0) {
            lines.add(fitText(metrics, line.toString(), maxWidth));
        }
        return lines;
    }

    private static String fitText(FontMetrics metrics, String text,
            int maxWidth) {
        if (metrics.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        if (maxWidth <= 0) {
            return "";
        }
        if (metrics.stringWidth(ellipsis) > maxWidth) {
            return "";
        }
        int end = text.length();
        while (end > 0 && metrics.stringWidth(
                text.substring(0, end) + ellipsis) > maxWidth) {
            end--;
        }
        return end == 0 ? ellipsis : text.substring(0, end) + ellipsis;
    }

    private List<LegendEntry> legendEntries(Messages texts,
            boolean showProcess) {
        List<LegendEntry> entries = new ArrayList<>();
        entries.add(new LegendEntry(palette.chartGlobal(),
                texts.get("pagefault.legend.global"), showProcess));
        if (showProcess) {
            entries.add(new LegendEntry(palette.chartProcess(),
                    texts.get("pagefault.legend.process", selectedPid), false));
            entries.add(new LegendEntry(palette.chartWorkingSet(),
                    texts.get("pagefault.legend.workingSet"), false));
        }
        return entries;
    }

    private static boolean legendFits(FontMetrics metrics,
            List<LegendEntry> entries, int left, int right) {
        int available = right - left;
        for (LegendEntry entry : entries) {
            if (legendEntryWidth(metrics, entry) > available) {
                return false;
            }
        }
        return true;
    }

    private static int legendRows(FontMetrics metrics,
            List<LegendEntry> entries, int left, int right) {
        int rows = 1;
        int x = left;
        for (LegendEntry entry : entries) {
            int entryWidth = legendEntryWidth(metrics, entry);
            if (x > left && x + entryWidth > right) {
                rows++;
                x = left;
            }
            x += entryWidth;
        }
        return rows;
    }

    private void drawLegend(Graphics2D g2, FontMetrics metrics,
            List<LegendEntry> entries, int left, int right) {
        int x = left;
        int y = LEGEND_TOP + metrics.getAscent();
        for (LegendEntry entry : entries) {
            int entryWidth = legendEntryWidth(metrics, entry);
            if (x > left && x + entryWidth > right) {
                x = left;
                y += metrics.getHeight();
            }
            g2.setColor(entry.color);
            g2.setStroke(seriesStroke(entry.dashed));
            g2.drawLine(x, y - 4, x + 18, y - 4);
            g2.setColor(palette.ink());
            g2.drawString(entry.label, x + 24, y);
            x += entryWidth;
        }
    }

    private static int legendEntryWidth(FontMetrics metrics,
            LegendEntry entry) {
        return 24 + metrics.stringWidth(entry.label) + LEGEND_ENTRY_GAP;
    }

    private void drawPlotTitle(Graphics2D g2, String title, int left,
            int baseline) {
        g2.setColor(palette.ink());
        // The layout reserves the complete title width before drawing.
        g2.drawString(title, left, baseline);
    }

    /** Draws one y axis with zero, optional middle and maximum labels. */
    private void drawPlotFrame(Graphics2D g2, int left, int right,
            int top, int bottom, String maximum, String middle,
            boolean showMiddle) {
        g2.setColor(palette.ink());
        g2.setStroke(new BasicStroke(1f));
        g2.drawLine(left, top, left, bottom);
        g2.drawLine(left, bottom, right, bottom);
        FontMetrics metrics = g2.getFontMetrics();
        drawYLabel(g2, metrics, "0", left, bottom + 4);
        drawYLabel(g2, metrics, maximum, left, top + metrics.getAscent());
        if (showMiddle && middle != null) {
            drawYLabel(g2, metrics, middle, left,
                    (top + bottom) / 2 + metrics.getAscent() / 2);
        }
    }

    private static void drawYLabel(Graphics2D g2, FontMetrics metrics,
            String label, int left, int baseline) {
        g2.drawString(label, left - metrics.stringWidth(label) - 6, baseline);
    }

    /** Returns whether the time labels need a second line. */
    static int timeAxisRows(FontMetrics metrics, int plotWidth,
            long minTime, long maxTime) {
        if (minTime == maxTime) {
            return 1;
        }
        String min = Long.toString(minTime);
        String max = Long.toString(maxTime);
        if (metrics.stringWidth(min) + metrics.stringWidth(max) + 16
                <= plotWidth) {
            return 1;
        }
        String range = min + " – " + max;
        return metrics.stringWidth(range) <= plotWidth ? 1 : 2;
    }

    /** Returns whether all logical-time values fit without ellipsizing. */
    static boolean timeAxisFits(FontMetrics metrics, int plotWidth,
            long minTime, long maxTime, int rows) {
        String min = Long.toString(minTime);
        String max = Long.toString(maxTime);
        if (minTime == maxTime) {
            return metrics.stringWidth(min) <= plotWidth;
        }
        if (rows == 2) {
            return Math.max(metrics.stringWidth(min),
                    metrics.stringWidth(max)) <= plotWidth;
        }
        return true;
    }

    /** Draws logical-time extremes and their unit wholly inside bounds. */
    private void drawTimeAxis(Graphics2D g2, Messages texts, int left,
            int right, int bottom, long minTime, long maxTime, int rows) {
        g2.setColor(palette.ink());
        FontMetrics metrics = g2.getFontMetrics();
        int plotWidth = right - left;
        int labelBaseline = bottom + metrics.getAscent() + 4;
        String min = Long.toString(minTime);
        String max = Long.toString(maxTime);
        if (minTime == maxTime) {
            g2.drawString(min, left + (plotWidth
                    - metrics.stringWidth(min)) / 2, labelBaseline);
        } else if (rows == 2) {
            g2.drawString(min, left, labelBaseline);
            g2.drawString(max, right - metrics.stringWidth(max),
                    labelBaseline + metrics.getHeight());
        } else if (metrics.stringWidth(min) + metrics.stringWidth(max) + 16
                <= plotWidth) {
            g2.drawString(min, left, labelBaseline);
            g2.drawString(max, right - metrics.stringWidth(max), labelBaseline);
        } else {
            String range = min + " – " + max;
            g2.drawString(range, left + (plotWidth
                    - metrics.stringWidth(range)) / 2, labelBaseline);
        }
        String title = texts.get("pagefault.timeAxis");
        int titleBaseline = labelBaseline + rows * metrics.getHeight() + 4;
        g2.drawString(title, left + (plotWidth
                - metrics.stringWidth(title)) / 2, titleBaseline);
    }

    private void drawRateSeries(Graphics2D g2, int left, int right,
            int top, int bottom, long minTime, long maxTime,
            double rateTop, boolean showProcess) {
        int plotWidth = right - left;
        int plotHeight = bottom - top;
        List<Point> globalPoints = new ArrayList<>(samples.size());
        for (Sample sample : samples) {
            globalPoints.add(new Point(
                    scaleX(sample.getLogicalTime(), minTime, maxTime,
                            left, plotWidth),
                    scaleY(sample.getGlobalRatePer1000Ticks(), rateTop,
                            bottom, plotHeight)));
        }
        if (showProcess) {
            List<Point> processPoints = new ArrayList<>(samples.size());
            for (Sample sample : samples) {
                ProcessStats process = sample.getProcess(selectedPid);
                if (process == null) {
                    processPoints.add(null);
                } else {
                    processPoints.add(new Point(
                            scaleX(sample.getLogicalTime(), minTime, maxTime,
                                    left, plotWidth),
                            scaleY(process.getRatePer1000Ticks(), rateTop,
                                    bottom, plotHeight)));
                }
            }
            drawSeriesClipped(g2, left, top, right, bottom,
                    palette.chartProcess(), processPoints, false, false);
        }
        // Draw the global series last as a dashed line when both series
        // overlap, so neither the global nor the process values disappear.
        drawSeriesClipped(g2, left, top, right, bottom,
                palette.chartGlobal(), globalPoints, showProcess, showProcess);
    }

    private void drawWorkingSetSeries(Graphics2D g2, int left, int right,
            int top, int bottom, long minTime, long maxTime,
            int workingSetTop) {
        int plotWidth = right - left;
        int plotHeight = bottom - top;
        List<Point> points = new ArrayList<>(samples.size());
        for (Sample sample : samples) {
            ProcessStats process = sample.getProcess(selectedPid);
            if (process == null) {
                points.add(null);
            } else {
                int y = bottom - (int) (process.getWorkingSetSize()
                        * (double) plotHeight / workingSetTop);
                points.add(new Point(scaleX(sample.getLogicalTime(),
                        minTime, maxTime, left, plotWidth), y));
            }
        }
        drawSeriesClipped(g2, left, top, right, bottom,
                palette.chartWorkingSet(), points, false, false);
    }

    /** Draws contiguous segments and keeps isolated points visible. */
    private static void drawSeriesClipped(Graphics2D g2, int left, int top,
            int right, int bottom, Color color, List<Point> points,
            boolean dashed, boolean hollowPoints) {
        Graphics2D copy = (Graphics2D) g2.create();
        try {
            copy.clipRect(left, top, right - left, bottom - top);
            drawSeriesLines(copy, color, points, dashed);
        } finally {
            copy.dispose();
        }
        copy = (Graphics2D) g2.create();
        try {
            copy.clipRect(left - MARKER_PADDING, top - MARKER_PADDING,
                    right - left + 2 * MARKER_PADDING,
                    bottom - top + 2 * MARKER_PADDING);
            drawSeriesMarkers(copy, color, points, dashed, hollowPoints);
        } finally {
            copy.dispose();
        }
    }

    private static void drawSeriesLines(Graphics2D g2, Color color,
            List<Point> points, boolean dashed) {
        g2.setColor(color);
        g2.setStroke(seriesStroke(dashed));
        for (int index = 1; index < points.size(); index++) {
            Point previous = points.get(index - 1);
            Point current = points.get(index);
            if (previous != null && current != null) {
                g2.drawLine(previous.x, previous.y, current.x, current.y);
            }
        }
    }

    private static void drawSeriesMarkers(Graphics2D g2, Color color,
            List<Point> points, boolean dashed, boolean hollowPoints) {
        g2.setColor(color);
        g2.setStroke(seriesStroke(dashed));
        int lastMarkerX = Integer.MIN_VALUE;
        for (int index = 0; index < points.size(); index++) {
            Point current = points.get(index);
            if (current == null) {
                continue;
            }
            Point previous = index == 0 ? null : points.get(index - 1);
            Point next = index + 1 == points.size()
                    ? null : points.get(index + 1);
            if (previous == null && next == null) {
                // Points are ordered by logical time, hence by x. Keeping
                // each new marker at least this far to the right of the last
                // one prevents dense null-gap series from becoming bands.
                // Dense isolated markers are deterministically downsampled;
                // CSV remains the authoritative representation of every sample.
                int clearance = hollowPoints ? 12 : 6;
                if (lastMarkerX == Integer.MIN_VALUE
                        || current.x - lastMarkerX >= clearance) {
                    if (hollowPoints) {
                        // A ring around a coincident process point keeps both
                        // colours visible; dashing alone would not affect
                        // fillOval.
                        g2.setStroke(new BasicStroke(2f));
                        g2.drawOval(current.x - 4, current.y - 4, 9, 9);
                        g2.setStroke(seriesStroke(dashed));
                    } else {
                        drawPoint(g2, current.x, current.y);
                    }
                    lastMarkerX = current.x;
                }
            }
        }
    }

    private static BasicStroke seriesStroke(boolean dashed) {
        return dashed
                ? new BasicStroke(2f, BasicStroke.CAP_BUTT,
                        BasicStroke.JOIN_ROUND, 1f,
                        new float[] {6f, 4f}, 0f)
                : new BasicStroke(2f);
    }

    private static void drawPoint(Graphics2D g2, int x, int y) {
        g2.fillOval(x - 2, y - 2, 5, 5);
    }

    private static int scaleX(long time, long minTime, long maxTime,
            int left, int plotWidth) {
        if (minTime == maxTime) {
            return left + plotWidth / 2;
        }
        return left + (int) ((time - minTime) * (double) plotWidth
                / (maxTime - minTime));
    }

    private static int scaleY(double value, double top, int bottom,
            int plotHeight) {
        return bottom - (int) (value * plotHeight / top);
    }

    /** Returns a scale maximum rounded up at the displayed precision. */
    static double rateScaleTop(double maximum) {
        if (maximum <= 0.0) {
            return 1.0;
        }
        double factor = Math.pow(10, rateScaleDecimals(maximum));
        return Math.ceil(maximum * factor) / factor;
    }

    private static int rateScaleDecimals(double maximum) {
        double absolute = Math.abs(maximum);
        if (absolute > 0.0 && absolute < 0.001) {
            return 4;
        }
        if (absolute > 0.0 && absolute < 0.01) {
            return 3;
        }
        if (absolute > 0.0 && absolute < 0.1) {
            return 2;
        }
        return 1;
    }

    /** Formats an axis value without hiding its scale precision. */
    static String formatScaleRate(Messages messages, double value,
            int fractionDigits) {
        String formatted = messages.formatDecimal(value, fractionDigits);
        char separator = DecimalFormatSymbols.getInstance(
                messages.getLocale()).getDecimalSeparator();
        int decimal = formatted.lastIndexOf(separator);
        if (decimal >= 0) {
            int end = formatted.length();
            while (end - 1 > decimal + 1
                    && formatted.charAt(end - 1) == '0') {
                end--;
            }
            formatted = formatted.substring(0, end);
        }
        return formatted;
    }

    static String formatWorkingSetMiddle(Messages messages, int maximum) {
        return maximum <= 1 ? null : formatRate(messages, maximum / 2.0);
    }

    static String formatRate(Messages messages, double rate) {
        double absolute = Math.abs(rate);
        int decimals = 1;
        if (absolute > 0.0 && absolute < 0.1) {
            decimals = 2;
        }
        if (absolute > 0.0 && absolute < 0.01) {
            decimals = 3;
        }
        if (absolute > 0.0 && absolute < 0.001) {
            decimals = 4;
        }
        return messages.formatDecimal(rate, decimals);
    }

    /** One entry in the wrapping chart legend. */
    private static final class LegendEntry {
        private final Color color;
        private final String label;
        private final boolean dashed;

        private LegendEntry(Color color, String label, boolean dashed) {
            this.color = color;
            this.label = label;
            this.dashed = dashed;
        }
    }
}
