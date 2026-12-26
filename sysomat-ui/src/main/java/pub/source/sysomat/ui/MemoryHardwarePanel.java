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

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;

/** Draws four RAM modules and every slot of the fully associative TLB. */
final class MemoryHardwarePanel extends HardwarePanel {

    private static final long serialVersionUID = 1L;
    private static final int MODULE_COUNT = 4;
    private static final int TLB_COLUMNS = 4;

    /** Clickable regions of the combined memory illustration. */
    enum Region {
        /** RAM module board. */
        RAM,
        /** TLB board. */
        TLB,
        /** Decorative or footer area. */
        NONE
    }

    MemoryHardwarePanel() {
        setPreferredSize(new Dimension(340, 360));
        setMinimumSize(new Dimension(240, 300));
    }

    @Override
    protected void paintHardware(Graphics2D g) {
        int width = getWidth();
        int height = getHeight();
        if (width < 240 || height < 240) {
            return;
        }
        Rectangle ram = ramBounds();
        Rectangle tlb = tlbBounds();
        Font titleFont = font(Font.BOLD, 14);
        Font labelFont = font(Font.BOLD, 12);
        Font smallFont = font(Font.PLAIN, 10);
        drawText(g, messages().get("overview.hardware.memory.title"),
                ram.x, 22, titleFont, foreground());
        drawRamBoard(g, ram, labelFont, smallFont);
        drawTlbBoard(g, tlb, labelFont, smallFont);
        drawFooter(g, smallFont);
    }

    @Override
    protected boolean displayChanged(SystemOverviewModel.Snapshot previous,
            SystemOverviewModel.Snapshot next) {
        return previous.getRamSize() != next.getRamSize()
                || !previous.getRamModules().equals(next.getRamModules())
                || previous.getTlbCapacity() != next.getTlbCapacity()
                || previous.getTlbHits() != next.getTlbHits()
                || previous.getTlbMisses() != next.getTlbMisses()
                || !previous.getTlbEntries().equals(next.getTlbEntries())
                || previous.getTlbNextInsert() != next.getTlbNextInsert()
                || previous.getTlbCr3() != next.getTlbCr3()
                || previous.isTlbCr3Loaded() != next.isTlbCr3Loaded()
                || previous.getTlbFlushCount() != next.getTlbFlushCount()
                || previous.getTlbEvictionCount() != next.getTlbEvictionCount()
                || previous.getLastTlbHitVirtualPage()
                        != next.getLastTlbHitVirtualPage()
                || previous.getFramePoolCapacity()
                        != next.getFramePoolCapacity()
                || previous.getFramePoolFree() != next.getFramePoolFree()
                || previous.getSwapSlots() != next.getSwapSlots();
    }

    /** Returns the clickable region at a point in this panel's coordinates. */
    Region regionAt(Point point) {
        if (ramBounds().contains(point)) {
            return Region.RAM;
        }
        if (tlbBounds().contains(point)) {
            return Region.TLB;
        }
        return Region.NONE;
    }

    /** @return the current RAM board bounds */
    Rectangle ramBounds() {
        if (getWidth() < 240 || getHeight() < 240) {
            return new Rectangle();
        }
        int height = Math.max(76, getHeight() * 28 / 100);
        return new Rectangle(28, 34, getWidth() - 56, height);
    }

    /** @return the current TLB board bounds */
    Rectangle tlbBounds() {
        Rectangle ram = ramBounds();
        if (ram.isEmpty()) {
            return new Rectangle();
        }
        int height = Math.max(100, getHeight() * 38 / 100);
        return new Rectangle(ram.x, ram.y + ram.height + 10,
                ram.width, height);
    }

    /** Draws one RAM board with four modules and usage bars. */
    private void drawRamBoard(Graphics2D g, Rectangle bounds,
            Font labelFont, Font smallFont) {
        int x = bounds.x;
        int y = bounds.y;
        int width = bounds.width;
        int height = bounds.height;
        drawBoard(g, x, y, width, height);
        drawText(g, messages().get("overview.hardware.memory.ramLabel"),
                x + 12, y + 18, labelFont, foreground());
        drawRightAligned(g, messages().get(
                        "overview.hardware.memory.capacity",
                        snapshot().getRamSize() / (1024 * 1024)),
                x + width - 12, y + 18, smallFont, accent());

        int gap = 8;
        int chipWidth = (width - 24 - gap * (MODULE_COUNT - 1)) / MODULE_COUNT;
        int chipY = y + 30;
        int chipHeight = height - 43;
        if (chipWidth < 12 || chipHeight < 18) {
            return;
        }
        List<SystemOverviewModel.RamModuleSnapshot> modules =
                snapshot().getRamModules();
        for (int index = 0; index < MODULE_COUNT; index++) {
            int chipX = x + 12 + index * (chipWidth + gap);
            drawChip(g, chipX, chipY, chipWidth, chipHeight);
            g.setColor(palette().pcbPad());
            g.drawRect(chipX - 1, chipY - 1, chipWidth + 2, chipHeight + 2);
            for (int pin = 0; pin < 4; pin++) {
                int pinX = chipX + 5 + pin * (chipWidth - 10) / 3;
                g.fillRect(pinX, chipY + chipHeight, 3, 5);
            }
            if (index >= modules.size() || chipHeight < 30) {
                continue;
            }
            SystemOverviewModel.RamModuleSnapshot module = modules.get(index);
            drawText(g, messages().get("overview.hardware.memory.dimm", index),
                    chipX + 3, chipY + 11, smallFont, foreground());
            int totalFrames = module.getUsedFrames() + module.getFreeFrames();
            double usedPercent = totalFrames == 0 ? 0.0
                    : 100.0 * module.getUsedFrames() / totalFrames;
            int usageBaseline = chipY + chipHeight - 12;
            drawText(g, messages().get(
                            "overview.hardware.memory.moduleLoad",
                            messages().formatDecimal(usedPercent, 0)),
                    chipX + 3, usageBaseline, smallFont, muted());
            int barWidth = Math.max(1, chipWidth - 6);
            int barY = chipY + chipHeight - 7;
            g.setColor(palette().panelRecessed());
            g.fillRect(chipX + 3, barY, barWidth, 4);
            int usedWidth = totalFrames == 0 ? 0
                    : (int) ((long) module.getUsedFrames() * barWidth
                            / totalFrames);
            g.setColor(palette().accent());
            g.fillRect(chipX + 3, barY, usedWidth, 4);
        }
    }

    /** Draws all TLB slots, live statistics and the last-hit outline. */
    private void drawTlbBoard(Graphics2D g, Rectangle bounds,
            Font labelFont, Font smallFont) {
        int x = bounds.x;
        int y = bounds.y;
        int width = bounds.width;
        int height = bounds.height;
        drawBoard(g, x, y, width, height);
        drawText(g, messages().get("overview.hardware.memory.tlbLabel"),
                x + 12, y + 18, labelFont, foreground());
        drawRightAligned(g, messages().get(
                        "overview.hardware.memory.tlbEntries",
                        snapshot().getTlbCapacity()),
                x + width - 12, y + 18, smallFont, accent());

        List<SystemOverviewModel.TlbEntrySnapshot> entries =
                snapshot().getTlbEntries();
        int rows = (entries.size() + TLB_COLUMNS - 1) / TLB_COLUMNS;
        int cellWidth = (width - 24 - (TLB_COLUMNS - 1) * 4) / TLB_COLUMNS;
        int cellHeight = rows == 0 ? 0
                : (height - 54 - (rows - 1) * 3) / rows;
        if (cellWidth >= 20 && cellHeight >= 10) {
            for (int index = 0; index < entries.size(); index++) {
                SystemOverviewModel.TlbEntrySnapshot entry = entries.get(index);
                int column = index % TLB_COLUMNS;
                int row = index / TLB_COLUMNS;
                int cellX = x + 12 + column * (cellWidth + 4);
                int cellY = y + 26 + row * (cellHeight + 3);
                g.setColor(entry.isValid() ? palette().chipFill()
                        : palette().panelRecessed());
                g.fillRect(cellX, cellY, cellWidth, cellHeight);
                boolean lastHit = entry.isValid()
                        && entry.getVirtualPage()
                                == snapshot().getLastTlbHitVirtualPage();
                boolean fifoNext = entry.getSlot()
                        == snapshot().getTlbNextInsert();
                g.setColor(lastHit ? accent()
                        : fifoNext ? palette().pcbPad() : palette().line());
                g.drawRect(cellX, cellY, cellWidth - 1, cellHeight - 1);
                Color textColor = entry.isValid() ? palette().inkBright()
                        : muted();
                drawText(g, Integer.toString(entry.getSlot()), cellX + 3,
                        cellY + Math.min(11, cellHeight - 2), smallFont,
                        textColor);
                if (cellHeight >= 20 && cellWidth >= 34) {
                    drawRightAligned(g,
                            entry.isValid() ? hex(entry.getVirtualPage()) : "-",
                            cellX + cellWidth - 3,
                            cellY + cellHeight - 3, smallFont, textColor);
                }
            }
        }
        drawText(g, messages().get("overview.hardware.memory.tlbStats",
                        snapshot().getTlbHits(), snapshot().getTlbMisses()),
                x + 12, y + height - 8, smallFont, muted());
    }

    /** Draws aggregate RAM, frame-pool and swap values below the boards. */
    private void drawFooter(Graphics2D g, Font smallFont) {
        Rectangle tlb = tlbBounds();
        int footerY = tlb.y + tlb.height + 14;
        if (footerY >= getHeight()) {
            return;
        }
        drawText(g, messages().get("overview.memory.ramUsage",
                        snapshot().getRamFreeFrames(),
                        snapshot().getRamUsedFrames()),
                tlb.x, footerY, smallFont, muted());
        if (footerY + 14 >= getHeight()) {
            return;
        }
        String pool = snapshot().getFramePoolCapacity() == 0
                ? messages().get("overview.memory.pool.unavailable")
                : messages().get("overview.memory.pool",
                        snapshot().getFramePoolFree(),
                        snapshot().getFramePoolCapacity());
        drawText(g, pool, tlb.x, footerY + 14, smallFont, muted());
        if (footerY + 28 < getHeight()) {
            drawText(g, messages().get("overview.memory.swap",
                            snapshot().getSwapSlots()),
                    tlb.x, footerY + 28, smallFont, muted());
        }
    }

}
