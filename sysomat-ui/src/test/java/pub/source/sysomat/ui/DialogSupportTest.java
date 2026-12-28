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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.UIManager;

import org.junit.jupiter.api.Test;

/** Runtime-locale tests for the Swing dialog helpers. */
class DialogSupportTest {

    @Test
    void optionPanesUseTheSelectedLanguage() {
        JOptionPane german = DialogSupport.createOptionPane("message",
                JOptionPane.WARNING_MESSAGE,
                JOptionPane.YES_NO_CANCEL_OPTION, null, null, null,
                Messages.forLocale(Locale.GERMAN));
        assertArrayEquals(new Object[] {"Ja", "Nein", "Abbrechen"},
                german.getOptions());

        JOptionPane english = DialogSupport.createOptionPane("message",
                JOptionPane.WARNING_MESSAGE,
                JOptionPane.YES_NO_CANCEL_OPTION, null, null, null,
                Messages.forLocale(Locale.ENGLISH));
        assertArrayEquals(new Object[] {"Yes", "No", "Cancel"},
                english.getOptions());
    }

    @Test
    void fileChooserUsesLocalizedApproveAndChromeStrings() {
        JFileChooser chooser = new JFileChooser();
        DialogSupport.configureFileChooser(chooser,
                Messages.forLocale(Locale.GERMAN), JFileChooser.SAVE_DIALOG);
        assertEquals("Speichern", chooser.getApproveButtonText());
        assertEquals("Speichern", UIManager.get("FileChooser.saveButtonText"));
        assertEquals("Abbrechen", UIManager.get("FileChooser.cancelButtonText"));
        assertEquals("Ordner:", UIManager.get("FileChooser.lookInLabelText"));

        DialogSupport.configureFileChooser(chooser,
                Messages.forLocale(Locale.ENGLISH), JFileChooser.OPEN_DIALOG);
        assertEquals("Open", chooser.getApproveButtonText());
        assertEquals("Open", UIManager.get("FileChooser.openButtonText"));
        assertEquals("Cancel", UIManager.get("FileChooser.cancelButtonText"));
        assertEquals("Look in:", UIManager.get("FileChooser.lookInLabelText"));
    }
}
