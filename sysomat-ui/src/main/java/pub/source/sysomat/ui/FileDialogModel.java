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
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * Remembers the starting directory of file-open dialogs for one application
 * model. The standard directory is the process working directory. A valid
 * directory is persisted in the client-side Java preferences store and is
 * reused after a program restart. If the stored directory no longer exists,
 * the standard directory is used instead. Callers invoke
 * {@link #rememberOpenedFile(File)} only after a successful file open;
 * cancellations and invalid selections therefore leave the previous directory
 * untouched.
 */
final class FileDialogModel {

    private static final String PREFERENCES_NODE = "pub.source.sysomat";
    private static final String DIRECTORY_KEY = "lastOpenDirectory";

    private final Preferences preferences;
    private final File workingDirectory;
    private File openDirectory;

    /** Creates a model using the persistent application preference node. */
    FileDialogModel() {
        this(defaultPreferences(), workingDirectory());
    }

    /**
     * Creates a model with explicit storage and standard directory.
     *
     * @param preferences preference node, or {@code null} if unavailable
     * @param workingDirectory standard directory, not {@code null}
     */
    FileDialogModel(Preferences preferences, File workingDirectory) {
        if (workingDirectory == null) {
            throw new IllegalArgumentException(
                    "workingDirectory must not be null");
        }
        this.preferences = preferences;
        this.workingDirectory = workingDirectory.getAbsoluteFile();
        openDirectory = loadDirectory();
    }

    /**
     * Returns the directory for the next open dialog. A stored directory that
     * has been removed since the previous access falls back to the standard
     * directory immediately.
     *
     * @return the current starting directory
     */
    File getOpenDirectory() {
        if (!isDirectory(openDirectory)) {
            openDirectory = workingDirectory;
        }
        return openDirectory;
    }

    /**
     * Remembers and persists the parent directory of a successfully opened
     * regular file. Missing files, directories, and {@code null} are ignored.
     * A preference-store failure does not undo the in-memory directory or
     * prevent the already successful file open.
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
        if (parent == null) {
            return;
        }
        openDirectory = parent;
        if (preferences == null) {
            return;
        }
        try {
            preferences.put(DIRECTORY_KEY, parent.getAbsolutePath());
            preferences.flush();
        } catch (BackingStoreException | RuntimeException e) {
            System.err.println("Sys-O-Mat: could not persist the file-open "
                    + "directory: " + e);
        }
    }

    private File loadDirectory() {
        if (preferences != null) {
            try {
                String saved = preferences.get(DIRECTORY_KEY, null);
                if (saved != null && !saved.isBlank()) {
                    File candidate = new File(saved).getAbsoluteFile();
                    if (candidate.isDirectory()) {
                        return candidate;
                    }
                }
            } catch (RuntimeException e) {
                // An unavailable preference store simply selects the default.
                return workingDirectory;
            }
        }
        return workingDirectory;
    }

    private static boolean isDirectory(File directory) {
        try {
            return directory.isDirectory();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Preferences defaultPreferences() {
        try {
            return Preferences.userRoot().node(PREFERENCES_NODE);
        } catch (RuntimeException e) {
            // Preferences are optional; the in-memory default still works.
            return null;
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
