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

import java.awt.Font;
import java.awt.Graphics2D;

/** Draws RAM and TLB as hardware boards with chips and contacts. */
final class MemoryHardwarePanel extends HardwarePanel {

    private static final long serialVersionUID = 1L;

    @Override
    protected void paintHardware(Graphics2D g) {
        int width = getWidth();
        int height = getHeight();
        if (width < 240 || height < 240) {
            return;
        }
        int x = 28;
        int boardWidth = width - 56;
        Font titleFont = font(Font.BOLD, 14);
        Font labelFont = font(Font.BOLD, 12);
        Font smallFont = font(Font.PLAIN, 10);
        drawText(g, messages().get("overview.hardware.memory.title"),
                x, 22, titleFont, foreground());

        int ramY = 34;
        int ramHeight = Math.max(70, height * 30 / 100);
        drawRamBoard(g, x, ramY, boardWidth, ramHeight, labelFont, smallFont);

        int tlbY = ramY + ramHeight + 12;
        int tlbHeight = Math.max(54, height * 20 / 100);
        drawTlbBoard(g, x, tlbY, boardWidth, tlbHeight, labelFont, smallFont);

        int footerY = tlbY + tlbHeight + 18;
        String pool = snapshot().getFramePoolCapacity() == 0
                ? messages().get("overview.memory.pool.unavailable")
                : messages().get("overview.memory.pool",
                        snapshot().getFramePoolFree(),
                        snapshot().getFramePoolCapacity());
        drawText(g, pool, x, footerY, smallFont, muted());
        drawText(g, messages().get("overview.memory.swap",
                        snapshot().getSwapSlots()),
                x, footerY + 16, smallFont, muted());
    }

    @Override
    protected boolean displayChanged(SystemOverviewModel.Snapshot previous,
            SystemOverviewModel.Snapshot next) {
        return previous.getRamSize() != next.getRamSize()
                || previous.getTlbCapacity() != next.getTlbCapacity()
                || previous.getTlbHits() != next.getTlbHits()
                || previous.getTlbMisses() != next.getTlbMisses()
                || previous.getFramePoolCapacity()
                        != next.getFramePoolCapacity()
                || previous.getFramePoolFree() != next.getFramePoolFree()
                || previous.getSwapSlots() != next.getSwapSlots();
    }

    /** Draws one RAM board with four memory chips and their contacts. */
    private void drawRamBoard(Graphics2D g, int x, int y, int width,
            int height, Font labelFont, Font smallFont) {
        drawBoard(g, x, y, width, height);
        drawText(g, messages().get("overview.hardware.memory.ramLabel"),
                x + 12, y + 18, labelFont, foreground());
        drawRightAligned(g, messages().get(
                        "overview.hardware.memory.capacity",
                        snapshot().getRamSize() / (1024 * 1024)),
                x + width - 12, y + 18, smallFont, accent());

        int gap = 8;
        int chipWidth = (width - 24 - gap * 3) / 4;
        int chipY = y + 30;
        int chipHeight = height - 43;
        if (chipWidth < 12 || chipHeight < 18) {
            return;
        }
        for (int index = 0; index < 4; index++) {
            int chipX = x + 12 + index * (chipWidth + gap);
            drawChip(g, chipX, chipY, chipWidth, chipHeight);
            g.setColor(muted());
            for (int pin = 0; pin < 4; pin++) {
                int pinX = chipX + 5 + pin * (chipWidth - 10) / 3;
                g.fillRect(pinX, chipY + chipHeight, 3, 5);
            }
        }
    }

    /** Draws the TLB board and its live statistics. */
    private void drawTlbBoard(Graphics2D g, int x, int y, int width,
            int height, Font labelFont, Font smallFont) {
        drawBoard(g, x, y, width, height);
        drawText(g, messages().get("overview.hardware.memory.tlbLabel"),
                x + 12, y + 18, labelFont, foreground());
        drawRightAligned(g, messages().get(
                        "overview.hardware.memory.tlbEntries",
                        snapshot().getTlbCapacity()),
                x + width - 12, y + 18, smallFont, accent());
        drawText(g, messages().get("overview.hardware.memory.tlbStats",
                        snapshot().getTlbHits(), snapshot().getTlbMisses()),
                x + 12, y + height - 12, smallFont, muted());
    }
}
