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
package pub.source.sysomat.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.Registers;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the snapshot and the run protocol of task T5.4
 * (AGENTS.md sections 4.7 and task T5.4 acceptance): a machine saved
 * mid-run and restored continues with the same event sequence —
 * including time stamps — as the uninterrupted run, a waiting machine
 * survives the round trip and still wakes, and the protocol records
 * external interventions with the logical time.
 */
class SnapshotTest {

    private static final int RAM = 4 * 1024 * 1024;
    /** The quantum: the timer period of the round-robin runs. */
    private static final int QUANTUM = 3;
    /** The save point of the mid-run test, in recorded events. */
    private static final int SAVE_AT = 13;

    private final Assembler assembler = new Assembler();

    /** A program that writes one character and exits. */
    private Program charProgram(int character) throws AssemblerException {
        return assembler.assemble(String.format(
                "section .text\n"
                + "start:\n"
                + "    mov eax, 2\n"
                + "    mov ebx, msg\n"
                + "    mov ecx, 1\n"
                + "    int 0x80\n"
                + "    mov eax, 1\n"
                + "    xor ebx, ebx\n"
                + "    int 0x80\n"
                + "section .data\n"
                + "msg:\n"
                + "    db %d",
                character));
    }

    private Loader threeProcessMachine() throws Exception {
        Loader loader = new Loader(RAM);
        loader.load(charProgram(65));
        loader.createProcess(charProgram(66));
        loader.createProcess(charProgram(67));
        loader.getTimer().setReload(QUANTUM);
        loader.getTimer().setEnabled(true);
        return loader;
    }

    /** Runs until the machine stops; returns the recorded events. */
    private List<String> runToEnd(Loader loader, EventLog log) {
        for (int i = 0; i < 2000; i++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        return log.getTexts();
    }

    /** Runs until the log reached at least {@code saveAt} events. */
    private void runUntilLogged(Loader loader, EventLog log, int saveAt) {
        for (int i = 0; i < 2000 && log.size() < saveAt; i++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
    }

    @Test
    void aMidRunSnapshotContinuesWithTheSameEvents() throws Exception {
        // the uninterrupted run
        Loader original = threeProcessMachine();
        EventLog fullLog = new EventLog();
        fullLog.attach(original.getCpu());
        List<String> fullTexts = runToEnd(original, fullLog);
        assertTrue(fullTexts.size() > SAVE_AT * 2,
                "the run is long enough to split");

        // the same machine, saved mid-run
        Loader saved = threeProcessMachine();
        EventLog prefixLog = new EventLog();
        prefixLog.attach(saved.getCpu());
        runUntilLogged(saved, prefixLog, SAVE_AT);
        int savedAt = prefixLog.size();
        byte[] image = MachineSnapshot.save(saved);

        // restore and continue
        Loader restored = MachineSnapshot.restore(image);
        EventLog restLog = new EventLog();
        restLog.attach(restored.getCpu());
        List<String> restTexts = runToEnd(restored, restLog);

        // the continuation reproduces the tail of the original run,
        // event for event and time stamp for time stamp
        List<String> tail = fullTexts.subList(savedAt, fullTexts.size());
        assertEquals(tail, restTexts,
                "the restored machine continues identically");
        for (int i = 0; i < restLog.size(); i++) {
            assertEquals(fullLog.getEntries().get(savedAt + i).getLogicalTime(),
                    restLog.getEntries().get(i).getLogicalTime(),
                    "the time stamps continue");
        }
        assertEquals(original.getConsole().getOutputText(),
                restored.getConsole().getOutputText());
        assertEquals(original.getCpu().getLogicalTime(),
                restored.getCpu().getLogicalTime());
        assertEquals(CpuState.STOPPED, restored.getCpu().getState());
        for (Process process : restored.getKernel().getTable().getAll()) {
            assertEquals(ProcessState.TERMINATED, process.getState());
        }
    }

    @Test
    void aWaitingMachineSurvivesTheRoundTripAndWakes() throws Exception {
        Program sleeper = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 4",       // sleep(4)
                "    mov ebx, 4",
                "    int 0x80",
                "    mov eax, 2",       // write \"!\" after waking
                "    mov ebx, msg",
                "    mov ecx, 1",
                "    int 0x80",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80",
                "section .data",
                "msg:",
                "    db 33"));
        Program quick = assembler.assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, 1",
                "    xor ebx, ebx",
                "    int 0x80"));

        // the uninterrupted run: the sleeper wakes and writes "!"
        Loader original = new Loader(RAM);
        original.load(sleeper);
        original.createProcess(quick);
        original.getTimer().setReload(1);
        original.getTimer().setEnabled(true);
        EventLog fullLog = new EventLog();
        fullLog.attach(original.getCpu());
        runToEnd(original, fullLog);
        assertEquals("!", original.getConsole().getOutputText());

        // the same machine, saved while the CPU waits for the timer
        Loader saved = new Loader(RAM);
        Process sleeperProcess = saved.load(sleeper);
        saved.createProcess(quick);
        saved.getTimer().setReload(1);
        saved.getTimer().setEnabled(true);
        for (int i = 0; i < 2000; i++) {
            CpuState state = saved.getCpu().getState();
            if (state == CpuState.WAITING) {
                break;
            }
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (saved.getCpu().run(1) == 0) {
                saved.getCpu().idle();
            }
        }
        assertEquals(CpuState.WAITING, saved.getCpu().getState(),
                "the machine waits for the timer");
        assertEquals(ProcessState.BLOCKED, sleeperProcess.getState());

        byte[] image = MachineSnapshot.save(saved);
        Loader restored = MachineSnapshot.restore(image);
        assertEquals(CpuState.WAITING, restored.getCpu().getState());
        runToEnd(restored, new EventLog());
        assertEquals("!", restored.getConsole().getOutputText(),
                "the restored machine wakes the sleeper");
        assertEquals(ProcessState.TERMINATED,
                restored.getKernel().getTable().getByPid(1).getState(),
                "the restored sleeper ended");
        assertEquals(original.getCpu().getLogicalTime(),
                restored.getCpu().getLogicalTime());
    }

    @Test
    void theProtocolRecordsExternalInterventions() throws Exception {
        Loader loader = threeProcessMachine();
        EventLog log = new EventLog();
        log.attach(loader.getCpu());

        loader.getCpu().run(5);
        log.recordExternal("timer reload set to 3");
        loader.getCpu().run(5);

        List<EventLog.Entry> entries = log.getEntries();
        assertTrue(entries.size() > 2);
        long previous = -1;
        for (EventLog.Entry entry : entries) {
            assertTrue(entry.getLogicalTime() >= previous,
                    "the protocol never goes back in time");
            previous = entry.getLogicalTime();
        }
        boolean foundExternal = false;
        for (EventLog.Entry entry : entries) {
            if (entry.getText().startsWith("external: ")) {
                foundExternal = true;
                assertEquals(5, entry.getLogicalTime(),
                        "the intervention carries the current logical time");
            }
        }
        assertTrue(foundExternal, "the intervention is in the protocol");

        log.clear();
        assertEquals(0, log.size());
    }

    @Test
    void configurationIsJavaOwnedWhenBootInfoIsCorrupted() throws Exception {
        Loader loader = new Loader(RAM, 7, 3);
        loader.load(charProgram(65));
        loader.getMemory().writeWord(
                BootInfo.FRAME + BootInfo.SWAP_SLOTS, Integer.MAX_VALUE);
        loader.getMemory().writeWord(
                BootInfo.FRAME + BootInfo.MAX_PROCESSES, -1);

        Loader restored = MachineSnapshot.restore(MachineSnapshot.save(loader));

        assertEquals(7, restored.getSwap().getSlotCount());
        assertEquals(3, restored.getKernel().getTable().getMaxProcesses());
        assertEquals(7, restored.getKernel().getBootInfo().getSwapSlots());
        assertEquals(3, restored.getKernel().getBootInfo().getMaxProcesses());
    }

    @Test
    void malformedSnapshotsAreRefused() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(null));
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(new byte[0]));
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(new byte[] {1, 2, 3}));
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.save(null));
        // A valid-looking header must not cause a 256 MiB allocation when
        // the actual input contains no RAM payload.
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(
                        header(256 * 1024 * 1024, 1, 64)));

        byte[] image = MachineSnapshot.save(threeProcessMachine());
        int cpuStateOffset = 5 * 4 + 4 + RAM + 4 + Registers.SERIAL_SIZE;
        byte[] invalidState = image.clone();
        putInt(invalidState, cpuStateOffset, 99);
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(invalidState));
        byte[] invalidCount = image.clone();
        putInt(invalidCount, cpuStateOffset + 4 + 8, Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(invalidCount));
    }

    @Test
    void malformedHeaderDoesNotAllocateInConstrainedHeap() throws Exception {
        String java = System.getProperty("java.home") + "/bin/java";
        java.lang.Process process = new ProcessBuilder(java, "-Xmx16m", "-cp",
                System.getProperty("java.class.path"), HeapProbe.class.getName())
                .redirectErrorStream(true).start();
        int exit = process.waitFor();
        String output = new String(process.getInputStream().readAllBytes());
        assertEquals(0, exit, output);
    }

    /** Small-heap entry point; an uncaught error makes the test fail. */
    public static final class HeapProbe {
        private HeapProbe() {
        }

        /** Attempts to restore a header claiming a 256 MiB RAM image. */
        public static void main(String[] args) {
            try {
                MachineSnapshot.restore(header(256 * 1024 * 1024, 1, 64));
                throw new AssertionError("malformed snapshot was accepted");
            } catch (IllegalArgumentException expected) {
                // The bounded parser rejects the header before allocation.
            }
        }
    }

    private static byte[] header(int ramSize, int swapSlots, int maxProcesses) {
        byte[] data = new byte[5 * 4];
        putInt(data, 0, MachineSnapshot.MAGIC);
        putInt(data, 4, MachineSnapshot.VERSION);
        putInt(data, 8, ramSize);
        putInt(data, 12, swapSlots);
        putInt(data, 16, maxProcesses);
        return data;
    }

    /** Writes the big-endian integers used by DataOutputStream. */
    private static void putInt(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }
}
