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
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** File-format tests for {@link PageFaultExport}. */
class PageFaultExportTest {

    @TempDir
    Path directory;

    @Test
    void csvIsWrittenAsUtf8() throws Exception {
        Path file = directory.resolve("stats.csv");
        String csv = PageFaultStatsModel.CSV_HEADER + "\n"
                + "100,0,00000000,3,1,10.000,1000,0\n"
                + "# Arbeitspeicher\n";
        PageFaultExport.writeCsv(file, csv);
        assertEquals(csv, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void exportExtensionIsAddedOnlyWhenMissing() {
        assertEquals(directory.resolve("stats.csv"),
                PageFaultExport.withExtension(directory.resolve("stats"), "csv"));
        assertEquals(directory.resolve("stats.CSV"),
                PageFaultExport.withExtension(directory.resolve("stats.CSV"), "csv"));
        assertEquals(directory.resolve("chart.png"),
                PageFaultExport.withExtension(directory.resolve("chart"), "png"));
    }

    @Test
    void pngIsWrittenAsReadableImage() throws Exception {
        Path file = directory.resolve("chart.png");
        BufferedImage image = new BufferedImage(7, 5,
                BufferedImage.TYPE_INT_RGB);
        PageFaultExport.writePng(file, image);
        BufferedImage read = ImageIO.read(file.toFile());
        assertNotNull(read);
        assertEquals(7, read.getWidth());
        assertEquals(5, read.getHeight());
    }
}
