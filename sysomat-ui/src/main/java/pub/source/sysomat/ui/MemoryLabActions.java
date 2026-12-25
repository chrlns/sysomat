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

import java.util.Locale;

import pub.source.sysomat.kernel.ReplacementStrategy;

/**
 * The memory laboratory's mutations (tasks T8.1 and T8.2). Edits are
 * confined to the machine controller's executor and write lock; pool
 * rebuilds pause it first. Keeping this wiring separate lets the
 * machine-integration tests exercise the same actions as the Swing
 * controls.
 */
final class MemoryLabActions implements MemoryLabPanel.ActionHandler {

    private final MachineController controller;
    private final AppModel app;

    /**
     * Creates the actions for the memory laboratory.
     *
     * @param controller the execution controller, not {@code null}
     * @param app        the application model, not {@code null}
     */
    MemoryLabActions(MachineController controller, AppModel app) {
        if (controller == null || app == null) {
            throw new IllegalArgumentException(
                    "controller and app must not be null");
        }
        this.controller = controller;
        this.app = app;
    }

    @Override
    public void setEntryBit(int physicalAddress, int mask, boolean set) {
        String description = String.format(Locale.ROOT,
                "page-table %08X mask %02X=%d",
                physicalAddress, mask, set ? 1 : 0);
        controller.mutate(description, loader ->
                MemoryLabModel.writeEntryBit(loader, physicalAddress,
                        mask, set));
    }

    @Override
    public void flushTlb() {
        controller.mutate("TLB flush", loader ->
                loader.getMmu().getTlb().flush());
    }

    @Override
    public void configureFramePool(int frameCount) {
        controller.pauseAndWait();
        app.configureMemory(frameCount, ReplacementStrategy.FIFO);
    }
}
