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
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;

import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.cpu.RegisterId;

/**
 * Read-only start page of GUI phase 1. The panel displays consistent
 * snapshots from {@link SystemOverviewModel}; it never changes the machine.
 * A 4:3 CRT monitor with the shared console output stands on the left, while
 * a PCB-style mainboard on the right contains the existing CPU, memory,
 * process, operating-system and device cards. Its buttons ask the containing
 * {@link MachineViews} to select an existing detail tab, while hardware
 * diagrams and device cards show their details in a one-second hover tooltip.
 * The central execution controls remain untouched. The separate console tab
 * remains available; removing it is a later UI decision.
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
        DEVICES,
        /** RAM hardware details. */
        RAM,
        /** TLB hardware details. */
        TLB,
        /** Timer device details. */
        TIMER,
        /** Console device details. */
        CONSOLE,
        /** Swap device details. */
        SWAP,
        /** Bus statistics details. */
        BUS
    }

    /** Application model supplying the current messages. */
    private final AppModel appModel;
    /** Headless model supplying the overview snapshots. */
    private final SystemOverviewModel overviewModel;
    /** Shared console model for the monitor and the existing console tab. */
    private final ConsoleModel consoleModel;
    /** Shared event model supplying data-bus statistics. */
    private final EventListModel eventModel;
    /** CRT monitor on the left of the start-page hardware layout. */
    private CrtMonitorPanel monitor;
    /** Green PCB mainboard on the right of the start-page layout. */
    private MainboardPanel mainboard;
    /** Scroll container for the mainboard, reset to its top initially. */
    private JScrollPane boardScroll;
    /** Whether the initial mainboard scroll position still needs to be set. */
    private boolean initialBoardScroll = true;
    /** Read-only console text displayed inside the monitor. */
    private JTextArea consoleOutput;
    /** Cards whose titles and buttons are retexted on language changes. */
    private final List<Card> cards = new ArrayList<>();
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
    /** Three live device cards inside the devices card. */
    private DeviceCardPanel deviceCards;
    /** Data-bus statistics strip below the mainboard cards. */
    private BusStripPanel busStrip;
    /** Delayed hover tooltips for the mainboard hardware objects. */
    private final List<HoverTooltipHandler<Detail>> hoverTooltips =
            new ArrayList<>();
    /** Recipient of detail-link requests from the existing card buttons. */
    private Consumer<Detail> detailHandler = detail -> { };
    /** Optional component-specific recipient; legacy fallback when absent. */
    private Consumer<Detail> componentDetailHandler;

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
     * @param eventModel shared event model, or {@code null} for zeroed bus data
     */
    SystemOverviewPanel(AppModel appModel, SystemOverviewModel overviewModel,
            ConsoleModel consoleModel, EventListModel eventModel) {
        if (appModel == null || overviewModel == null) {
            throw new IllegalArgumentException("models must not be null");
        }
        this.appModel = appModel;
        this.overviewModel = overviewModel;
        this.consoleModel = consoleModel == null
                ? new ConsoleModel(appModel.getLoader()) : consoleModel;
        this.eventModel = eventModel;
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

    /**
     * Sets an optional recipient for hardware-component clicks. When this is
     * not set, the legacy {@link #setDetailHandler(Consumer)} recipient is
     * used, preserving compatibility for existing embedders.
     *
     * @param handler receives component detail requests, not {@code null}
     */
    public void setComponentDetailHandler(Consumer<Detail> handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        componentDetailHandler = handler;
    }

    /** Re-reads all visible strings from the current message bundle. */
    public void applyTexts() {
        for (Card card : cards) {
            card.title.setText(messages().get(card.titleKey));
            card.button.setText(messages().get(card.buttonKey));
        }
        if (deviceCards != null) {
            deviceCards.setMessages(messages());
        }
        if (busStrip != null) {
            busStrip.setMessages(messages());
        }
        render();
    }

    /** Refreshes the shared console snapshot and publishes all current views. */
    public void refresh() {
        consoleModel.refresh();
        render();
    }

    /** Resets device baselines and hides stale tooltips after a session rebind. */
    void resetHardwareState() {
        cancelHoverTooltips();
        if (deviceCards != null) {
            deviceCards.reset();
        }
        installHoverTooltips();
    }

    @Override
    public void addNotify() {
        super.addNotify();
        installHoverTooltips();
    }

    @Override
    public void removeNotify() {
        deactivateHoverTooltips();
        if (deviceCards != null) {
            deviceCards.dispose();
        }
        super.removeNotify();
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
        refreshHoverTooltips();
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
        cpuDiagram = new CpuHardwarePanel();
        cpuCard = new Card("overview.card.cpu",
                "overview.detail.cpu", Detail.CPU, cpuDiagram);
        memoryDiagram = new MemoryHardwarePanel();
        memoryCard = new Card("overview.card.memory",
                "overview.detail.memory", Detail.MEMORY, memoryDiagram);
        wireComponentDetail(cpuDiagram, Detail.CPU);
        memoryDiagram.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                MemoryHardwarePanel.Region region =
                        memoryDiagram.regionAt(event.getPoint());
                if (region == MemoryHardwarePanel.Region.TLB) {
                    showComponentDetail(Detail.TLB);
                } else if (region == MemoryHardwarePanel.Region.RAM) {
                    showComponentDetail(Detail.RAM);
                } else {
                    showComponentDetail(Detail.MEMORY);
                }
            }
        });
        // Few process rows and no extra vertical weight for that row:
        // a long process list scrolls inside its card instead of
        // pushing the OS and device cards below the fold.
        processesCard = new Card("overview.card.processes",
                "overview.detail.processes", Detail.PROCESSES, 4);
        operatingSystemCard = new Card("overview.card.os",
                "overview.detail.os", Detail.OPERATING_SYSTEM, 5);
        deviceCards = new DeviceCardPanel();
        deviceCards.setDetailHandler(this::showDeviceDetail);
        devicesCard = new Card("overview.card.devices",
                "overview.detail.devices", Detail.DEVICES, 4);
        busStrip = new BusStripPanel();
        busStrip.setDetailHandler(() -> showComponentDetail(Detail.BUS));

        mainboard = new MainboardPanel();
        mainboard.applyTheme(appModel.getTheme());
        mainboard.setDiagrams(cpuDiagram, memoryDiagram);
        mainboard.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        addCard(mainboard, cpuCard, 0, 0, 1, 1.0);
        addCard(mainboard, memoryCard, 1, 0, 1, 1.0);
        addCard(mainboard, processesCard, 0, 1, 2, 0.0);
        addCard(mainboard, operatingSystemCard, 0, 2, 1, 1.0);
        addCard(mainboard, devicesCard, 1, 2, 1, 1.0);
        GridBagConstraints deviceConstraints = new GridBagConstraints();
        deviceConstraints.gridx = 0;
        deviceConstraints.gridy = 3;
        deviceConstraints.gridwidth = 2;
        deviceConstraints.weightx = 1.0;
        deviceConstraints.weighty = 0.0;
        deviceConstraints.fill = GridBagConstraints.BOTH;
        deviceConstraints.insets = new Insets(5, 5, 5, 5);
        mainboard.add(deviceCards, deviceConstraints);
        GridBagConstraints busConstraints = new GridBagConstraints();
        busConstraints.gridx = 0;
        busConstraints.gridy = 4;
        busConstraints.gridwidth = 2;
        busConstraints.weightx = 1.0;
        busConstraints.weighty = 0.0;
        busConstraints.fill = GridBagConstraints.HORIZONTAL;
        busConstraints.insets = new Insets(5, 5, 5, 5);
        mainboard.add(busStrip, busConstraints);
        installHoverTooltips();
        boardScroll = new JScrollPane(mainboard);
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

    @Override
    public void doLayout() {
        super.doLayout();
        if (initialBoardScroll && boardScroll != null
                && boardScroll.getViewport().getExtentSize().height > 0) {
            boardScroll.getViewport().setViewPosition(new Point(0, 0));
            initialBoardScroll = false;
        }
    }

    /**
     * Gives the mainboard enough initial width for two columns before
     * shrinking the monitor. Once both sides have comfortable space, the
     * split starts half-and-half and remains manually adjustable.
     */
    private static final class HardwareSplitPane extends JSplitPane {

        private static final long serialVersionUID = 1L;
        private static final int MAINBOARD_WIDTH = 780;
        private static final int MIN_MONITOR_WIDTH = 240;

        private boolean initialLayout = true;

        HardwareSplitPane(JComponent left, JComponent right) {
            super(HORIZONTAL_SPLIT, left, right);
        }

        @Override
        public void doLayout() {
            if (initialLayout && getWidth() > 0) {
                setDividerLocation(dividerForWidth(getWidth()));
                initialLayout = false;
            }
            super.doLayout();
        }

        private int dividerForWidth(int width) {
            int monitor = Math.min(width / 2,
                    width - getDividerSize() - MAINBOARD_WIDTH);
            return Math.max(MIN_MONITOR_WIDTH, monitor);
        }
    }

    /** Installs or reactivates the delayed tooltips for all hardware objects. */
    private void installHoverTooltips() {
        if (hoverTooltips.isEmpty()) {
            addHoverTooltip(cpuDiagram, point -> Detail.CPU);
            addHoverTooltip(memoryDiagram, this::memoryDetailAt);
            for (DeviceCardPanel.DeviceKind kind
                    : DeviceCardPanel.DeviceKind.values()) {
                addHoverTooltip(deviceCards.getCardPanel(kind),
                        point -> deviceDetail(kind));
            }
            addHoverTooltip(busStrip, point -> Detail.BUS);
        }
        for (HoverTooltipHandler<Detail> handler : hoverTooltips) {
            handler.install();
        }
    }

    private void addHoverTooltip(JComponent root,
            Function<Point, Detail> targetProvider) {
        hoverTooltips.add(new HoverTooltipHandler<>(root, targetProvider,
                this::tooltipText));
    }

    Detail memoryDetailAt(Point point) {
        return switch (memoryDiagram.regionAt(point)) {
            case RAM -> Detail.RAM;
            case TLB -> Detail.TLB;
            case NONE -> Detail.MEMORY;
        };
    }

    private static Detail deviceDetail(DeviceCardPanel.DeviceKind kind) {
        return switch (kind) {
            case TIMER -> Detail.TIMER;
            case CONSOLE -> Detail.CONSOLE;
            case SWAP -> Detail.SWAP;
            default -> Detail.DEVICES;
        };
    }

    private void cancelHoverTooltips() {
        for (HoverTooltipHandler<Detail> handler : hoverTooltips) {
            handler.cancel();
        }
    }

    private void deactivateHoverTooltips() {
        for (HoverTooltipHandler<Detail> handler : hoverTooltips) {
            handler.deactivate();
        }
    }

    private void refreshHoverTooltips() {
        for (HoverTooltipHandler<Detail> handler : hoverTooltips) {
            handler.refresh();
        }
    }

    private void wireComponentDetail(JComponent diagram, Detail detail) {
        diagram.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                showComponentDetail(detail);
            }
        });
    }

    private void showDeviceDetail(DeviceCardPanel.DeviceKind kind) {
        switch (kind) {
            case TIMER -> showComponentDetail(Detail.TIMER);
            case CONSOLE -> showComponentDetail(Detail.CONSOLE);
            case SWAP -> showComponentDetail(Detail.SWAP);
            default -> showComponentDetail(Detail.DEVICES);
        }
    }

    private void showComponentDetail(Detail detail) {
        cancelHoverTooltips();
        if (componentDetailHandler != null) {
            componentDetailHandler.accept(detail);
        } else {
            detailHandler.accept(detail);
        }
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
        refreshHoverTooltips();
    }

    private void renderConsole() {
        String text = consoleModel.getText();
        if (!consoleOutput.getText().equals(text)) {
            consoleOutput.setText(text);
            consoleOutput.setCaretPosition(text.length());
        }
    }

    private static void setTextIfChanged(JTextArea textArea, String text) {
        if (!text.equals(textArea.getText())) {
            textArea.setText(text);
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
        setTextIfChanged(processesCard.text, text.toString());
    }

    private void renderOperatingSystem(
            SystemOverviewModel.Snapshot snapshot) {
        String kernel = snapshot.getRunningPid() < 0
                ? messages().get("overview.os.kernel.idle")
                : messages().get("overview.os.kernel.running",
                        snapshot.getRunningPid());
        setTextIfChanged(operatingSystemCard.text, String.join("\n",
                kernel,
                messages().get("overview.os.scheduler",
                        scheduler(snapshot.getSchedulerName())),
                messages().get("overview.os.pageFault",
                        pageFaultHandler(snapshot.getPageFaultHandlerName())),
                messages().get("overview.os.pageFault.count",
                        snapshot.getPageFaultCount())));
    }

    private void renderDevices(SystemOverviewModel.Snapshot snapshot) {
        setTextIfChanged(devicesCard.text, String.join("\n",
                messages().get("overview.device.timer",
                        enabled(snapshot.isTimerEnabled()),
                        snapshot.getTimerReload()),
                messages().get("overview.device.console",
                        snapshot.getConsoleOutputCount()),
                messages().get("overview.device.swap",
                        snapshot.getSwapStatus())));
        deviceCards.setMessages(messages());
        deviceCards.setSnapshot(snapshot, eventModel);
        busStrip.setMessages(messages());
        busStrip.setSnapshot(BusStripModel.capture(snapshot, eventModel));
    }

    /** Builds the plain-text details used by a hardware hover tooltip. */
    private String detailText(Detail detail,
            SystemOverviewModel.Snapshot snapshot) {
        StringBuilder text = new StringBuilder(detailTitle(detail));
        text.append('\n');
        switch (detail) {
            case CPU -> appendCpuDetails(text, snapshot);
            case MEMORY, RAM -> appendMemoryDetails(text, snapshot);
            case TLB -> appendTlbDetails(text, snapshot);
            case TIMER, CONSOLE, SWAP ->
                appendDeviceDetails(text, snapshot, detail);
            case DEVICES -> appendDeviceSummary(text, snapshot);
            case BUS -> appendBusDetails(text, snapshot);
            default -> text.append(messages().get("overview.detail.select"));
        }
        return text.toString();
    }

    String tooltipText(Detail detail) {
        return toHtml(detailText(detail, overviewModel.getSnapshot()));
    }

    private static String toHtml(String text) {
        StringBuilder html = new StringBuilder("<html>");
        for (String line : text.split("\n", -1)) {
            html.append(escapeHtml(line)).append("<br>");
        }
        return html.append("</html>").toString();
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private String detailTitle(Detail detail) {
        return switch (detail) {
            case CPU -> messages().get("overview.detail.cpu");
            case MEMORY -> messages().get("overview.detail.memory");
            case RAM -> messages().get("overview.detail.ram");
            case TLB -> messages().get("overview.detail.tlb");
            case TIMER -> messages().get("overview.device.timer.title");
            case CONSOLE -> messages().get("overview.device.console.title");
            case SWAP -> messages().get("overview.device.swap.title");
            case DEVICES -> messages().get("overview.detail.devices");
            case BUS -> messages().get("overview.hardware.bus.title");
            default -> messages().get("overview.detail.select");
        };
    }

    private void appendCpuDetails(StringBuilder text,
            SystemOverviewModel.Snapshot snapshot) {
        text.append(messages().get("overview.cpu.state",
                        cpuState(snapshot.getCpuState())))
                .append('\n')
                .append(messages().get("overview.cpu.time",
                        snapshot.getLogicalTime()))
                .append('\n')
                .append(messages().get("overview.cpu.cpl",
                        snapshot.getCpl()));
        for (RegisterId id : RegisterId.values()) {
            text.append('\n').append(messages().get(
                    "overview.detail.register",
                    id.name().toLowerCase(Locale.ROOT),
                    hex(snapshot.getRegister(id))));
        }
    }

    private String cpuState(pub.source.sysomat.machine.cpu.CpuState state) {
        return messages().get("overview.state."
                + state.name().toLowerCase(Locale.ROOT));
    }

    private void appendMemoryDetails(StringBuilder text,
            SystemOverviewModel.Snapshot snapshot) {
        text.append(messages().get("overview.memory.ram",
                        snapshot.getRamSize(),
                        snapshot.getRamSize() / (1024 * 1024)))
                .append('\n')
                .append(messages().get("overview.memory.ramUsage",
                        snapshot.getRamFreeFrames(),
                        snapshot.getRamUsedFrames()));
        if (snapshot.getRamPartialBytes() > 0) {
            text.append('\n').append(messages().get(
                    "overview.memory.ramPartial", snapshot.getRamPartialBytes()));
        }
        for (SystemOverviewModel.RamModuleSnapshot module
                : snapshot.getRamModules()) {
            text.append('\n').append(messages().get(
                    "overview.hardware.memory.dimm", module.getIndex()))
                    .append(" · ")
                    .append(messages().get(
                            "overview.hardware.memory.moduleUsage",
                            module.getUsedFrames(), module.getFreeFrames()))
                    .append(" · ")
                    .append(messages().get("overview.memory.ram",
                            module.getCapacity(),
                            module.getCapacity() / (1024 * 1024)));
        }
        text.append('\n').append(snapshot.getFramePoolCapacity() == 0
                ? messages().get("overview.memory.pool.unavailable")
                : messages().get("overview.memory.pool",
                        snapshot.getFramePoolFree(),
                        snapshot.getFramePoolCapacity()))
                .append('\n')
                .append(messages().get("overview.memory.swap",
                        snapshot.getSwapSlots()));
    }

    private void appendTlbDetails(StringBuilder text,
            SystemOverviewModel.Snapshot snapshot) {
        text.append(messages().get("overview.memory.tlb",
                        snapshot.getTlbCapacity(), snapshot.getTlbHits(),
                        snapshot.getTlbMisses()))
                .append('\n')
                .append(messages().get("overview.detail.tlb.meta",
                        hex(snapshot.getTlbCr3()), snapshot.getTlbNextInsert(),
                        snapshot.getTlbFlushCount(),
                        snapshot.getTlbEvictionCount()));
        for (SystemOverviewModel.TlbEntrySnapshot entry
                : snapshot.getTlbEntries()) {
            text.append('\n').append(messages().get(
                    "overview.detail.tlb.entry", entry.getSlot(),
                    entry.isValid() ? messages().get("overview.valid")
                            : messages().get("overview.invalid"),
                    entry.isValid() ? hex(entry.getVirtualPage()) : "-",
                    entry.isValid() ? hex(entry.getFrame()) : "-"));
        }
    }

    private void appendDeviceDetails(StringBuilder text,
            SystemOverviewModel.Snapshot snapshot, Detail detail) {
        DeviceCardPanel.DeviceKind kind = switch (detail) {
            case TIMER -> DeviceCardPanel.DeviceKind.TIMER;
            case CONSOLE -> DeviceCardPanel.DeviceKind.CONSOLE;
            case SWAP -> DeviceCardPanel.DeviceKind.SWAP;
            default -> throw new IllegalArgumentException(
                    "not a device detail: " + detail);
        };
        text.append(messages().get("overview.device.address",
                        String.format(Locale.ROOT, "0x%02X", kind.port()),
                        String.format(Locale.ROOT, "0x%08X", kind.mmio())))
                .append('\n');
        switch (kind) {
            case TIMER -> text.append(messages().get(
                    "overview.device.timer.detail",
                    enabled(snapshot.isTimerEnabled()),
                    snapshot.getTimerReload(), snapshot.getTimerCounter()));
            case CONSOLE -> text.append(messages().get(
                    "overview.device.console.detail",
                    snapshot.getConsoleOutputCount(),
                    snapshot.getConsoleStatus()));
            case SWAP -> text.append(messages().get(
                    "overview.device.swap.detail", snapshot.getSwapStatus(),
                    snapshot.getSwapSlot(), hex(snapshot.getSwapFrame()),
                    snapshot.getSwapSlots()));
            default -> throw new IllegalStateException(
                    "unknown device kind: " + kind);
        }
    }

    private void appendDeviceSummary(StringBuilder text,
            SystemOverviewModel.Snapshot snapshot) {
        text.append(messages().get("overview.device.timer",
                        enabled(snapshot.isTimerEnabled()),
                        snapshot.getTimerReload()))
                .append('\n')
                .append(messages().get("overview.device.console",
                        snapshot.getConsoleOutputCount()))
                .append('\n')
                .append(messages().get("overview.device.swap",
                        snapshot.getSwapStatus()));
    }

    private void appendBusDetails(StringBuilder text,
            SystemOverviewModel.Snapshot snapshot) {
        BusStripModel.Snapshot bus = BusStripModel.capture(snapshot, eventModel);
        text.append(messages().get("overview.hardware.bus.accesses",
                        bus.getDataAccesses()))
                .append('\n')
                .append(messages().get("overview.hardware.bus.tlbHitRate",
                        messages().formatDecimal(bus.getTlbHitRate() * 100.0, 1)))
                .append('\n')
                .append(messages().get("overview.hardware.bus.lastAccess",
                        bus.getLastAccess().isEmpty()
                                ? messages().get(
                                        "overview.hardware.bus.noAccess")
                                : bus.getLastAccess()));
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
        return appModel.getSchedulerDescription(technicalName);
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
            button.addActionListener(event -> {
                cancelHoverTooltips();
                detailHandler.accept(detail);
            });
            panel.add(button, BorderLayout.SOUTH);
            cards.add(this);
        }
    }
}
