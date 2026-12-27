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

import javax.swing.JTabbedPane;

/**
 * Tabbed pane with stable header hover during machine-view refreshes.
 * Keeping the delegate in {@link #updateUI()} also preserves the behaviour
 * after a look-and-feel or theme change.
 */
final class HoverStableTabbedPane extends JTabbedPane {

    private static final long serialVersionUID = 1L;

    @Override
    public void updateUI() {
        setUI(new HoverStableTabbedPaneUI());
    }
}
