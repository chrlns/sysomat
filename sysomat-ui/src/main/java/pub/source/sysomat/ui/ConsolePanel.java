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
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;

/**
 * Swing view of the simulated console and its deterministic keyboard input.
 * The selected colour theme styles this panel and all its children. Only
 * {@link #refresh()} samples the machine, through {@link ConsoleModel}; text,
 * encoding changes and painting use the latest immutable snapshot. Physical
 * keys are accepted only while the input field owns the focus. Touch buttons
 * and physical keys share one handler, so both enter the same controller
 * protocol with the current logical timestamp.
 */
final class ConsolePanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 13);
    private static final Charset[] CHARSETS = {
            StandardCharsets.ISO_8859_1, StandardCharsets.UTF_8};
    private static final String[] CHARSET_KEYS = {
            "console.encoding.latin1", "console.encoding.utf8"};
    private static final String TOUCH_CHARACTERS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private final AppModel app;
    private final ConsoleModel console;
    private final JLabel headingLabel = new JLabel();
    private final JLabel encodingLabel = new JLabel();
    private final JComboBox<String> encodingCombo = new JComboBox<>();
    private final JTextArea outputArea = new JTextArea();
    private final CrtLabel statusLabel = new CrtLabel();
    private final JLabel keyboardLabel = new JLabel();
    private final JLabel touchLabel = new JLabel();
    private final JTextField keyboardInput = new JTextField();
    private final CrtLabel keyboardStatusLabel = new CrtLabel();
    private final JPanel touchPad = new JPanel(new GridLayout(0, 8, 2, 2));
    private final List<TouchKey> touchKeys = new ArrayList<>();
    private JScrollPane scroll;
    private boolean updating;
    private BiConsumer<Integer, Integer> keyboardInputHandler =
            (keyCode, character) -> { };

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
        applyCrtTheme();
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

        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
        bottom.add(statusLabel, BorderLayout.NORTH);

        JPanel inputPanel = new JPanel(new BorderLayout(4, 4));
        JPanel keyboardHeader = new JPanel(
                new FlowLayout(FlowLayout.LEFT, 6, 2));
        keyboardHeader.add(keyboardLabel);
        keyboardHeader.add(keyboardStatusLabel);
        inputPanel.add(keyboardHeader, BorderLayout.NORTH);

        keyboardInput.setName("keyboard.input");
        keyboardInput.setEditable(false);
        keyboardInput.setFocusable(true);
        keyboardInput.setColumns(40);
        keyboardInput.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent event) {
                handleKeyPressed(event);
            }
        });
        inputPanel.add(keyboardInput, BorderLayout.CENTER);

        JPanel touchPanel = new JPanel(new BorderLayout(4, 2));
        touchPanel.add(touchLabel, BorderLayout.NORTH);
        touchPad.setName("keyboard.touchPad");
        touchPanel.add(touchPad, BorderLayout.CENTER);
        inputPanel.add(touchPanel, BorderLayout.SOUTH);
        bottom.add(inputPanel, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        buildTouchKeys();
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

    private void buildTouchKeys() {
        for (int index = 0; index < TOUCH_CHARACTERS.length(); index++) {
            int character = TOUCH_CHARACTERS.charAt(index);
            addTouchKey(null, "keyboard.touch." + (char) character,
                    KeyEvent.getExtendedKeyCodeForChar(character), character);
        }
        addTouchKey("keyboard.key.space", "keyboard.touch.space",
                KeyEvent.VK_SPACE, ' ');
        addTouchKey("keyboard.key.enter", "keyboard.touch.enter",
                KeyEvent.VK_ENTER, '\n');
        addTouchKey("keyboard.key.backspace", "keyboard.touch.backspace",
                KeyEvent.VK_BACK_SPACE, '\b');
        addTouchKey("keyboard.key.tab", "keyboard.touch.tab",
                KeyEvent.VK_TAB, '\t');
    }

    private void addTouchKey(String textKey, String name, int keyCode,
            int character) {
        JButton button = new JButton();
        button.setName(name);
        button.setFocusable(false);
        button.setRequestFocusEnabled(false);
        button.setMargin(new Insets(2, 4, 2, 4));
        button.addActionListener(event -> {
            keyboardInput.requestFocusInWindow();
            submitKeyboardInput(keyCode, character);
        });
        touchPad.add(button);
        touchKeys.add(new TouchKey(button, textKey, character));
    }

    private void handleKeyPressed(KeyEvent event) {
        if (event.isControlDown() || event.isAltDown() || event.isMetaDown()) {
            return;
        }
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.VK_UNDEFINED) {
            return;
        }
        char keyChar = event.getKeyChar();
        int character = keyChar == KeyEvent.CHAR_UNDEFINED ? 0 : keyChar;
        submitKeyboardInput(keyCode, character);
        event.consume();
    }

    private void submitKeyboardInput(int keyCode, int character) {
        keyboardInputHandler.accept(keyCode, character);
    }

    /**
     * Sets the shared physical-key and touch input recipient.
     *
     * @param handler receives key code and character, not {@code null}
     */
    void setKeyboardInputHandler(BiConsumer<Integer, Integer> handler) {
        if (handler == null) {
            throw new IllegalArgumentException(
                    "keyboard handler must not be null");
        }
        keyboardInputHandler = handler;
    }

    /** Samples the console and publishes the new immutable snapshot. */
    void refresh() {
        console.refresh();
        updateView();
    }

    /** Re-reads all visible texts without accessing the machine. */
    void applyTexts() {
        Messages messages = app.getMessages();
        if (outputArea.getAccessibleContext() != null) {
            outputArea.getAccessibleContext().setAccessibleName(
                    messages.get("access.console"));
        }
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
            keyboardLabel.setText(messages.get("keyboard.heading"));
            touchLabel.setText(messages.get("keyboard.touch"));
            keyboardInput.setText(messages.get("keyboard.focusHint"));
            keyboardInput.setToolTipText(messages.get("keyboard.focusHint"));
            for (TouchKey touchKey : touchKeys) {
                touchKey.button.setText(touchKey.textKey == null
                        ? new String(Character.toChars(touchKey.character))
                        : messages.get(touchKey.textKey));
                touchKey.button.setToolTipText(
                        messages.get("keyboard.touch.tip"));
            }
        } finally {
            updating = false;
        }
        updateView();
    }

    /** Reapplies the CRT palette after a theme switch. */
    void applyCrtTheme() {
        Theme theme = app.getTheme();
        CrtLabel.applyTo(outputArea, theme);
        CrtLabel.applyTo(scroll, theme);
        CrtLabel.applyTo(keyboardInput, theme);
        statusLabel.applyTheme(theme);
        keyboardStatusLabel.applyTheme(theme);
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
        String interruptState = messages.get(console.isKeyboardInterruptEnabled()
                ? "overview.enabled" : "overview.disabled");
        keyboardStatusLabel.setText(console.getKeyboardPendingCount() == 0
                ? messages.get("keyboard.status.empty", interruptState)
                : messages.get("keyboard.status.pending",
                        console.getKeyboardPendingCount(),
                        console.getNextKeyboardLogicalTime(), interruptState));
    }

    private static int charsetIndex(Charset charset) {
        for (int index = 0; index < CHARSETS.length; index++) {
            if (CHARSETS[index].equals(charset)) {
                return index;
            }
        }
        return 0;
    }

    private static final class TouchKey {
        private final JButton button;
        private final String textKey;
        private final int character;

        private TouchKey(JButton button, String textKey, int character) {
            this.button = button;
            this.textKey = textKey;
            this.character = character;
        }
    }
}
