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

import java.awt.Component;
import java.util.Objects;

import javax.swing.Icon;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.UIManager;

/**
 * Creates Swing dialogs whose buttons and file-chooser chrome follow the
 * application language rather than the JVM default locale.
 *
 * <p>FlatLaf and the basic Swing delegates obtain several standard strings
 * from {@link UIManager}. The application installs the active translations
 * there as UI resources. Option panes additionally receive explicit options,
 * so their behaviour does not depend on a look-and-feel implementation.</p>
 */
final class DialogSupport {

    private static final String[][] UI_STRINGS = {
            {"OptionPane.okButtonText", "dialog.button.ok"},
            {"OptionPane.yesButtonText", "dialog.button.yes"},
            {"OptionPane.noButtonText", "dialog.button.no"},
            {"OptionPane.cancelButtonText", "dialog.button.cancel"},
            {"FileChooser.approveButtonText", "dialog.file.open"},
            {"FileChooser.openButtonText", "dialog.file.open"},
            {"FileChooser.saveButtonText", "dialog.file.save"},
            {"FileChooser.cancelButtonText", "dialog.button.cancel"},
            {"FileChooser.lookInLabelText", "dialog.file.lookIn"},
            {"FileChooser.fileNameLabelText", "dialog.file.fileName"},
            {"FileChooser.filesOfTypeLabelText", "dialog.file.filesOfType"},
            {"FileChooser.folderNameLabelText", "dialog.file.folderName"},
            {"FileChooser.newFolderButtonText", "dialog.file.newFolder"},
            {"FileChooser.upFolderButtonToolTipText", "dialog.file.upFolder"},
            {"FileChooser.homeFolderButtonToolTipText", "dialog.file.homeFolder"},
            {"FileChooser.detailsViewButtonToolTipText", "dialog.file.details"},
            {"FileChooser.listViewButtonToolTipText", "dialog.file.list"},
            {"FileChooser.helpButtonText", "dialog.file.help"},
            {"FileChooser.directoryOpenButtonToolTipText", "dialog.file.open"},
            {"FileChooser.directoryOpenButtonText", "dialog.file.open"},
            {"FileChooser.dontAddExtensionButtonText",
                    "dialog.file.dontAddExtension"},
            {"FileChooser.dontAddExtensionButtonToolTipText",
                    "dialog.file.dontAddExtension"},
            {"FileChooser.addExtensionButtonText", "dialog.file.addExtension"},
            {"FileChooser.addExtensionButtonToolTipText",
                    "dialog.file.addExtension"}
    };

    private DialogSupport() {
    }

    /** Applies the active language to standard Swing dialog strings. */
    static void apply(Messages messages) {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        for (String[] mapping : UI_STRINGS) {
            UIManager.put(mapping[0], messages.get(mapping[1]));
        }
    }

    /** Configures the approve and cancel buttons of a file chooser. */
    static void configureFileChooser(JFileChooser chooser, Messages messages,
            int dialogType) {
        if (chooser == null || messages == null) {
            throw new IllegalArgumentException(
                    "chooser and messages must not be null");
        }
        apply(messages);
        chooser.updateUI();
        chooser.setDialogType(dialogType);
        String approveKey = dialogType == JFileChooser.SAVE_DIALOG
                ? "dialog.file.save" : "dialog.file.open";
        chooser.setApproveButtonText(messages.get(approveKey));
    }

    /** Shows a file chooser with localized chrome. */
    static int showOpenDialog(JFileChooser chooser, Component parent,
            Messages messages) {
        configureFileChooser(chooser, messages, JFileChooser.OPEN_DIALOG);
        return chooser.showOpenDialog(parent);
    }

    /** Shows a save dialog with localized chrome. */
    static int showSaveDialog(JFileChooser chooser, Component parent,
            Messages messages) {
        configureFileChooser(chooser, messages, JFileChooser.SAVE_DIALOG);
        return chooser.showSaveDialog(parent);
    }

    /** Shows an information, warning, question, or error message. */
    static void showMessageDialog(Component parent, Object message,
            String title, int messageType, Messages messages) {
        Object ok = messages.get("dialog.button.ok");
        showOptionDialog(parent, message, title, JOptionPane.DEFAULT_OPTION,
                messageType, null, new Object[] {ok}, ok, messages);
    }

    /** Shows a confirmation dialog with localized standard buttons. */
    static int showConfirmDialog(Component parent, Object message,
            String title, int optionType, int messageType, Messages messages) {
        int result = showOptionDialog(parent, message, title, optionType,
                messageType, null, null, null, messages);
        if (result == JOptionPane.CLOSED_OPTION) {
            return result;
        }
        if (optionType == JOptionPane.OK_CANCEL_OPTION) {
            return result == 0 ? JOptionPane.OK_OPTION
                    : JOptionPane.CANCEL_OPTION;
        }
        return result;
    }

    /** Shows a localized input dialog and returns its value or {@code null}. */
    static Object showInputDialog(Component parent, Object message,
            String title, int messageType, Icon icon, Object[] selectionValues,
            Object initialSelectionValue, Messages messages) {
        apply(messages);
        Object ok = messages.get("dialog.button.ok");
        Object cancel = messages.get("dialog.button.cancel");
        JOptionPane pane = new JOptionPane(message, messageType,
                JOptionPane.OK_CANCEL_OPTION, icon, new Object[] {ok, cancel},
                ok);
        pane.setInitialSelectionValue(initialSelectionValue);
        if (selectionValues != null) {
            pane.setSelectionValues(selectionValues);
        }
        show(pane, parent, title);
        return Objects.equals(pane.getValue(), ok) ? pane.getInputValue() : null;
    }

    /** Shows an option dialog and returns the selected option index. */
    static int showOptionDialog(Component parent, Object message,
            String title, int optionType, int messageType, Icon icon,
            Object[] options, Object initialValue, Messages messages) {
        JOptionPane pane = createOptionPane(message, messageType, optionType,
                icon, options, initialValue, messages);
        show(pane, parent, title);
        Object value = pane.getValue();
        if (value == null || value == JOptionPane.UNINITIALIZED_VALUE) {
            return JOptionPane.CLOSED_OPTION;
        }
        Object[] actualOptions = pane.getOptions();
        for (int index = 0; index < actualOptions.length; index++) {
            if (Objects.equals(value, actualOptions[index])) {
                return index;
            }
        }
        return JOptionPane.CLOSED_OPTION;
    }

    /** Creates an option pane with explicit, localized standard options. */
    static JOptionPane createOptionPane(Object message, int messageType,
            int optionType, Icon icon, Object[] options, Object initialValue,
            Messages messages) {
        apply(messages);
        Object[] actualOptions = options == null
                ? defaultOptions(optionType, messages) : options.clone();
        Object initial = initialValue;
        if (initial == null && actualOptions.length > 0) {
            initial = actualOptions[0];
        }
        return new JOptionPane(message, messageType, optionType, icon,
                actualOptions, initial);
    }

    private static Object[] defaultOptions(int optionType, Messages messages) {
        return switch (optionType) {
            case JOptionPane.YES_NO_OPTION -> new Object[] {
                    messages.get("dialog.button.yes"),
                    messages.get("dialog.button.no")};
            case JOptionPane.YES_NO_CANCEL_OPTION -> new Object[] {
                    messages.get("dialog.button.yes"),
                    messages.get("dialog.button.no"),
                    messages.get("dialog.button.cancel")};
            case JOptionPane.OK_CANCEL_OPTION -> new Object[] {
                    messages.get("dialog.button.ok"),
                    messages.get("dialog.button.cancel")};
            default -> new Object[] {messages.get("dialog.button.ok")};
        };
    }

    private static void show(JOptionPane pane, Component parent, String title) {
        JDialog dialog = pane.createDialog(parent, title);
        try {
            dialog.setVisible(true);
        } finally {
            dialog.dispose();
        }
    }
}
