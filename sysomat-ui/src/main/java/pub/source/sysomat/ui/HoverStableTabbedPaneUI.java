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
import java.awt.Rectangle;
import java.util.Objects;

import javax.swing.JTabbedPane;
import javax.swing.plaf.basic.BasicTabbedPaneUI.TabbedPaneLayout;

import com.formdev.flatlaf.ui.FlatTabbedPaneUI;

/**
 * FlatLaf tab delegate that does not confuse a content layout with a mouse
 * leaving the tab headers. FlatLaf clears its rollover tab at the start of
 * every layout; periodic machine refreshes can invalidate tab content and
 * therefore cause a visible hover flicker. The layout-initiated reset is
 * suppressed only while the tab geometry is unchanged. Mouse events, actual
 * tab geometry changes, layout and repainting retain the normal FlatLaf
 * behaviour.
 */
class HoverStableTabbedPaneUI extends FlatTabbedPaneUI {

    private boolean layoutInProgress;
    private Rectangle[] laidOutBounds = new Rectangle[0];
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

    private Rectangle[] tabBounds() {
        Rectangle[] result = new Rectangle[tabPane.getTabCount()];
        for (int index = 0; index < result.length; index++) {
            result[index] = getTabBounds(index, new Rectangle());
        }
        return result;
    }

    private void finishLayout() {
        Rectangle[] currentBounds = tabBounds();
        boolean changed = laidOutTabCount != currentBounds.length;
        for (int index = 0; !changed && index < laidOutTabCount; index++) {
            changed = !Objects.equals(laidOutBounds[index], currentBounds[index]);
        }
        if (changed) {
            super.setRolloverTab(-1);
        }
        laidOutBounds = currentBounds;
        laidOutTabCount = currentBounds.length;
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
