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

/**
 * The two retro colour themes of the main window (issue #48). The mapping
 * from a theme to the actual look-and-feel settings lives in the Swing
 * layer ({@link Themes}); this enum stays headless so the view model
 * and its tests never touch Swing (AGENTS.md section 7: UI logic lives
 * in testable view models).
 */
public enum Theme {
    /** Beige 1980s workbench aesthetic; the default theme. */
    WORKBENCH,
    /** Dark green-phosphor CRT terminal aesthetic. */
    PHOSPHOR
}
