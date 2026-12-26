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

import java.awt.Component;
import java.awt.Container;
import java.awt.HeadlessException;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Objects;
import java.util.function.Function;

import javax.swing.JComponent;
import javax.swing.JToolTip;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Shows a tooltip after the pointer has remained over one component tree for
 * a configured delay. A target can change within the tree, for example
 * between the RAM and TLB regions of one panel. The shared Swing
 * {@code ToolTipManager} is deliberately not used, so its global delay and
 * other components' tooltips remain unchanged.
 */
class HoverTooltipHandler<T> {

    /** Delay used by the hardware mainboard. */
    static final int DEFAULT_DELAY_MILLIS = 2000;

    private final JComponent root;
    private final Function<Point, T> targetProvider;
    private final Function<T, String> textProvider;
    private final int delayMillis;
    private final PopupFactory popupFactory;
    private final JToolTip toolTip = new JToolTip();
    private final MouseAdapter mouseHandler = new MouseAdapter() {
        @Override
        public void mouseEntered(MouseEvent event) {
            activate(event);
        }

        @Override
        public void mouseMoved(MouseEvent event) {
            activate(event);
        }

        @Override
        public void mousePressed(MouseEvent event) {
            cancel();
        }

        @Override
        public void mouseExited(MouseEvent event) {
            // Moving between children of the same logical object must not
            // restart the delay. The pointer remains inside the root then.
            Point location = pointerLocation();
            if (location == null || !isPointerInside(location)) {
                cancel();
            }
        }
    };

    private T currentTarget;
    private Popup popup;
    private Timer timer;
    private long generation;
    private boolean installed;
    private boolean active = true;

    HoverTooltipHandler(JComponent root, Function<Point, T> targetProvider,
            Function<T, String> textProvider) {
        this(root, targetProvider, textProvider, DEFAULT_DELAY_MILLIS);
    }

    HoverTooltipHandler(JComponent root, Function<Point, T> targetProvider,
            Function<T, String> textProvider, int delayMillis) {
        this(root, targetProvider, textProvider, delayMillis,
                PopupFactory.getSharedInstance());
    }

    HoverTooltipHandler(JComponent root, Function<Point, T> targetProvider,
            Function<T, String> textProvider, int delayMillis,
            PopupFactory popupFactory) {
        if (root == null || targetProvider == null || textProvider == null
                || popupFactory == null) {
            throw new IllegalArgumentException(
                    "root, providers and popup factory must not be null");
        }
        if (delayMillis <= 0) {
            throw new IllegalArgumentException(
                    "delay must be positive: " + delayMillis);
        }
        this.root = root;
        this.targetProvider = targetProvider;
        this.textProvider = textProvider;
        this.delayMillis = delayMillis;
        this.popupFactory = popupFactory;
    }

    /** Installs listeners on the root and all of its current descendants. */
    void install() {
        active = true;
        if (installed) {
            return;
        }
        installed = true;
        register(root);
    }

    private void register(Component component) {
        component.addMouseListener(mouseHandler);
        component.addMouseMotionListener(mouseHandler);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                register(child);
            }
        }
    }

    private void activate(MouseEvent event) {
        if (!active || !installed) {
            return;
        }
        Point rootPoint = SwingUtilities.convertPoint(event.getComponent(),
                event.getPoint(), root);
        T target = targetProvider.apply(rootPoint);
        if (!Objects.equals(currentTarget, target)) {
            if (target == null) {
                cancel();
            } else {
                hideTooltip();
                currentTarget = target;
                schedule();
            }
        } else if (target != null && popup != null) {
            toolTip.setTipText(textProvider.apply(target));
        }
    }

    /** Schedules a one-shot callback tagged with its target generation. */
    private void schedule() {
        if (timer != null) {
            timer.stop();
        }
        long tag = ++generation;
        timer = new Timer(delayMillis, event -> showTooltip(tag));
        timer.setRepeats(false);
        timer.start();
    }

    /**
     * Cancels a pending or visible tooltip without removing the listeners or
     * disabling later hovers. Also invalidates already queued callbacks.
     */
    void cancel() {
        generation++;
        if (timer != null) {
            timer.stop();
        }
        currentTarget = null;
        hideTooltip();
    }

    /** Deactivates the handler while its component is out of the hierarchy. */
    void deactivate() {
        active = false;
        cancel();
    }

    /** Updates an already visible tooltip after a model refresh. */
    void refresh() {
        if (active && popup != null && currentTarget != null) {
            toolTip.setTipText(textProvider.apply(currentTarget));
        }
    }

    /** @return the text for the current target, or {@code null} if none */
    String currentText() {
        return currentTarget == null ? null : textProvider.apply(currentTarget);
    }

    /** @return the generation of the currently scheduled callback */
    long currentGeneration() {
        return generation;
    }

    /** Runs a scheduled callback only if its generation is still current. */
    void showTooltip(long expectedGeneration) {
        if (expectedGeneration == generation) {
            showTooltip();
        }
    }

    /** Shows the tooltip if the pointer is still over the root. */
    void showTooltip() {
        if (!active || !installed || currentTarget == null) {
            return;
        }
        Point location = pointerLocation();
        if (location == null || !isPointerInside(location)) {
            cancel();
            return;
        }
        // Revalidate the target with the same pointer snapshot. A nested
        // target may have changed before its mouseMoved event was delivered.
        T target = targetProvider.apply(rootPoint(location));
        if (!Objects.equals(currentTarget, target)) {
            cancel();
            if (target != null) {
                currentTarget = target;
                schedule();
            }
            return;
        }
        // A valid callback may replace an older popup; never leak it.
        hideTooltip();
        String text = textProvider.apply(currentTarget);
        if (text == null || text.isEmpty()) {
            cancel();
            return;
        }
        toolTip.setComponent(root);
        toolTip.setTipText(text);
        popup = popupFactory.getPopup(root, toolTip,
                location.x + 16, location.y + 16);
        if (popup != null) {
            popup.show();
        } else {
            cancel();
        }
    }

    /** @return whether the supplied pointer snapshot is inside the root */
    boolean isPointerInside(Point location) {
        if (!root.isShowing() || location == null) {
            return false;
        }
        Point rootLocation = root.getLocationOnScreen();
        return new Rectangle(rootLocation.x, rootLocation.y,
                root.getWidth(), root.getHeight()).contains(location);
    }

    /** Converts one pointer snapshot into root coordinates. */
    Point rootPoint(Point screenLocation) {
        Point rootPoint = new Point(screenLocation);
        SwingUtilities.convertPointFromScreen(rootPoint, root);
        return rootPoint;
    }

    /** @return one current pointer location in screen coordinates */
    Point pointerLocation() {
        try {
            PointerInfo pointer = MouseInfo.getPointerInfo();
            return pointer == null ? null : pointer.getLocation();
        } catch (HeadlessException e) {
            return null;
        }
    }

    private void hideTooltip() {
        if (popup != null) {
            popup.hide();
            popup = null;
        }
    }
}
