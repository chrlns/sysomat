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

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for the persistent starting-directory memory of open dialogs. */
class FileDialogModelTest {

    @TempDir
    Path tempDir;

    private Preferences preferences;

    @BeforeEach
    void createPreferences() {
        preferences = Preferences.userRoot().node(
                "sysomat-test-" + UUID.randomUUID());
    }

    @AfterEach
    void removePreferences() throws BackingStoreException {
        preferences.removeNode();
        Preferences.userRoot().flush();
    }

    @Test
    @DisplayName("the first dialog starts in the standard directory")
    void startsInStandardDirectory() {
        FileDialogModel model = model(tempDir.toFile());

        assertEquals(tempDir.toFile().getAbsoluteFile(),
                model.getOpenDirectory());
    }

    @Test
    @DisplayName("the last directory survives a model restart")
    void remembersDirectoryAcrossRestart() throws Exception {
        Path first = Files.createDirectory(tempDir.resolve("first"));
        Path second = Files.createDirectory(tempDir.resolve("second"));
        Path firstFile = Files.writeString(first.resolve("one.asm"), "one");
        Path secondFile = Files.writeString(second.resolve("two.sysc"), "two");
        FileDialogModel model = model(tempDir.toFile());

        model.rememberOpenedFile(firstFile.toFile());
        assertEquals(first.toFile().getAbsoluteFile(),
                model(tempDir.toFile()).getOpenDirectory());

        model.rememberOpenedFile(secondFile.toFile());
        assertEquals(second.toFile().getAbsoluteFile(),
                model(tempDir.toFile()).getOpenDirectory());
    }

    @Test
    @DisplayName("a removed saved directory falls back to the standard directory")
    void removedDirectoryFallsBack() throws Exception {
        Path directory = Files.createDirectory(tempDir.resolve("removed"));
        Path file = Files.writeString(directory.resolve("program.asm"), "test");
        FileDialogModel model = model(tempDir.toFile());
        model.rememberOpenedFile(file.toFile());
        Files.delete(file);
        Files.delete(directory);

        assertEquals(tempDir.toFile().getAbsoluteFile(),
                model.getOpenDirectory());
        assertEquals(tempDir.toFile().getAbsoluteFile(),
                model(tempDir.toFile()).getOpenDirectory());
    }

    @Test
    @DisplayName("cancelled and invalid selections preserve the last directory")
    void invalidSelectionsPreserveDirectory() throws Exception {
        FileDialogModel model = model(tempDir.toFile());
        Path directory = Files.createDirectory(tempDir.resolve("valid"));
        Path file = Files.writeString(directory.resolve("valid.asm"), "valid");
        model.rememberOpenedFile(file.toFile());
        File expected = directory.toFile().getAbsoluteFile();

        model.rememberOpenedFile(null);
        model.rememberOpenedFile(tempDir.toFile());
        model.rememberOpenedFile(tempDir.resolve("missing.asm").toFile());

        assertEquals(expected, model.getOpenDirectory());
    }

    private FileDialogModel model(File standardDirectory) {
        return new FileDialogModel(preferences, standardDirectory);
    }
}
