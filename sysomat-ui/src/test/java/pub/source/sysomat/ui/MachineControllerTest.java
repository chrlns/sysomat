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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.devices.KeyboardEvent;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Concurrency and execution tests for {@link MachineController}. */
class MachineControllerTest {

    @Test
    @DisplayName("single steps execute on the machine executor")
    void stepUsesMachineExecutor() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        List<String> eventThreads = new CopyOnWriteArrayList<>();
        loader.getCpu().addCpuListener(event ->
                eventThreads.add(Thread.currentThread().getName()));
        try (MachineController controller = new MachineController(loader)) {
            controller.step();
            controller.awaitIdle();

            assertEquals(Loader.TEXT_VA + 16,
                    loader.getRegisters().getEip());
            assertEquals(1, loader.getCpu().getLogicalTime());
            assertFalse(eventThreads.isEmpty());
            for (String thread : eventThreads) {
                assertEquals("sysomat-machine", thread);
                assertNotEquals(Thread.currentThread().getName(), thread);
            }
        }
    }

    @Test
    @DisplayName("micro-step moves only the event selection")
    void microStepDoesNotExecute() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.step();
            controller.awaitIdle();
            long logicalTime = loader.getCpu().getLogicalTime();
            List<EventListModel.Record> instructionEvents =
                    controller.getEventModel().recordsSince(0);
            assertTrue(instructionEvents.size() >= 2,
                    "mov eax, 10 writes eax and eip");
            assertTrue(controller.canMicroStep());

            controller.microStep();
            controller.awaitIdle();

            assertEquals(logicalTime, loader.getCpu().getLogicalTime());
            assertEquals(0, controller.getMicroStepIndex());
            assertEquals(instructionEvents.get(0).getSequence(),
                    controller.getEventModel().getSelectedSequence());

            controller.microStep();
            controller.awaitIdle();
            assertEquals(logicalTime, loader.getCpu().getLogicalTime());
            assertEquals(1, controller.getMicroStepIndex());
            assertEquals(instructionEvents.get(1).getSequence(),
                    controller.getEventModel().getSelectedSequence());
            assertFalse(controller.canMicroStep());
        }
    }

    @Test
    @DisplayName("run stops before a breakpoint instruction")
    void breakpointStopsRun() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            controller.toggleBreakpoint(Loader.TEXT_VA + 16);
            controller.awaitIdle();

            controller.run();
            awaitCondition(() -> !controller.isRunning()
                    && controller.getStopReason()
                            == MachineController.StopReason.BREAKPOINT,
                    "breakpoint stop");

            assertEquals(Loader.TEXT_VA + 16,
                    loader.getRegisters().getEip(),
                    "the breakpoint instruction has not executed");
            assertEquals(1, loader.getCpu().getLogicalTime());
            assertTrue(controller.isBreakpoint(Loader.TEXT_VA + 16));
            assertTrue(controller.getEventModel().getVisibleRecords().stream()
                    .anyMatch(record -> record.getKind()
                            == EventLog.Entry.Kind.EXTERNAL
                            && record.getText().contains("breakpoint")),
                    "the breakpoint hit joins the event protocol");
        }
    }

    @Test
    @DisplayName("run resumes past the breakpoint that stopped it")
    void runResumesPastBreakpoint() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            controller.toggleBreakpoint(Loader.TEXT_VA);
            controller.awaitIdle();
            controller.run();
            awaitCondition(() -> controller.getStopReason()
                    == MachineController.StopReason.BREAKPOINT,
                    "initial breakpoint");
            assertEquals(0, loader.getCpu().getLogicalTime(),
                    "a fresh run stops at an entry breakpoint");

            controller.run();
            awaitCondition(() -> loader.getCpu().getLogicalTime() >= 1,
                    "resume past breakpoint");
            controller.pauseAndWait();
            assertTrue(loader.getCpu().getLogicalTime() >= 1,
                    "resume executed the breakpoint instruction once");
        }
    }

    @Test
    @DisplayName("manual step advances an idle cycle while waiting")
    void stepAdvancesWaitingMachine() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        loader.getCpu().waitForInterrupt();
        try (MachineController controller = new MachineController(loader)) {
            controller.step();
            controller.awaitIdle();
            assertEquals(1, loader.getCpu().getLogicalTime());
        }
    }

    @Test
    @DisplayName("pause prevents any further logical ticks")
    void pauseStopsLogicalTime() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            controller.run();
            awaitCondition(() -> loader.getCpu().getLogicalTime() >= 5,
                    "run progress");

            controller.pauseAndWait();
            long pausedAt = loader.getCpu().getLogicalTime();
            Thread.sleep(100);

            assertEquals(pausedAt, loader.getCpu().getLogicalTime());
            assertFalse(controller.isRunning());
            assertEquals(MachineController.StopReason.PAUSED,
                    controller.getStopReason());
        }
    }

    @Test
    @DisplayName("the Swing EDT stays usable while the machine runs")
    void edtStaysResponsiveDuringRun() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            controller.run();
            awaitCondition(() -> loader.getCpu().getLogicalTime() > 0,
                    "run progress");
            try {
                long started = System.nanoTime();
                for (int i = 0; i < 8; i++) {
                    SwingUtilities.invokeAndWait(() -> controller.read(() -> {
                        loader.getRegisters().getEax();
                        new JLabel("still responsive");
                    }));
                }
                long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
                assertTrue(elapsedMillis < 20_000,
                        "EDT blocked for " + elapsedMillis + " ms");
                assertNull(controller.getLastError());
            } finally {
                controller.pauseAndWait();
            }
        }
    }

    @Test
    @DisplayName("rebinding clears events and breakpoints")
    void rebindingClearsSessionState() throws Exception {
        Loader first = TestMachines.sampleLoader();
        Loader second = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(first)) {
            controller.toggleBreakpoint(Loader.TEXT_VA);
            controller.step();
            controller.awaitIdle();
            assertTrue(controller.getEventModel().size() > 0);

            controller.setLoader(second);

            assertEquals(0, controller.getEventModel().size());
            assertTrue(controller.getBreakpoints().isEmpty());
            controller.step();
            controller.awaitIdle();
            assertEquals(Loader.TEXT_VA + 16,
                    second.getRegisters().getEip());
            assertEquals(Loader.TEXT_VA + 16,
                    first.getRegisters().getEip(),
                    "the old machine keeps its pre-rebind state");
            assertEquals(1, first.getCpu().getLogicalTime(),
                    "the old machine is not touched");
        }
    }

    @Test
    @DisplayName("view memory reads do not pollute the event list")
    void viewReadsDoNotPolluteEvents() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.step();
            controller.awaitIdle();
            int eventCount = controller.getEventModel().size();

            controller.read(() -> new MemoryReader(loader)
                    .readWord(Loader.TEXT_VA));
            controller.awaitIdle();

            assertEquals(eventCount, controller.getEventModel().size(),
                    "observation reads are not machine CPU events");
        }
    }

    @Test
    @DisplayName("the sample keeps producing visible events during run")
    void sampleRunKeepsProducingEvents() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            controller.run();
            awaitCondition(() -> controller.getEventModel().size() >= 20,
                    "ongoing sample events");
            controller.pauseAndWait();
            assertTrue(loader.getCpu().getLogicalTime() > 6,
                    "the sample loops instead of stopping at a self-jump");
        }
    }

    @Test
    @DisplayName("run keeps an explicitly selected event")
    void runKeepsSelectedEvent() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.step();
            controller.awaitIdle();
            long selected = controller.getEventModel().getLastSequence();
            controller.getEventModel().select(selected);
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);

            controller.run();
            awaitCondition(() -> controller.getEventModel().getLastSequence()
                    > selected, "new events during run");
            controller.pauseAndWait();

            assertEquals(selected,
                    controller.getEventModel().getSelectedSequence(),
                    "Run must not discard the user's event selection");
        }
    }

    @Test
    @DisplayName("run stops when the last process exits")
    void runStopsAtTerminalState() throws Exception {
        Loader loader = TestMachines.loader("section .text\n"
                + "start:\n"
                + "    mov eax, 1\n"
                + "    mov ebx, 7\n"
                + "    int 0x80\n");
        Process process = loader.getKernel().getRunning();
        try (MachineController controller = new MachineController(loader)) {
            controller.setInstructionsPerSecond(
                    MachineController.MAX_INSTRUCTIONS_PER_SECOND);
            controller.run();

            awaitCondition(() -> !controller.isRunning()
                    && controller.getStopReason()
                            == MachineController.StopReason.STOPPED,
                    "terminal stop");
            assertEquals(CpuState.STOPPED, loader.getCpu().getState());
            assertEquals(7, process.getExitCode());
        }
    }

    @Test
    @DisplayName("external memory-lab edits are locked and logged")
    void externalMemoryLabEditIsLockedAndLogged() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            long flushes = loader.getMmu().getTlb().getFlushCount();
            controller.mutate("TLB flush", machine ->
                    machine.getMmu().getTlb().flush());
            controller.awaitIdle();

            assertEquals(flushes + 1, loader.getMmu().getTlb().getFlushCount());
            assertTrue(controller.getEventModel().getVisibleRecords().stream()
                    .anyMatch(record -> record.getKind()
                            == EventLog.Entry.Kind.EXTERNAL
                            && record.getText().contains("TLB flush")));
        }
    }

    @Test
    @DisplayName("keyboard input carries logical time and joins the external protocol")
    void keyboardInputUsesLogicalTimeAndExternalProtocol() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.step();
            controller.awaitIdle();
            long logicalTime = loader.getCpu().getLogicalTime();

            controller.injectKeyboardInput(0x41, 'A');
            controller.awaitIdle();

            KeyboardEvent event = loader.getKeyboard().getNextEvent();
            assertEquals(0x41, event.getKeyCode());
            assertEquals('A', event.getCharacter());
            assertEquals(logicalTime, event.getLogicalTime());
            EventListModel.Record protocol = controller.getEventModel()
                    .getVisibleRecords().stream()
                    .filter(record -> record.getKind()
                            == EventLog.Entry.Kind.EXTERNAL
                            && record.getText().contains("keyboard"))
                    .findFirst()
                    .orElseThrow();
            assertEquals(logicalTime, protocol.getLogicalTime());
            assertThrows(IllegalArgumentException.class,
                    () -> controller.injectKeyboardInput(-1, 'A'));
        }
    }

    @Test
    @DisplayName("execution guard can cancel Step and Start")
    void executionGuardCanCancelActions() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        try (MachineController controller = new MachineController(loader)) {
            controller.setExecutionGuard(() -> false);
            controller.step();
            controller.run();
            controller.awaitIdle();

            assertEquals(0, loader.getCpu().getLogicalTime());
            assertFalse(controller.isRunning());

            controller.setExecutionGuard(null);
            controller.step();
            controller.awaitIdle();
            assertEquals(1, loader.getCpu().getLogicalTime());
        }
    }

    @Test
    @DisplayName("execution guard can install a loader before the action")
    void executionGuardCanReplaceLoader() throws Exception {
        Loader first = TestMachines.sampleLoader();
        Loader second = TestMachines.sampleLoader();
        int firstEip = first.getRegisters().getEip();
        try (MachineController controller = new MachineController(first)) {
            controller.setExecutionGuard(() -> {
                controller.setLoader(second);
                return true;
            });

            controller.step();
            controller.awaitIdle();

            assertEquals(Loader.TEXT_VA + 16, second.getRegisters().getEip());
            assertEquals(firstEip, first.getRegisters().getEip());
        }
    }

    @Test
    @DisplayName("tempo limits are checked and close rejects new work")
    void tempoAndCloseContracts() throws Exception {
        Loader loader = TestMachines.sampleLoader();
        MachineController controller = new MachineController(loader);
        assertThrows(IllegalArgumentException.class,
                () -> controller.setInstructionsPerSecond(0));
        assertThrows(IllegalArgumentException.class,
                () -> controller.setInstructionsPerSecond(10_001));
        controller.setInstructionsPerSecond(1);
        assertEquals(1, controller.getInstructionsPerSecond());

        controller.close();
        assertThrows(IllegalStateException.class, controller::step);
        controller.close(); // idempotent
    }

    private static void awaitCondition(BooleanSupplier condition,
            String description) throws InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting for " + description);
            }
            Thread.sleep(5);
        }
    }
}