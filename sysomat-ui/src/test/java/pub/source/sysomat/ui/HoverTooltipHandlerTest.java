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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToolTip;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tests for the delayed, component-local hardware tooltip behavior. */
class HoverTooltipHandlerTest {

    @Test
    @DisplayName("the mainboard hover delay is two seconds")
    void defaultDelayIsTwoSeconds() {
        assertEquals(2000, HoverTooltipHandler.DEFAULT_DELAY_MILLIS);
    }

    @Test
    @DisplayName("a descendant triggers the tooltip only after the delay")
    void descendantShowsAfterDelay() throws Exception {
        JPanel root = new JPanel();
        JLabel child = new JLabel("child");
        root.add(child);
        TrackingHandler handler = new TrackingHandler(root, 200);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(child, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                assertEquals(0, handler.showCount.get());
            });
            assertTrue(handler.shown.await(2, TimeUnit.SECONDS));
            assertEquals("CPU details", handler.currentText());
        } finally {
            handler.cancel();
        }
    }

    @Test
    @DisplayName("exit does not disable the next hover")
    void exitAndReenterSchedulesTooltipAgain() throws Exception {
        JPanel root = new JPanel();
        TrackingHandler handler = new TrackingHandler(root, 200);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                fire(root, MouseEvent.MOUSE_EXITED, new Point(2, 2));
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
            });
            assertTrue(handler.shown.await(2, TimeUnit.SECONDS));
            assertEquals(1, handler.showCount.get());
        } finally {
            handler.cancel();
        }
    }

    @Test
    @DisplayName("lifecycle deactivation requires install to reactivate")
    void deactivateAndInstallReactivate() throws Exception {
        JPanel root = new JPanel();
        TrackingHandler handler = new TrackingHandler(root, 200);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                handler.deactivate();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
            });
            assertFalse(handler.shown.await(400, TimeUnit.MILLISECONDS));
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
            });
            assertTrue(handler.shown.await(2, TimeUnit.SECONDS));
        } finally {
            handler.cancel();
        }
    }

    @Test
    @DisplayName("leaving the object cancels a pending tooltip")
    void exitCancelsPendingTooltip() throws Exception {
        JPanel root = new JPanel();
        TrackingHandler handler = new TrackingHandler(root, 200);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                fire(root, MouseEvent.MOUSE_EXITED, new Point(2, 2));
            });
            assertFalse(handler.shown.await(400, TimeUnit.MILLISECONDS));
            assertEquals(0, handler.showCount.get());
        } finally {
            handler.cancel();
        }
    }

    @Test
    @DisplayName("a stale nested-target callback cannot replace a popup")
    void staleNestedTargetCallbackIsIgnored() throws Exception {
        JPanel root = new JPanel();
        FakePopupFactory factory = new FakePopupFactory();
        PopupHandler handler = new PopupHandler(root,
                point -> point.x < 50 ? "RAM" : "TLB", factory);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(10, 10));
                handler.showTooltip(handler.currentGeneration());
                assertEquals(1, factory.popups.size());
                FakePopup first = factory.popups.get(0);
                assertTrue(first.visible);
                long stale = handler.currentGeneration();

                fire(root, MouseEvent.MOUSE_MOVED, new Point(60, 10));
                handler.location(new Point(60, 10));
                assertFalse(first.visible);
                handler.showTooltip(stale);
                assertEquals(1, factory.popups.size());
                handler.showTooltip(handler.currentGeneration());
                assertEquals(2, factory.popups.size());
                assertTrue(factory.popups.get(1).visible);
                assertFalse(first.visible);
            });
        } finally {
            handler.deactivate();
        }
    }

    @Test
    @DisplayName("pointer movement is revalidated before showing details")
    void pointerChangeIsValidatedBeforeShowing() throws Exception {
        JPanel root = new JPanel();
        FakePopupFactory factory = new FakePopupFactory();
        PopupHandler handler = new PopupHandler(root,
                point -> point.x < 50 ? "RAM" : "TLB", factory);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(10, 10));
                handler.showTooltip(handler.currentGeneration());
                FakePopup first = factory.popups.get(0);
                assertTrue(first.visible);

                // The pointer moves without a corresponding mouseMoved event.
                handler.location(new Point(60, 10));
                handler.showTooltip(handler.currentGeneration());
                assertFalse(first.visible);
                assertEquals(1, factory.popups.size());
                assertEquals("TLB details", handler.currentText());

                handler.showTooltip(handler.currentGeneration());
                assertEquals(2, factory.popups.size());
                assertTrue(factory.popups.get(1).text()
                        .contains("TLB details"));
            });
        } finally {
            handler.deactivate();
        }
    }

    @Test
    @DisplayName("mouse press hides a real popup")
    void pressDismissesVisibleTooltip() throws Exception {
        JPanel root = new JPanel();
        FakePopupFactory factory = new FakePopupFactory();
        PopupHandler handler = new PopupHandler(root, point -> "CPU", factory);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                handler.showTooltip(handler.currentGeneration());
                FakePopup popup = factory.popups.get(0);
                assertTrue(popup.visible);
                fire(root, MouseEvent.MOUSE_PRESSED, new Point(2, 2));
                assertFalse(popup.visible);
            });
        } finally {
            handler.deactivate();
        }
    }

    @Test
    @DisplayName("deactivate hides the popup until install reactivates")
    void deactivateHidesPopup() throws Exception {
        JPanel root = new JPanel();
        FakePopupFactory factory = new FakePopupFactory();
        PopupHandler handler = new PopupHandler(root, point -> "CPU", factory);
        try {
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                handler.showTooltip(handler.currentGeneration());
                FakePopup first = factory.popups.get(0);
                assertTrue(first.visible);
                handler.deactivate();
                assertFalse(first.visible);
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                assertEquals(1, factory.popups.size());
            });
            SwingUtilities.invokeAndWait(() -> {
                handler.install();
                fire(root, MouseEvent.MOUSE_ENTERED, new Point(2, 2));
                handler.showTooltip(handler.currentGeneration());
                assertEquals(2, factory.popups.size());
                assertTrue(factory.popups.get(1).visible);
            });
        } finally {
            handler.deactivate();
        }
    }

    private static void fire(Component component, int id, Point point) {
        MouseEvent event = new MouseEvent(component, id, 0, 0,
                point.x, point.y, 0, false);
        if (id == MouseEvent.MOUSE_ENTERED || id == MouseEvent.MOUSE_EXITED
                || id == MouseEvent.MOUSE_PRESSED) {
            for (MouseListener listener : component.getMouseListeners()) {
                if (id == MouseEvent.MOUSE_ENTERED) {
                    listener.mouseEntered(event);
                } else if (id == MouseEvent.MOUSE_EXITED) {
                    listener.mouseExited(event);
                } else {
                    listener.mousePressed(event);
                }
            }
        } else {
            for (MouseMotionListener listener
                    : component.getMouseMotionListeners()) {
                listener.mouseMoved(event);
            }
        }
    }

    private static final class TrackingHandler
            extends HoverTooltipHandler<String> {
        private final AtomicInteger showCount = new AtomicInteger();
        private final CountDownLatch shown = new CountDownLatch(1);

        private TrackingHandler(JPanel root, int delayMillis) {
            super(root, point -> "CPU", text -> text + " details", delayMillis);
        }

        @Override
        void showTooltip() {
            showCount.incrementAndGet();
            shown.countDown();
        }
    }

    /** Uses the real tooltip implementation with a display-free popup. */
    private static final class PopupHandler
            extends HoverTooltipHandler<String> {
        private PopupHandler(JPanel root,
                Function<Point, String> targetProvider,
                PopupFactory popupFactory) {
            super(root, targetProvider, text -> text + " details", 200,
                    popupFactory);
        }

        private Point location = new Point(10, 10);

        private void location(Point location) {
            this.location = location;
        }

        @Override
        boolean isPointerInside(Point location) {
            return true;
        }

        @Override
        Point rootPoint(Point screenLocation) {
            return screenLocation;
        }

        @Override
        Point pointerLocation() {
            return location;
        }
    }

    private static final class FakePopupFactory extends PopupFactory {
        private final List<FakePopup> popups = new ArrayList<>();

        @Override
        public Popup getPopup(Component owner, Component contents, int x,
                int y) {
            FakePopup popup = new FakePopup(contents);
            popups.add(popup);
            return popup;
        }
    }

    private static final class FakePopup extends Popup {
        private final JToolTip toolTip;
        private boolean visible;

        private FakePopup(Component contents) {
            toolTip = (JToolTip) contents;
        }

        private String text() {
            return toolTip.getTipText();
        }

        @Override
        public void show() {
            visible = true;
        }

        @Override
        public void hide() {
            visible = false;
        }
    }
}
