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

import java.io.File;

/**
 * Remembers the starting directory of file-open dialogs for one application
 * model. The initial directory is the process working directory. A directory
 * becomes current only after a regular file has been opened successfully;
 * callers must invoke {@link #rememberOpenedFile(File)} after that success.
 * Invalid selections and cancellations therefore leave the previous directory
 * untouched.
 */
final class FileDialogModel {

    private File openDirectory;

    /** Creates a model whose initial directory is {@code user.dir}. */
    FileDialogModel() {
        this(workingDirectory());
    }

    /**
     * Creates a model with an explicit initial directory.
     *
     * @param workingDirectory initial directory, not {@code null}
     */
    FileDialogModel(File workingDirectory) {
        if (workingDirectory == null) {
            throw new IllegalArgumentException(
                    "workingDirectory must not be null");
        }
        openDirectory = workingDirectory.getAbsoluteFile();
    }

    /** @return the directory for the next open dialog */
    File getOpenDirectory() {
        return openDirectory;
    }

    /**
     * Remembers the parent directory of a successfully opened regular file.
     * Missing files, directories, and {@code null} are ignored so a failed
     * selection cannot destroy the last valid starting directory.
     *
     * @param file the successfully opened file, or an invalid selection
     */
    void rememberOpenedFile(File file) {
        if (file == null) {
            return;
        }
        File absolute = file.getAbsoluteFile();
        if (!absolute.isFile()) {
            return;
        }
        File parent = absolute.getParentFile();
        if (parent != null) {
            openDirectory = parent;
        }
    }

    private static File workingDirectory() {
        String directory = System.getProperty("user.dir");
        if (directory == null || directory.isBlank()) {
            return new File(".").getAbsoluteFile();
        }
        return new File(directory).getAbsoluteFile();
    }
}
