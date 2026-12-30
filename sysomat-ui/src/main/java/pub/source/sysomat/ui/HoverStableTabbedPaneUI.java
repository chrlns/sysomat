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

import java.awt.Container;
import java.awt.LayoutManager;

import javax.swing.JTabbedPane;
import javax.swing.plaf.basic.BasicTabbedPaneUI.TabbedPaneLayout;

import com.formdev.flatlaf.ui.FlatTabbedPaneUI;

/**
 * FlatLaf tab delegate that does not confuse a content layout with a mouse
 * leaving the tab headers. FlatLaf clears its rollover tab at the start of
 * every layout; periodic machine refreshes can invalidate tab content and
 * therefore cause a visible hover flicker. The layout-initiated reset is
 * suppressed while the tab count is unchanged. Mouse events and actual tab
 * count changes (tabs added or removed) retain the normal FlatLaf behaviour.
 *
 * <p>Pixel-exact bounds comparison is deliberately avoided: font metrics and
 * HiDPI scaling differ across environments and can produce different bounds
 * even when the tab geometry is unchanged, causing spurious hover clears.
 */
class HoverStableTabbedPaneUI extends FlatTabbedPaneUI {

    private boolean layoutInProgress;
    private int laidOutTabCount = -1;

    @Override
    protected LayoutManager createLayoutManager() {
        if (tabPane.getTabLayoutPolicy() == JTabbedPane.SCROLL_TAB_LAYOUT) {
            return super.createLayoutManager();
        }
        return new StableLayout();
    }

    @Override
    protected LayoutManager createScrollLayoutManager(
            TabbedPaneLayout delegate) {
        return new StableScrollLayout(delegate);
    }

    @Override
    protected void setRolloverTab(int tab) {
        if (layoutInProgress && tab == -1) {
            return;
        }
        super.setRolloverTab(tab);
    }

    private void finishLayout() {
        int currentTabCount = tabPane.getTabCount();
        // Clear rollover only when the tab count changed (tabs added or
        // removed). Pixel-exact bounds comparison is unreliable across
        // environments (font metrics, HiDPI scaling) and can clear hover
        // even when the tab geometry is unchanged.
        if (laidOutTabCount != currentTabCount) {
            super.setRolloverTab(-1);
        }
        laidOutTabCount = currentTabCount;
    }

    private final class StableLayout extends FlatTabbedPaneLayout {
        StableLayout() {
            super();
        }

        @Override
        public void layoutContainer(Container parent) {
            layoutInProgress = true;
            try {
                super.layoutContainer(parent);
            } finally {
                layoutInProgress = false;
            }
            finishLayout();
        }
    }

    private final class StableScrollLayout extends FlatTabbedPaneScrollLayout {
        StableScrollLayout(TabbedPaneLayout delegate) {
            super(delegate);
        }

        @Override
        public void layoutContainer(Container parent) {
            layoutInProgress = true;
            try {
                super.layoutContainer(parent);
            } finally {
                layoutInProgress = false;
            }
            finishLayout();
        }
    }
}
