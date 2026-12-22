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

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * File writing for the page-fault exports of task T8.3 (CSV and PNG).
 * Kept separate from {@link PageFaultPanel} so the export itself is
 * unit-testable without a file chooser; the UI module is the only
 * module allowed to touch files and images (AGENTS.md section 3.2).
 */
final class PageFaultExport {

    private PageFaultExport() {
    }

    /**
     * Appends the export extension when the selected file name does not
     * already carry it. Existing extensions are matched case-insensitively.
     *
     * @param file the selected target file
     * @param extension the extension without a dot, for example {@code csv}
     * @return the target path with exactly the requested suffix
     */
    static Path withExtension(Path file, String extension) {
        String fileName = file.getFileName().toString();
        String suffix = "." + extension;
        if (fileName.toLowerCase(Locale.ROOT).endsWith(suffix)) {
            return file;
        }
        return file.resolveSibling(fileName + suffix);
    }

    /**
     * Writes the CSV text as UTF-8.
     *
     * @param file the target file
     * @param csv  the CSV text, typically {@link
     *        PageFaultStatsModel#toCsv()}
     * @throws IOException if the file cannot be written
     */
    static void writeCsv(Path file, String csv) throws IOException {
        Files.write(file, csv.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Writes the image as PNG.
     *
     * @param file  the target file
     * @param image the rendered chart, typically {@link
     *        PageFaultChart#render(int, int)}
     * @throws IOException if the file cannot be written or no PNG
     *         writer is available
     */
    static void writePng(Path file, BufferedImage image)
            throws IOException {
        if (!ImageIO.write(image, "png", file.toFile())) {
            throw new IOException("no PNG image writer available");
        }
    }
}
