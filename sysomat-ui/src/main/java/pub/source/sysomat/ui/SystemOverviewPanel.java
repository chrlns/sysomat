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
import java.awt.Color;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;

import pub.source.sysomat.kernel.ProcessState;

/**
 * Read-only start page of GUI phase 1. The panel displays consistent
 * snapshots from {@link SystemOverviewModel}; it never changes the machine.
 * A 4:3 CRT monitor with the shared console output stands on the left, while
 * a PCB-style mainboard on the right contains the existing CPU, memory,
 * process, operating-system and device cards, including live device cards and
 * a data-bus statistics strip. Its buttons and hardware components only ask
 * the containing {@link MachineViews} to select an existing detail tab, leaving
 * the central execution controls untouched. The separate console tab remains
 * available; removing it is a later UI decision.
 */
public final class SystemOverviewPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Font MONO =
            new Font(Font.MONOSPACED, Font.PLAIN, 12);

    /** Destinations of the detail links offered by the overview cards. */
    public enum Detail {
        /** Register and flags tab. */
        CPU,
        /** Memory laboratory tab. */
        MEMORY,
        /** Process tree in the memory laboratory tab. */
        PROCESSES,
        /** Live page-fault statistics tab. */
        OPERATING_SYSTEM,
        /** Hexdump tab for the device/MMIO addresses. */
        DEVICES
    }

    /** Application model supplying the current messages. */
    private final AppModel appModel;
    /** Headless model supplying the overview snapshots. */
    private final SystemOverviewModel overviewModel;
    /** Shared event model supplying data-bus statistics, or {@code null}. */
    private final EventListModel eventModel;
    /** Shared console model for the monitor and the existing console tab. */
    private final ConsoleModel consoleModel;
    /** CRT monitor on the left of the start-page hardware layout. */
    private CrtMonitorPanel monitor;
    /** Green PCB mainboard on the right of the start-page layout. */
    private MainboardPanel mainboard;
    /** Read-only console text displayed inside the monitor. */
    private JTextArea consoleOutput;
    /** Cards whose titles and buttons are retexted on language changes. */
    private final List<Card> cards = new ArrayList<>();
    /** Heading of the overview start page. */
    private final JLabel heading = new JLabel();
    /** Hint explaining that this page does not change the machine. */
    private final JLabel hint = new JLabel();
    /** Card showing CPU state and registers. */
    private Card cpuCard;
    /** Chip drawing inside the CPU card. */
    private CpuHardwarePanel cpuDiagram;
    /** Card showing RAM, TLB, frame pool and swap geometry. */
    private Card memoryCard;
    /** Board drawing inside the memory card. */
    private MemoryHardwarePanel memoryDiagram;
    /** Card showing the process table. */
    private Card processesCard;
    /** Card showing kernel, scheduler and page-fault components. */
    private Card operatingSystemCard;
    /** Card showing timer, console and swap device state. */
    private Card devicesCard;
    /** Live timer, console and swap cards inside the devices card. */
    private DeviceCardPanel deviceCards;
    /** Full-width data-bus statistics strip below the mainboard cards. */
    private BusStripPanel busStrip;
    /** Recipient of detail-link requests. */
    private Consumer<Detail> detailHandler = detail -> { };

    /**
     * Creates the overview panel.
     *
     * @param appModel supplies the current messages, not {@code null}
     * @param overviewModel supplies immutable machine snapshots, not {@code null}
     */
    public SystemOverviewPanel(AppModel appModel,
            SystemOverviewModel overviewModel) {
        this(appModel, overviewModel, null, null);
    }

    /**
     * Creates the overview with a shared console model.
     *
     * @param appModel supplies the current messages, not {@code null}
     * @param overviewModel supplies immutable machine snapshots, not {@code null}
     * @param consoleModel shared console model, or {@code null} to create one
     */
    SystemOverviewPanel(AppModel appModel, SystemOverviewModel overviewModel,
            ConsoleModel consoleModel) {
        this(appModel, overviewModel, consoleModel, null);
    }

    /**
     * Creates the overview with shared console and event models.
     *
     * @param appModel supplies the current messages, not {@code null}
     * @param overviewModel supplies immutable machine snapshots, not {@code null}
     * @param consoleModel shared console model, or {@code null} to create one
     * @param eventModel shared event model for bus statistics, or {@code null}
     */
    SystemOverviewPanel(AppModel appModel, SystemOverviewModel overviewModel,
            ConsoleModel consoleModel, EventListModel eventModel) {
        if (appModel == null || overviewModel == null) {
            throw new IllegalArgumentException("models must not be null");
        }
        this.appModel = appModel;
        this.overviewModel = overviewModel;
        this.eventModel = eventModel;
        this.consoleModel = consoleModel == null
                ? new ConsoleModel(appModel.getLoader()) : consoleModel;
        setLayout(new BorderLayout(8, 8));
        buildContent();
        applyTexts();
        refresh();
        applyTheme();
    }

    /**
     * Sets the recipient of detail-link requests.
     *
     * @param handler receives the requested destination, not {@code null}
     */
    public void setDetailHandler(Consumer<Detail> handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        detailHandler = handler;
    }

    /** Re-reads all visible strings from the current message bundle. */
    public void applyTexts() {
        heading.setText(messages().get("overview.heading"));
        hint.setText(messages().get("overview.readOnlyHint"));
        for (Card card : cards) {
            card.title.setText(messages().get(card.titleKey));
            card.button.setText(messages().get(card.buttonKey));
        }
        deviceCards.setMessages(messages());
        busStrip.setMessages(messages());
        render();
    }

    /** Refreshes the shared console snapshot and publishes all current views. */
    public void refresh() {
        consoleModel.refresh();
        render();
    }

    /** Reapplies the hardware palettes after a theme change. */
    void applyTheme() {
        if (monitor != null) {
            monitor.applyTheme(appModel.getTheme());
        }
        if (mainboard != null) {
            mainboard.applyTheme(appModel.getTheme());
        }
        if (deviceCards != null) {
            deviceCards.applyTheme(appModel.getTheme());
        }
        if (busStrip != null) {
            busStrip.applyTheme(appModel.getTheme());
        }
        styleCards();
    }

    private void styleCards() {
        RetroPalette palette = RetroPalette.forTheme(appModel.getTheme());
        // Keep the established Workbench text colour and its contrast on
        // the light-green solder mask; Phosphor uses the silkscreen ink.
        Color cardForeground = appModel.getTheme() == Theme.WORKBENCH
                ? getForeground() : palette.pcbSilk();
        for (Card card : cards) {
            card.panel.setOpaque(false);
            card.title.setForeground(cardForeground);
            if (card.content instanceof HardwarePanel diagram) {
                diagram.setBackground(appModel.getTheme() == Theme.PHOSPHOR
                        ? palette.background() : palette.panel());
                diagram.setForeground(palette.ink());
            }
            if (card.text != null) {
                card.text.setOpaque(false);
                card.text.setForeground(cardForeground);
                card.scroll.setOpaque(false);
                card.scroll.getViewport().setOpaque(false);
            }
        }
    }

    private Messages messages() {
        return appModel.getMessages();
    }

    private void buildContent() {
        JPanel header = new JPanel(new GridLayout(0, 1));
        header.add(heading);
        header.add(hint);
        add(header, BorderLayout.NORTH);

        cpuDiagram = new CpuHardwarePanel();
        cpuCard = new Card("overview.card.cpu",
                "overview.detail.cpu", Detail.CPU, cpuDiagram);
        memoryDiagram = new MemoryHardwarePanel();
        memoryCard = new Card("overview.card.memory",
                "overview.detail.memory", Detail.MEMORY, memoryDiagram);
        // Few process rows and no extra vertical weight for that row:
        // a long process list scrolls inside its card instead of
        // pushing the OS and device cards below the fold.
        processesCard = new Card("overview.card.processes",
                "overview.detail.processes", Detail.PROCESSES, 4);
        operatingSystemCard = new Card("overview.card.os",
                "overview.detail.os", Detail.OPERATING_SYSTEM, 5);
        devicesCard = new Card("overview.card.devices",
                "overview.detail.devices", Detail.DEVICES, 4);
        deviceCards = new DeviceCardPanel();
        deviceCards.setDetailHandler(detail -> detailHandler.accept(detail));
        devicesCard.addAccessory(deviceCards);
        wireDiagramDetail(cpuDiagram, Detail.CPU);
        wireDiagramDetail(memoryDiagram, Detail.MEMORY);
        busStrip = new BusStripPanel();

        mainboard = new MainboardPanel();
        mainboard.applyTheme(appModel.getTheme());
        mainboard.setDiagrams(cpuDiagram, memoryDiagram);
        mainboard.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        addCard(mainboard, cpuCard, 0, 0, 1, 1.0);
        addCard(mainboard, memoryCard, 1, 0, 1, 1.0);
        addCard(mainboard, processesCard, 0, 1, 2, 0.0);
        addCard(mainboard, operatingSystemCard, 0, 2, 1, 1.0);
        addCard(mainboard, devicesCard, 1, 2, 1, 1.0);
        GridBagConstraints busConstraints = new GridBagConstraints();
        busConstraints.gridx = 0;
        busConstraints.gridy = 3;
        busConstraints.gridwidth = 2;
        busConstraints.weightx = 1.0;
        busConstraints.weighty = 0.0;
        busConstraints.fill = GridBagConstraints.HORIZONTAL;
        busConstraints.insets = new Insets(5, 5, 5, 5);
        mainboard.add(busStrip, busConstraints);
        JScrollPane boardScroll = new JScrollPane(mainboard);
        boardScroll.setBorder(BorderFactory.createEmptyBorder());

        consoleOutput = new JTextArea(18, 42);
        consoleOutput.setEditable(false);
        consoleOutput.setLineWrap(true);
        consoleOutput.setWrapStyleWord(true);
        consoleOutput.setMargin(new Insets(8, 8, 8, 8));
        JScrollPane consoleScroll = new JScrollPane(consoleOutput);
        consoleScroll.setBorder(BorderFactory.createEmptyBorder());
        monitor = new CrtMonitorPanel(consoleScroll, true);
        monitor.applyTheme(appModel.getTheme());

        JSplitPane hardwareSplit = new HardwareSplitPane(monitor, boardScroll);
        hardwareSplit.setResizeWeight(0.5);
        hardwareSplit.setContinuousLayout(true);
        hardwareSplit.setBorder(BorderFactory.createEmptyBorder());
        add(hardwareSplit, BorderLayout.CENTER);
    }

    /** Sets the initial half-and-half split once the pane has a real width. */
    private static final class HardwareSplitPane extends JSplitPane {

        private static final long serialVersionUID = 1L;
        private boolean initialLayout = true;

        HardwareSplitPane(JComponent left, JComponent right) {
            super(HORIZONTAL_SPLIT, left, right);
        }

        @Override
        public void doLayout() {
            if (initialLayout && getWidth() > 0) {
                setDividerLocation(getWidth() / 2);
                initialLayout = false;
            }
            super.doLayout();
        }
    }

    private void wireDiagramDetail(JComponent diagram, Detail detail) {
        diagram.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                detailHandler.accept(detail);
            }
        });
    }

    private static void addCard(JPanel grid, Card card, int x, int y,
            int width, double weighty) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = x;
        constraints.gridy = y;
        constraints.gridwidth = width;
        constraints.weightx = 1.0;
        constraints.weighty = weighty;
        constraints.fill = GridBagConstraints.BOTH;
        constraints.insets = new Insets(5, 5, 5, 5);
        grid.add(card.panel, constraints);
    }

    private void render() {
        renderConsole();
        SystemOverviewModel.Snapshot snapshot = overviewModel.getSnapshot();
        renderCpu(snapshot);
        renderMemory(snapshot);
        renderProcesses(snapshot);
        renderOperatingSystem(snapshot);
        renderDevices(snapshot);
    }

    private void renderConsole() {
        String text = consoleModel.getText();
        if (!consoleOutput.getText().equals(text)) {
            consoleOutput.setText(text);
            consoleOutput.setCaretPosition(text.length());
        }
    }

    private void renderCpu(SystemOverviewModel.Snapshot snapshot) {
        cpuDiagram.setMessages(messages());
        cpuDiagram.setSnapshot(snapshot);
    }

    private void renderMemory(SystemOverviewModel.Snapshot snapshot) {
        memoryDiagram.setMessages(messages());
        memoryDiagram.setSnapshot(snapshot);
    }

    private void renderProcesses(SystemOverviewModel.Snapshot snapshot) {
        List<SystemOverviewModel.ProcessSnapshot> processes =
                snapshot.getProcesses();
        StringBuilder text = new StringBuilder(messages().get(
                "overview.processes.count", processes.size(),
                snapshot.getMaxProcesses()));
        if (processes.isEmpty()) {
            text.append('\n').append(messages().get("overview.processes.none"));
        } else {
            for (SystemOverviewModel.ProcessSnapshot process : processes) {
                text.append('\n').append(messages().get(
                        "overview.process.row", process.getPid(),
                        processState(process.getState()), hex(process.getEip()),
                        hex(process.getCr3())));
                if (process.getState() == ProcessState.BLOCKED) {
                    text.append('\n').append(messages().get(
                            "overview.process.sleep", process.getSleepTicks()));
                } else if (process.getState() == ProcessState.TERMINATED) {
                    text.append('\n').append(messages().get(
                            "overview.process.exit", process.getExitCode(),
                            process.getFaultVector()));
                }
            }
        }
        processesCard.text.setText(text.toString());
    }

    private void renderOperatingSystem(
            SystemOverviewModel.Snapshot snapshot) {
        String kernel = snapshot.getRunningPid() < 0
                ? messages().get("overview.os.kernel.idle")
                : messages().get("overview.os.kernel.running",
                        snapshot.getRunningPid());
        operatingSystemCard.text.setText(String.join("\n",
                kernel,
                messages().get("overview.os.scheduler",
                        scheduler(snapshot.getSchedulerName())),
                messages().get("overview.os.pageFault",
                        pageFaultHandler(snapshot.getPageFaultHandlerName())),
                messages().get("overview.os.pageFault.count",
                        snapshot.getPageFaultCount())));
    }

    private void renderDevices(SystemOverviewModel.Snapshot snapshot) {
        devicesCard.text.setText(String.join("\n",
                messages().get("overview.device.timer",
                        enabled(snapshot.isTimerEnabled()),
                        snapshot.getTimerReload()),
                messages().get("overview.device.console",
                        snapshot.getConsoleOutputCount()),
                messages().get("overview.device.swap",
                        snapshot.getSwapStatus())));
        deviceCards.setSnapshot(snapshot);
        busStrip.setSnapshot(BusStripModel.capture(snapshot, eventModel));
    }

    private String processState(ProcessState state) {
        return messages().get("memory.process.state."
                + state.name().toLowerCase(Locale.ROOT));
    }

    private String enabled(boolean value) {
        return messages().get(value
                ? "overview.enabled" : "overview.disabled");
    }

    private String scheduler(String technicalName) {
        if ("RoundRobinScheduler".equals(technicalName)) {
            return messages().get("overview.scheduler.roundRobin");
        }
        if ("GuestScheduler".equals(technicalName)) {
            return messages().get("overview.scheduler.guest");
        }
        return technicalName;
    }

    private String pageFaultHandler(String technicalName) {
        if (technicalName.isEmpty()) {
            return messages().get("overview.os.notConfigured");
        }
        if ("PageFaultHandler".equals(technicalName)) {
            return messages().get("overview.os.pageFault.java");
        }
        return technicalName;
    }

    private static String hex(int value) {
        return String.format(Locale.ROOT, "0x%08X", value);
    }

    /** One titled, read-only card with a detail-link button. */
    private final class Card {

        private final JPanel panel;
        /** Optional hardware illustration mounted on the card. */
        private final JComponent content;
        /** Card heading, styled together with the rest of the theme. */
        private final JLabel title;
        /** Text content, or {@code null} for a graphics card. */
        private final JTextArea text;
        /** Scroll pane around text content, or {@code null} for graphics. */
        private final JScrollPane scroll;
        private final JButton button;
        private final String titleKey;
        private final String buttonKey;

        private void addAccessory(JComponent accessory) {
            if (scroll == null) {
                throw new IllegalStateException(
                        "accessories require a text card");
            }
            JPanel contentPanel = new JPanel(new BorderLayout(4, 4));
            contentPanel.setOpaque(false);
            contentPanel.add(scroll, BorderLayout.CENTER);
            contentPanel.add(accessory, BorderLayout.SOUTH);
            panel.remove(scroll);
            panel.add(contentPanel, BorderLayout.CENTER);
        }

        private Card(String titleKey, String buttonKey, Detail detail,
                int rows) {
            this(titleKey, buttonKey, detail, null, rows);
        }

        private Card(String titleKey, String buttonKey, Detail detail,
                JComponent content) {
            this(titleKey, buttonKey, detail, content, 0);
        }

        private Card(String titleKey, String buttonKey, Detail detail,
                JComponent content, int rows) {
            this.titleKey = titleKey;
            this.buttonKey = buttonKey;
            this.content = content;
            panel = new JPanel(new BorderLayout(4, 4));
            panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
            title = new JLabel();
            panel.add(title, BorderLayout.NORTH);
            if (content == null) {
                text = new JTextArea(rows, 36);
                text.setEditable(false);
                text.setFocusable(false);
                text.setLineWrap(false);
                text.setFont(MONO);
                scroll = new JScrollPane(text);
                scroll.setBorder(BorderFactory.createEmptyBorder());
                panel.add(scroll, BorderLayout.CENTER);
            } else {
                text = null;
                scroll = null;
                panel.add(content, BorderLayout.CENTER);
            }
            button = new JButton();
            button.addActionListener(event -> detailHandler.accept(detail));
            panel.add(button, BorderLayout.SOUTH);
            cards.add(this);
        }
    }
}
