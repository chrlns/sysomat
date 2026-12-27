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

import java.awt.event.MouseEvent;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.LookAndFeel;
import javax.swing.UIDefaults;
import javax.swing.UIManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Regression tests for FlatLaf tab-header hover during content layout. */
class HoverStableTabbedPaneTest {

    private LookAndFeel previousLookAndFeel;

    @BeforeEach
    void rememberLookAndFeel() {
        previousLookAndFeel = UIManager.getLookAndFeel();
    }

    @AfterEach
    void restoreLookAndFeel() throws Exception {
        if (previousLookAndFeel != null) {
            UIManager.setLookAndFeel(previousLookAndFeel);
        }
    }

    @Test
    @DisplayName("content layout preserves hover but a later mouse change clears it")
    void layoutPreservesRolloverWithoutBlockingMouseChanges() {
        Themes.apply(Theme.WORKBENCH);
        JTabbedPane tabs = new JTabbedPane();
        InspectableTabbedPaneUI ui = new InspectableTabbedPaneUI();
        tabs.setUI(ui);
        tabs.addTab("One", new JPanel());
        tabs.addTab("Two", new JPanel());

        assertLayoutPreservesRollover(tabs, ui);
    }

    @Test
    @DisplayName("scroll layout preserves hover during content layout too")
    void scrollLayoutPreservesRollover() {
        Themes.apply(Theme.WORKBENCH);
        UIDefaults defaults = UIManager.getDefaults();
        String key = "TabbedPane.tabLayoutPolicy";
        Object previous = defaults.get(key);
        defaults.put(key, "scroll");
        try {
            JTabbedPane tabs = new JTabbedPane();
            InspectableTabbedPaneUI ui = new InspectableTabbedPaneUI();
            tabs.setUI(ui);
            tabs.addTab("One", new JPanel());
            tabs.addTab("Two", new JPanel());
            assertEquals(JTabbedPane.SCROLL_TAB_LAYOUT,
                    tabs.getTabLayoutPolicy());

            assertLayoutPreservesRollover(tabs, ui);
        } finally {
            if (previous == null) {
                defaults.remove(key);
            } else {
                defaults.put(key, previous);
            }
        }
    }

    @Test
    @DisplayName("the stable delegate survives look-and-feel updates")
    void stablePaneKeepsDelegateAfterUiUpdate() {
        Themes.apply(Theme.WORKBENCH);
        HoverStableTabbedPane tabs = new HoverStableTabbedPane();
        assertTrue(tabs.getUI() instanceof HoverStableTabbedPaneUI);

        tabs.updateUI();

        assertTrue(tabs.getUI() instanceof HoverStableTabbedPaneUI);
    }

    private static void assertLayoutPreservesRollover(JTabbedPane tabs,
            InspectableTabbedPaneUI ui) {
        tabs.setSize(400, 200);
        tabs.getLayout().layoutContainer(tabs);
        ui.setRollover(1);
        assertEquals(1, ui.rollover());

        tabs.getLayout().layoutContainer(tabs);
        assertEquals(1, ui.rollover(),
                "a content layout must not clear the hovered tab");

        tabs.dispatchEvent(new MouseEvent(tabs, MouseEvent.MOUSE_MOVED, 0, 0,
                5, tabs.getHeight() - 5, 0, false));
        assertEquals(-1, ui.rollover(),
                "a real mouse move outside the tab headers must clear hover");

        ui.setRollover(1);
        tabs.addTab("Three", new JPanel());
        tabs.getLayout().layoutContainer(tabs);
        assertEquals(-1, ui.rollover(),
                "a real tab geometry change must still clear stale hover");
    }

    private static final class InspectableTabbedPaneUI
            extends HoverStableTabbedPaneUI {
        void setRollover(int tab) {
            setRolloverTab(tab);
        }

        int rollover() {
            return getRolloverTab();
        }
    }
}
