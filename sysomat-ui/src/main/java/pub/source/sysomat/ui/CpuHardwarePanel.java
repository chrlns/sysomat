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
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.Locale;

import pub.source.sysomat.machine.cpu.CpuModel;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.RegisterId;

/** Draws the Teneon T386-SX CPU as a chip with its register file inside. */
final class CpuHardwarePanel extends HardwarePanel {

    private static final long serialVersionUID = 1L;
    private static final RegisterId[] REGISTERS = RegisterId.values();

    @Override
    protected void paintHardware(Graphics2D g) {
        int width = getWidth();
        int height = getHeight();
        if (width < 240 || height < 200) {
            return;
        }
        Rectangle chip = chipBounds();
        if (chip.width < 180 || chip.height < 150) {
            return;
        }
        int pin = 7;
        int x = chip.x;
        int y = chip.y;
        int chipWidth = chip.width;
        int chipHeight = chip.height;
        drawPins(g, x, y, chipWidth, chipHeight, pin);
        drawChip(g, x, y, chipWidth, chipHeight);

        Font titleFont = font(Font.BOLD, 14);
        Font smallFont = font(Font.PLAIN, 10);
        Font registerFont = font(Font.PLAIN, 11);
        drawLed(g, x + 18, y + 18, runLedLit());
        drawText(g, messages().get("overview.hardware.cpu.title",
                        CpuModel.CPU_MODEL),
                x + 30, y + 23, titleFont, foreground());
        CpuState displayState = snapshot().getLogicalTime() == 0
                ? CpuState.STOPPED : snapshot().getCpuState();
        drawRightAligned(g, cpuState(displayState),
                x + chipWidth - 14, y + 23, smallFont, accent());
        drawText(g, messages().get("overview.cpu.time",
                        snapshot().getLogicalTime()),
                x + 14, y + 42, smallFont, muted());

        int gridY = y + 54;
        int gridBottom = y + chipHeight - 12;
        int rows = (REGISTERS.length + 1) / 2;
        int rowHeight = (gridBottom - gridY) / rows;
        int cellWidth = (chipWidth - 28) / 2;
        if (rowHeight < 16) {
            return;
        }
        for (int index = 0; index < REGISTERS.length; index++) {
            RegisterId id = REGISTERS[index];
            int column = index % 2;
            int row = index / 2;
            int cellX = x + 14 + column * cellWidth;
            int cellY = gridY + row * rowHeight;
            if (id == RegisterId.EIP) {
                g.setColor(translucent(35));
                g.fillRoundRect(cellX + 2, cellY + 2,
                        cellWidth - 4, rowHeight - 4, 5, 5);
            }
            int baseline = cellY + rowHeight / 2 + 4;
            Color nameColor = id == RegisterId.EIP ? accent() : muted();
            drawText(g, id.name().toLowerCase(Locale.ROOT),
                    cellX + 6, baseline, registerFont, nameColor);
            String value = id == RegisterId.CPL
                    ? Integer.toString(snapshot().getRegister(id))
                    : hex(snapshot().getRegister(id));
            drawRightAligned(g, value, cellX + cellWidth - 6, baseline,
                    registerFont, foreground());
        }
    }

    @Override
    protected boolean displayChanged(SystemOverviewModel.Snapshot previous,
            SystemOverviewModel.Snapshot next) {
        if (previous.getCpuState() != next.getCpuState()
                || previous.getLogicalTime() != next.getLogicalTime()) {
            return true;
        }
        for (RegisterId id : REGISTERS) {
            if (previous.getRegister(id) != next.getRegister(id)) {
                return true;
            }
        }
        return false;
    }

    /** @return whether the CPU run-state LED is lit */
    boolean runLedLit() {
        return snapshot() != null
                && snapshot().getCpuState() == CpuState.RUNNING;
    }

    /**
     * Returns three right-side connection pins in this panel's coordinates.
     * The positions use the same chip geometry as {@link #drawPins}.
     */
    Point[] connectionPins() {
        Rectangle chip = chipBounds();
        if (chip.width < 180 || chip.height < 150) {
            return new Point[0];
        }
        int[] indices = {1, 4, 6};
        Point[] pins = new Point[indices.length];
        for (int index = 0; index < indices.length; index++) {
            int pinIndex = indices[index];
            int pinY = chip.y + 18 + pinIndex * (chip.height - 36) / 7 + 2;
            pins[index] = new Point(chip.x + chip.width + 7, pinY);
        }
        return pins;
    }

    private Rectangle chipBounds() {
        return new Rectangle(28, 34, getWidth() - 56, getHeight() - 68);
    }

    /** Draws the contact pins around the CPU package. */
    private void drawPins(Graphics2D g, int x, int y, int width, int height,
            int pin) {
        g.setColor(muted());
        for (int index = 0; index < 8; index++) {
            int pinY = y + 18 + index * (height - 36) / 7;
            g.fillRect(x - pin, pinY, pin, 4);
            g.fillRect(x + width, pinY, pin, 4);
        }
        for (int index = 0; index < 12; index++) {
            int pinX = x + 18 + index * (width - 36) / 11;
            g.fillRect(pinX, y - pin, 4, pin);
            g.fillRect(pinX, y + height, 4, pin);
        }
    }
}
