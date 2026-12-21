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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for the shared starting-directory memory of open dialogs. */
class FileDialogModelTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("the first dialog starts in the process working directory")
    void startsInWorkingDirectory() {
        FileDialogModel model = new FileDialogModel();

        assertEquals(new File(System.getProperty("user.dir"))
                .getAbsoluteFile(), model.getOpenDirectory());
    }

    @Test
    @DisplayName("a successful open reuses the file parent on the next dialog")
    void remembersLastOpenedDirectory() throws Exception {
        FileDialogModel model = new FileDialogModel(tempDir.toFile());
        Path first = Files.createDirectory(tempDir.resolve("first"));
        Path second = Files.createDirectory(tempDir.resolve("second"));
        Path firstFile = Files.writeString(first.resolve("one.asm"), "one");
        Path secondFile = Files.writeString(second.resolve("two.sysc"), "two");

        model.rememberOpenedFile(firstFile.toFile());
        assertEquals(first.toFile().getAbsoluteFile(),
                model.getOpenDirectory());

        model.rememberOpenedFile(secondFile.toFile());
        assertEquals(second.toFile().getAbsoluteFile(),
                model.getOpenDirectory());
    }

    @Test
    @DisplayName("cancelled and invalid selections preserve the last directory")
    void invalidSelectionsPreserveDirectory() throws Exception {
        FileDialogModel model = new FileDialogModel(tempDir.toFile());
        Path directory = Files.createDirectory(tempDir.resolve("valid"));
        Path file = Files.writeString(directory.resolve("valid.asm"), "valid");
        model.rememberOpenedFile(file.toFile());
        File expected = directory.toFile().getAbsoluteFile();

        model.rememberOpenedFile(null);
        model.rememberOpenedFile(tempDir.toFile());
        model.rememberOpenedFile(tempDir.resolve("missing.asm").toFile());

        assertEquals(expected, model.getOpenDirectory());
    }
}
