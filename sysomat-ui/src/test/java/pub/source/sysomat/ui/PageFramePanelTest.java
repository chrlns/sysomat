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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.Locale;

import javax.swing.JComponent;
import javax.swing.JTabbedPane;
import javax.swing.JTable;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;

/** Headless Swing wiring tests for the page-frame subtab (issue #43). */
class PageFramePanelTest {

    @Test
    @DisplayName("the frame map is a localized subtab next to the TLB")
    void frameMapIsAdjacentAndLocalized() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.GERMAN, Theme.WORKBENCH, loader);
        MemoryLabPanel panel = new MemoryLabPanel(app,
                new MemoryLabModel(loader));
        JTabbedPane tabs = SwingTestSupport.find(panel, JTabbedPane.class).get(0);
        assertEquals(2, tabs.getTabCount());
        assertEquals("TLB", tabs.getTitleAt(0));
        assertEquals("Seitenrahmen", tabs.getTitleAt(1));

        PageFramePanel frames = SwingTestSupport.find(panel,
                PageFramePanel.class).get(0);
        JTable swapped = SwingTestSupport.find(frames, JTable.class).get(0);
        assertEquals("Virtuelle Seite", swapped.getColumnName(1));

        app.setLocale(Locale.ENGLISH);
        panel.applyTexts();
        assertEquals("Page frames", tabs.getTitleAt(1));
        assertEquals("Virtual page", swapped.getColumnName(1));
    }

    @Test
    @DisplayName("the rectangle grid paints without a display")
    void gridPaintsHeadlessly() {
        Loader loader = TestMachines.sampleLoader();
        AppModel app = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
        PageFramePanel panel = new PageFramePanel(app,
                new PageFrameMapModel(loader));
        JComponent grid = SwingTestSupport.find(panel, JComponent.class)
                .stream()
                .filter(component -> "FrameGrid".equals(
                        component.getClass().getSimpleName()))
                .findFirst().orElseThrow();
        grid.setSize(512, 240);
        BufferedImage image = new BufferedImage(512, 240,
                BufferedImage.TYPE_INT_RGB);
        grid.paint(image.getGraphics());
        assertTrue(image.getRGB(2, 2) != image.getRGB(511, 239),
                "the grid contains painted frame rectangles");
    }
}
