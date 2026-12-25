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
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.UIManager;

import pub.source.sysomat.ui.PageFaultStatsModel.ProcessStats;
import pub.source.sysomat.ui.PageFaultStatsModel.Sample;

/**
 * The live page-fault chart of task T8.3: two labelled plots over the
 * logical time — the global and selected-process fault rate (per 1000
 * ticks) on top and the selected-process working-set size below. All
 * natural-language texts come from the message bundle; the component
 * paints without any external chart dependency and can render itself
 * into a {@link BufferedImage} for the PNG export.
 *
 * <p>The data are the immutable {@link Sample} list of {@link
 * PageFaultStatsModel}; the component never touches the machine. Dense
 * series are drawn as polylines without per-sample markers, so adjacent
 * zero values cannot accumulate into an artificial thick band. Isolated
 * points, including a process that exists in only one retained sample,
 * remain visible.</p>
 */
final class PageFaultChart extends JComponent {

    private static final long serialVersionUID = 1L;

    /** The colour of the global fault-rate polyline. */
    static final Color GLOBAL_COLOR = new Color(0xC0, 0x39, 0x2B);
    /** The colour of the selected-process fault-rate polyline. */
    static final Color PROCESS_COLOR = new Color(0x1F, 0x4E, 0xC4);
    /** The colour of the working-set polyline. */
    static final Color WORKING_SET_COLOR = new Color(0x1E, 0x7B, 0x34);

    private static final Color AXIS_COLOR = new Color(0x40, 0x40, 0x40);
    private static final int MIN_LEFT = 72;
    private static final int RIGHT = 20;
    private static final int LEGEND = 24;
    private static final int PLOT_GAP = 14;
    private static final int TIME_AXIS = 54;
    private static final int MIN_PLOT_HEIGHT = 40;
    private static final int MIN_HEIGHT = 220;

    private List<Sample> samples = List.of();
    private int selectedPid;
    private Messages messages;

    PageFaultChart() {
        setOpaque(true);
        Color background = UIManager.getColor("Panel.background");
        setBackground(background != null ? background : Color.WHITE);
        setPreferredSize(new Dimension(480, 360));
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
            g2.setColor(background != null ? background : Color.WHITE);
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
        Messages texts = messages;
        if (texts == null) {
            return;
        }
        if (samples.isEmpty()) {
            drawCenteredMessage(g2, texts.get("pagefault.noData"),
                    width, height);
            return;
        }
        if (width < MIN_LEFT + RIGHT + 80 || height < MIN_HEIGHT) {
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }

        long minTime = samples.get(0).getLogicalTime();
        long maxTime = samples.get(samples.size() - 1).getLogicalTime();
        double maxRate = 0.0;
        int maxWorkingSet = 0;
        for (Sample sample : samples) {
            maxRate = Math.max(maxRate, sample.getGlobalRatePer1000Ticks());
            ProcessStats process = sample.getProcess(selectedPid);
            if (process != null) {
                maxRate = Math.max(maxRate, process.getRatePer1000Ticks());
                maxWorkingSet = Math.max(maxWorkingSet,
                        process.getWorkingSetSize());
            }
        }
        double rateTop = maxRate > 0.0 ? maxRate : 1.0;
        int workingSetTop = Math.max(1, maxWorkingSet);
        String rateMaximum = texts.get("pagefault.scaleMaximum",
                formatRate(texts, rateTop));
        String rateMiddle = formatRate(texts, rateTop / 2.0);
        String setMaximum = texts.get("pagefault.scaleMaximum",
                Integer.toString(workingSetTop));
        String setMiddle = formatWorkingSetMiddle(texts, workingSetTop);

        FontMetrics metrics = g2.getFontMetrics();
        int left = Math.max(MIN_LEFT, Math.max(
                metrics.stringWidth(rateMaximum),
                metrics.stringWidth(setMaximum)) + 12);
        int right = width - RIGHT;
        int rateTitleBaseline = LEGEND + metrics.getAscent();
        int rateTopY = rateTitleBaseline + 6;
        int setTitleHeight = metrics.getHeight() + 6;
        int plotHeight = (height - rateTopY - PLOT_GAP - setTitleHeight
                - TIME_AXIS) / 2;
        if (plotHeight < MIN_PLOT_HEIGHT || right - left < 80) {
            drawCenteredMessage(g2, texts.get("pagefault.insufficientSize"),
                    width, height);
            return;
        }
        int rateBottomY = rateTopY + plotHeight;
        int setTitleBaseline = rateBottomY + PLOT_GAP + metrics.getAscent();
        int setTopY = setTitleBaseline + 6;
        int setBottomY = setTopY + plotHeight;

        drawLegend(g2, texts, left);
        drawPlotTitle(g2, texts.get("pagefault.rateAxis"), left,
                rateTitleBaseline);
        drawPlotFrame(g2, left, right, rateTopY, rateBottomY,
                rateMaximum, rateMiddle);
        drawPlotTitle(g2, texts.get("pagefault.workingSetAxis"), left,
                setTitleBaseline);
        drawPlotFrame(g2, left, right, setTopY, setBottomY,
                setMaximum, setMiddle);
        drawTimeAxis(g2, texts, left, right, setBottomY,
                minTime, maxTime, height);

        drawRateSeries(g2, left, right, rateTopY, rateBottomY,
                minTime, maxTime, rateTop);
        drawWorkingSetSeries(g2, left, right, setTopY, setBottomY,
                minTime, maxTime, workingSetTop);
    }

    private static void drawCenteredMessage(Graphics2D g2, String message,
            int width, int height) {
        g2.setColor(AXIS_COLOR);
        FontMetrics metrics = g2.getFontMetrics();
        int x = Math.max(2, (width - metrics.stringWidth(message)) / 2);
        int y = Math.max(metrics.getAscent(), height / 2);
        g2.drawString(message, x, y);
    }

    private void drawLegend(Graphics2D g2, Messages texts, int left) {
        FontMetrics metrics = g2.getFontMetrics();
        int y = 16;
        int x = left;
        x = drawLegendEntry(g2, metrics, x, y, GLOBAL_COLOR,
                texts.get("pagefault.legend.global"));
        if (selectedPid != 0) {
            x = drawLegendEntry(g2, metrics, x, y, PROCESS_COLOR,
                    texts.get("pagefault.legend.process", selectedPid));
            drawLegendEntry(g2, metrics, x, y, WORKING_SET_COLOR,
                    texts.get("pagefault.legend.workingSet"));
        }
    }

    private int drawLegendEntry(Graphics2D g2, FontMetrics metrics,
            int x, int y, Color color, String label) {
        g2.setColor(color);
        g2.setStroke(seriesStroke(color == GLOBAL_COLOR && selectedPid != 0));
        g2.drawLine(x, y - 4, x + 18, y - 4);
        g2.setColor(AXIS_COLOR);
        g2.drawString(label, x + 24, y);
        return x + 24 + metrics.stringWidth(label) + 18;
    }

    private static void drawPlotTitle(Graphics2D g2, String title,
            int left, int baseline) {
        g2.setColor(AXIS_COLOR);
        g2.drawString(title, left, baseline);
    }

    /** Draws one y axis with zero, middle and explicitly labelled maximum. */
    private static void drawPlotFrame(Graphics2D g2, int left, int right,
            int top, int bottom, String maximum, String middle) {
        g2.setColor(AXIS_COLOR);
        g2.setStroke(new BasicStroke(1f));
        g2.drawLine(left, top, left, bottom);
        g2.drawLine(left, bottom, right, bottom);
        FontMetrics metrics = g2.getFontMetrics();
        drawYLabel(g2, metrics, "0", left, bottom + 4);
        drawYLabel(g2, metrics, maximum, left, top + metrics.getAscent());
        if (middle != null) {
            drawYLabel(g2, metrics, middle, left,
                    (top + bottom) / 2 + metrics.getAscent() / 2);
        }
    }

    private static void drawYLabel(Graphics2D g2, FontMetrics metrics,
            String label, int left, int baseline) {
        g2.drawString(label, left - metrics.stringWidth(label) - 6, baseline);
    }

    /** Draws time extremes and title wholly inside the component bounds. */
    private static void drawTimeAxis(Graphics2D g2, Messages texts,
            int left, int right, int bottom, long minTime, long maxTime,
            int height) {
        g2.setColor(AXIS_COLOR);
        FontMetrics metrics = g2.getFontMetrics();
        int labelBaseline = bottom + metrics.getAscent() + 4;
        if (minTime == maxTime) {
            String time = Long.toString(minTime);
            g2.drawString(time, left + (right - left
                    - metrics.stringWidth(time)) / 2, labelBaseline);
        } else {
            String min = Long.toString(minTime);
            String max = Long.toString(maxTime);
            g2.drawString(min, left, labelBaseline);
            g2.drawString(max, right - metrics.stringWidth(max),
                    labelBaseline);
        }
        String title = texts.get("pagefault.timeAxis");
        int titleBaseline = Math.min(height - 6,
                bottom + 2 * metrics.getHeight() + 6);
        g2.drawString(title, left + (right - left
                - metrics.stringWidth(title)) / 2, titleBaseline);
    }

    private void drawRateSeries(Graphics2D g2, int left, int right,
            int top, int bottom, long minTime, long maxTime,
            double rateTop) {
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
        if (selectedPid != 0) {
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
            drawSeries(g2, PROCESS_COLOR, processPoints, false, false);
        }
        // Draw the global series last as a dashed line when both series
        // overlap, so neither the global nor the process values disappear.
        drawSeries(g2, GLOBAL_COLOR, globalPoints, selectedPid != 0,
                selectedPid != 0);
    }

    private void drawWorkingSetSeries(Graphics2D g2, int left, int right,
            int top, int bottom, long minTime, long maxTime,
            int workingSetTop) {
        if (selectedPid == 0) {
            return;
        }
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
        drawSeries(g2, WORKING_SET_COLOR, points, false, false);
    }

    /** Draws contiguous segments and keeps isolated points visible. */
    private static void drawSeries(Graphics2D g2, Color color,
            List<Point> points, boolean dashed, boolean hollowPoints) {
        g2.setColor(color);
        g2.setStroke(seriesStroke(dashed));
        for (int index = 0; index < points.size(); index++) {
            Point current = points.get(index);
            if (current == null) {
                continue;
            }
            Point previous = index == 0 ? null : points.get(index - 1);
            Point next = index + 1 == points.size()
                    ? null : points.get(index + 1);
            if (previous != null) {
                g2.drawLine(previous.x, previous.y, current.x, current.y);
            }
            if (previous == null && next == null) {
                if (hollowPoints) {
                    // A ring around a coincident process point keeps both
                    // colours visible; dashing alone would not affect fillOval.
                    g2.setStroke(new BasicStroke(2f));
                    g2.drawOval(current.x - 4, current.y - 4, 9, 9);
                    g2.setStroke(seriesStroke(dashed));
                } else {
                    drawPoint(g2, current.x, current.y);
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
}
