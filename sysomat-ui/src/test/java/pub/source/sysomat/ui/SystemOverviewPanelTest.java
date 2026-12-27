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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;

/** Swing wiring tests for the read-only system overview. */
class SystemOverviewPanelTest {

    private static SystemOverviewPanel germanPanel(AppModel model) {
        return new SystemOverviewPanel(model,
                new SystemOverviewModel(model.getLoader()));
    }

    @Test
    @DisplayName("the overview is read-only and follows the selected language")
    void rendersReadOnlyTextsInBothLanguages() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);

        assertTrue(labels(panel).stream().noneMatch(label ->
                "Systemübersicht".equals(label.getText())));
        assertTrue(labels(panel).stream().noneMatch(label ->
                label.getText().startsWith("Nur lesen")));
        assertTrue(textAreas(panel).stream().allMatch(text ->
                !text.isEditable()));
        assertTrue(allText(panel).contains("Prozesse"));

        model.setLocale(Locale.ENGLISH);
        panel.applyTexts();

        assertTrue(labels(panel).stream().noneMatch(label ->
                "System overview".equals(label.getText())));
        assertTrue(labels(panel).stream().noneMatch(label ->
                label.getText().startsWith("Read-only")));
        assertTrue(allText(panel).contains("Processes"));
        assertFalse(allText(panel).contains("Prozesse:"));
    }

    @Test
    @DisplayName("each detail button requests its documented destination")
    void detailButtonsRequestDestinations() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);
        List<SystemOverviewPanel.Detail> requested = new ArrayList<>();
        panel.setDetailHandler(requested::add);

        button(panel, "CPU-Details").doClick();
        button(panel, "Speicher-Details").doClick();
        button(panel, "Prozess-Details").doClick();
        button(panel, "Seitenfehler-Details").doClick();
        button(panel, "Geräte-Hexdump").doClick();

        assertEquals(List.of(
                SystemOverviewPanel.Detail.CPU,
                SystemOverviewPanel.Detail.MEMORY,
                SystemOverviewPanel.Detail.PROCESSES,
                SystemOverviewPanel.Detail.OPERATING_SYSTEM,
                SystemOverviewPanel.Detail.DEVICES), requested);
    }

    @Test
    @DisplayName("CPU and memory diagrams retain the legacy detail callback")
    void hardwareDiagramsRequestDetailDestinations() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);
        List<SystemOverviewPanel.Detail> requested = new ArrayList<>();
        panel.setDetailHandler(requested::add);

        for (HardwarePanel diagram : SwingTestSupport.find(panel,
                HardwarePanel.class)) {
            MouseEvent event = new MouseEvent(diagram,
                    MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0, 1, false);
            for (MouseListener listener : diagram.getMouseListeners()) {
                listener.mouseClicked(event);
            }
        }

        assertEquals(List.of(SystemOverviewPanel.Detail.CPU,
                SystemOverviewPanel.Detail.MEMORY), requested);
    }

    @Test
    @DisplayName("CPU and memory diagrams provide tooltips without an info area")
    void hardwareDiagramsProvideTooltipDetails() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);

        assertTrue(SwingTestSupport.find(panel, JTextArea.class).stream()
                .noneMatch(text -> "overview.detailArea".equals(text.getName())));
        String cpu = panel.tooltipText(SystemOverviewPanel.Detail.CPU);
        String memory = panel.tooltipText(SystemOverviewPanel.Detail.MEMORY);
        assertTrue(cpu.startsWith("<html>"));
        assertTrue(cpu.contains("CPU-Details"));
        assertTrue(cpu.contains("eax"));
        assertTrue(memory.contains("Speicher-Details"));
    }

    @Test
    @DisplayName("RAM, TLB, devices and bus provide specific tooltip details")
    void hardwareRegionsAndDevicesProvideTooltipDetails() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);
        MemoryHardwarePanel memory = SwingTestSupport.find(panel,
                MemoryHardwarePanel.class).get(0);
        memory.setSize(420, 360);

        assertEquals(SystemOverviewPanel.Detail.RAM,
                panel.memoryDetailAt(center(memory.ramBounds())));
        assertEquals(SystemOverviewPanel.Detail.TLB,
                panel.memoryDetailAt(center(memory.tlbBounds())));
        assertTrue(panel.tooltipText(SystemOverviewPanel.Detail.RAM)
                .contains("RAM-Details"));
        assertTrue(panel.tooltipText(SystemOverviewPanel.Detail.TLB)
                .contains("TLB-Details"));
        assertTrue(panel.tooltipText(SystemOverviewPanel.Detail.TIMER)
                .contains("Reload"));
        assertTrue(panel.tooltipText(SystemOverviewPanel.Detail.BUS)
                .contains("Datenbus-Zugriffe"));

        DeviceCardPanel devices = SwingTestSupport.find(panel,
                DeviceCardPanel.class).get(0);
        assertTrue(devices.getCardPanel(DeviceCardPanel.DeviceKind.TIMER)
                .getMouseMotionListeners().length > 0);
        BusStripPanel bus = SwingTestSupport.find(panel,
                BusStripPanel.class).get(0);
        JLabel busLabel = SwingTestSupport.find(bus, JLabel.class).stream()
                .filter(label -> "bus.accesses".equals(label.getName()))
                .findFirst().orElseThrow();
        assertTrue(busLabel.getMouseMotionListeners().length > 0,
                "hover handling must also cover child labels");
    }

    @Test
    @DisplayName("both colour themes leave the overview usable")
    void supportsBothThemes() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);

        for (Theme theme : Theme.values()) {
            model.setTheme(theme);
            panel.applyTheme();
            panel.refresh();
            assertTrue(allText(panel).contains("PID 1"));
            for (HardwarePanel diagram : SwingTestSupport.find(panel,
                    HardwarePanel.class)) {
                assertPaints(diagram);
            }
        }
    }

    @Test
    @DisplayName("CPU and memory hardware diagrams paint without a display")
    void hardwareDiagramsPaintWithoutDisplay() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);
        List<HardwarePanel> diagrams = SwingTestSupport.find(panel,
                HardwarePanel.class);

        assertEquals(2, diagrams.size());
        for (HardwarePanel diagram : diagrams) {
            assertPaints(diagram);
        }
    }

    @Test
    @DisplayName("an installed guest scheduler is shown by its document name")
    void installedSchedulerUsesDocumentName() throws Exception {
        String source = "__kernel int sched_pick(int current, int* ready, int n) {\n"
                + "    return current;\n}\n";
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        Program module = SchedulerModuleInstaller.buildModule(
                ProgramEditorModel.Language.SYSC, source,
                model.getMessages());
        SchedulerModuleInstaller.install(model.getLoader(), module);
        SystemOverviewPanel panel = germanPanel(model);
        assertTrue(allText(panel).contains("Scheduler: GuestScheduler"),
                "a guest without a module record keeps the technical fallback");

        model.moduleInstalled(new ModuleSession.Entry(
                ProjectModel.Kind.SCHEDULER, "09-round-robin-scheduler",
                ProgramEditorModel.Language.SYSC, source,
                module.getSymbols().get(SchedulerModuleInstaller.PICK_FUNCTION),
                Set.of()));
        panel.refresh();

        assertTrue(allText(panel).contains(
                "Scheduler: 09-round-robin-scheduler"));
        assertFalse(allText(panel).contains("Scheduler: SysC Upcall"));
    }

    @Test
    @DisplayName("an unchanged refresh leaves overview documents untouched")
    void unchangedRefreshDoesNotRewriteOverviewDocuments() {
        Loader loader = TestMachines.sampleLoader();
        AppModel model = new AppModel(Locale.ENGLISH, Theme.WORKBENCH, loader);
        SystemOverviewModel overviewModel = new SystemOverviewModel(loader);
        SystemOverviewPanel panel = new SystemOverviewPanel(model, overviewModel);
        AtomicInteger documentChanges = new AtomicInteger();
        DocumentListener listener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                documentChanges.incrementAndGet();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                documentChanges.incrementAndGet();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                documentChanges.incrementAndGet();
            }
        };
        for (JTextArea textArea : textAreas(panel)) {
            textArea.getDocument().addDocumentListener(listener);
        }

        panel.refresh();
        assertEquals(0, documentChanges.get(),
                "an identical snapshot must not replace text documents");

        loader.getTimer().setReload(loader.getTimer().getReload() + 1);
        overviewModel.refresh();
        panel.refresh();
        assertTrue(documentChanges.get() > 0,
                "a real machine change must still update the overview");
    }

    @Test
    @DisplayName("the process card takes no extra vertical weight so OS and devices stay visible")
    void processCardHasNoExtraVerticalWeight() {
        AppModel model = new AppModel(Locale.GERMAN, Theme.WORKBENCH,
                TestMachines.sampleLoader());
        SystemOverviewPanel panel = germanPanel(model);

        assertEquals(0.0, weighty(button(panel, "Prozess-Details")),
                "the process row gets no extra vertical weight");
        assertTrue(weighty(button(panel, "Seitenfehler-Details")) > 0.0,
                "the OS card keeps vertical weight");
        assertTrue(weighty(button(panel, "Geräte-Hexdump")) > 0.0,
                "the devices card keeps vertical weight");
        assertTrue(weighty(button(panel, "CPU-Details")) > 0.0,
                "the CPU card keeps vertical weight");

        JTextArea processText = SwingTestSupport.find(
                button(panel, "Prozess-Details").getParent(),
                JTextArea.class).get(0);
        assertTrue(processText.getRows() <= 4,
                "the process card shows few rows and scrolls instead");
    }

    private static double weighty(JButton cardButton) {
        Container card = cardButton.getParent();
        Container grid = card.getParent();
        GridBagLayout layout = (GridBagLayout) grid.getLayout();
        return layout.getConstraints(card).weighty;
    }

    private static void assertPaints(HardwarePanel diagram) {
        diagram.setSize(420, 290);
        BufferedImage image = new BufferedImage(420, 290,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            diagram.paint(graphics);
        } finally {
            graphics.dispose();
        }
        int background = diagram.getBackground().getRGB();
        int differentPixels = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) != background) {
                    differentPixels++;
                }
            }
        }
        assertTrue(differentPixels > 100,
                "the hardware illustration must contain visible drawing");
    }

    private static Point center(java.awt.Rectangle bounds) {
        return new Point(bounds.x + bounds.width / 2,
                bounds.y + bounds.height / 2);
    }

    private static List<JLabel> labels(Container root) {
        return SwingTestSupport.find(root, JLabel.class);
    }

    private static List<JTextArea> textAreas(Container root) {
        return SwingTestSupport.find(root, JTextArea.class);
    }

    private static String allText(Container root) {
        StringBuilder result = new StringBuilder();
        for (JTextArea text : textAreas(root)) {
            result.append(text.getText()).append('\n');
        }
        return result.toString();
    }

    private static JButton button(Container root, String text) {
        return SwingTestSupport.find(root, JButton.class).stream()
                .filter(candidate -> text.equals(candidate.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing button: " + text));
    }
}
