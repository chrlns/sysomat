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

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

/**
 * Read-only Swing view of the simulated console. The surrounding
 * {@link VariantSupport} styles this panel and all its children in NORMAL,
 * RETRO and CRT modes. Only {@link #refresh()} samples the machine, through
 * {@link ConsoleModel}; text, encoding changes and painting use the latest
 * immutable snapshot.
 */
final class ConsolePanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 13);
    private static final Charset[] CHARSETS = {
            StandardCharsets.ISO_8859_1, StandardCharsets.UTF_8};
    private static final String[] CHARSET_KEYS = {
            "console.encoding.latin1", "console.encoding.utf8"};

    private final AppModel app;
    private final ConsoleModel console;
    private final JLabel headingLabel = new JLabel();
    private final JLabel encodingLabel = new JLabel();
    private final JComboBox<String> encodingCombo = new JComboBox<>();
    private final JTextArea outputArea = new JTextArea();
    private final LcdLabel statusLabel = new LcdLabel();
    private JScrollPane scroll;
    private boolean updating;

    /**
     * @param app the application model supplying messages, not {@code null}
     * @param console the headless console model, not {@code null}
     */
    ConsolePanel(AppModel app, ConsoleModel console) {
        if (app == null || console == null) {
            throw new IllegalArgumentException(
                    "app and console must not be null");
        }
        this.app = app;
        this.console = console;
        setLayout(new BorderLayout(4, 4));
        buildContent();
        applyTexts();
        applyLcdTheme();
    }

    private void buildContent() {
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        header.add(headingLabel);
        header.add(encodingLabel);
        header.add(encodingCombo);
        add(header, BorderLayout.NORTH);

        outputArea.setEditable(false);
        outputArea.setLineWrap(true);
        outputArea.setWrapStyleWord(true);
        outputArea.setFont(MONO);
        outputArea.setRows(20);
        outputArea.setColumns(60);
        outputArea.setMargin(new Insets(6, 6, 6, 6));
        scroll = new JScrollPane(outputArea);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);

        statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
        add(statusLabel, BorderLayout.SOUTH);

        encodingCombo.addActionListener(event -> {
            if (updating) {
                return;
            }
            int index = encodingCombo.getSelectedIndex();
            if (index >= 0 && index < CHARSETS.length) {
                console.setCharset(CHARSETS[index]);
                updateView();
            }
        });
    }

    /** Samples the console and publishes the new immutable snapshot. */
    void refresh() {
        console.refresh();
        updateView();
    }

    /** Re-reads all visible texts without accessing the machine. */
    void applyTexts() {
        Messages messages = app.getMessages();
        updating = true;
        try {
            headingLabel.setText(messages.get("console.heading"));
            encodingLabel.setText(messages.get("console.encoding"));
            encodingCombo.removeAllItems();
            for (String key : CHARSET_KEYS) {
                encodingCombo.addItem(messages.get(key));
            }
            encodingCombo.setSelectedIndex(charsetIndex(console.getCharset()));
            encodingCombo.setToolTipText(messages.get("console.encoding.tip"));
        } finally {
            updating = false;
        }
        updateView();
    }

    /** Reapplies the LCD palette after a theme or visual-variant switch. */
    void applyLcdTheme() {
        Theme theme = app.getTheme();
        LcdLabel.applyTo(outputArea, theme);
        LcdLabel.applyTo(scroll, theme);
        statusLabel.applyTheme(theme);
    }

    private void updateView() {
        String text = console.getText();
        if (!outputArea.getText().equals(text)) {
            outputArea.setText(text);
            outputArea.setCaretPosition(text.length());
        }
        Messages messages = app.getMessages();
        statusLabel.setText(console.getByteCount() == 0
                ? messages.get("console.status.empty")
                : messages.get("console.status.count",
                        console.getByteCount(), console.getCharacterCount()));
    }

    private static int charsetIndex(Charset charset) {
        for (int index = 0; index < CHARSETS.length; index++) {
            if (CHARSETS[index].equals(charset)) {
                return index;
            }
        }
        return 0;
    }
}
