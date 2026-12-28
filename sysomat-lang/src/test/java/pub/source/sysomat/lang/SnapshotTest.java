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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.List;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.devices.KeyboardDevice;
import pub.source.sysomat.machine.devices.KeyboardEvent;
import pub.source.sysomat.machine.mmu.Mmu;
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
    void explicitRamSizeSurvivesSessionRoundTrip() throws Exception {
        int legacyRamSize = 64 * 1024 * 1024;
        Loader loader = new Loader(legacyRamSize);
        loader.load(charProgram(65));

        Loader restored = MachineSnapshot.restore(
                MachineSnapshot.saveForSession(loader));

        assertEquals(legacyRamSize, restored.getMemory().size());
    }

    @Test
    void interruptShadowSurvivesMachineAndSessionRoundTrips() {
        for (boolean session : new boolean[] {false, true}) {
            Loader loader = new Loader(RAM);
            loader.getCpu().setInterruptShadowActive(true);
            byte[] image = session ? MachineSnapshot.saveForSession(loader)
                    : MachineSnapshot.save(loader);

            Loader restored = MachineSnapshot.restore(image);
            assertTrue(restored.getCpu().isInterruptShadowActive(),
                    session ? "session snapshot" : "machine snapshot");
        }
    }

    @Test
    void keyboardStateSurvivesMachineAndSessionRoundTrips() {
        for (boolean session : new boolean[] {false, true}) {
            Loader loader = new Loader(RAM);
            List<KeyboardEvent> events = List.of(
                    new KeyboardEvent(0x41, 'A', 12),
                    new KeyboardEvent(0x42, 'B', 13));
            loader.getKeyboard().restoreState(events, true, true);
            byte[] image = session ? MachineSnapshot.saveForSession(loader)
                    : MachineSnapshot.save(loader);

            Loader restored = MachineSnapshot.restore(image);

            assertEquals(events, restored.getKeyboard().getPendingEvents());
            assertTrue(restored.getKeyboard().isInterruptEnabled());
            assertTrue(restored.getKeyboard().isInterruptOutstanding());
            assertEquals(-1, restored.getKeyboard().tick());
            restored.getKeyboard().acknowledge();
            assertEquals(KeyboardDevice.INTERRUPT_VECTOR,
                    restored.getKeyboard().tick());
        }
    }

    @Test
    void snapshotsWithoutKeyboardStateRemainReadable() {
        for (boolean session : new boolean[] {false, true}) {
            Loader loader = new Loader(RAM);
            byte[] current = session ? MachineSnapshot.saveForSession(loader)
                    : MachineSnapshot.save(loader);

            Loader restored = MachineSnapshot.restore(
                    withoutKeyboardState(current, session));

            assertEquals(0, restored.getKeyboard().getPendingCount());
            assertFalse(restored.getKeyboard().isInterruptEnabled());
        }
    }

    @Test
    void moduleSnapshotsWithoutShadowRemainReadable() {
        for (boolean session : new boolean[] {false, true}) {
            Loader loader = new Loader(RAM);
            loader.getCpu().setInterruptShadowActive(true);
            byte[] current = session ? MachineSnapshot.saveForSession(loader)
                    : MachineSnapshot.save(loader);

            Loader restored = MachineSnapshot.restore(
                    withoutInterruptShadow(current, session));
            assertEquals(false, restored.getCpu().isInterruptShadowActive(),
                    session ? "legacy session snapshot"
                            : "legacy machine snapshot");
        }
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
    void legacySessionStrategiesMigrateToFifo() throws Exception {
        Loader loader = new Loader(RAM, 8, BootInfo.DEFAULT_MAX_PROCESSES,
                2 * Mmu.PAGE_SIZE);
        byte[] image = MachineSnapshot.saveForSession(loader);

        for (String legacy : List.of("LRU", "CLOCK")) {
            Loader restored = MachineSnapshot.restore(
                    withSessionStrategy(image, legacy));
            assertEquals(ReplacementStrategy.FIFO,
                    restored.getPageFaultHandler().getReplacementStrategy());
        }
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(
                        withSessionStrategy(image, "UNKNOWN")));
        assertThrows(IllegalArgumentException.class,
                () -> MachineSnapshot.restore(withSessionStrategies(image,
                        ReplacementStrategy.FIFO.name(), "UNKNOWN")),
                "an unknown nested handler strategy is also rejected");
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

    /** Removes the empty keyboard trailer and selects version 7/8. */
    private static byte[] withoutKeyboardState(byte[] image, boolean session) {
        int keyboardTrailerLength = 2 + Integer.BYTES;
        byte[] legacy = new byte[image.length - keyboardTrailerLength];
        System.arraycopy(image, 0, legacy, 0, legacy.length);
        putInt(legacy, 4, session
                ? MachineSnapshot.LEGACY_SHARED_SESSION_VERSION
                : MachineSnapshot.LEGACY_SHARED_VERSION);
        return legacy;
    }

    /** Removes the shadow byte and current trailers and selects version 3/4. */
    private static byte[] withoutInterruptShadow(byte[] image, boolean session) {
        int offset = (session ? 6 : 5) * Integer.BYTES;
        if (session) {
            offset += 2 + utfLength(image, offset);
        }
        int ramLength = getInt(image, offset);
        offset += Integer.BYTES + ramLength;
        int registersLength = getInt(image, offset);
        assertEquals(Registers.SERIAL_SIZE, registersLength);
        offset += Integer.BYTES + registersLength;

        int cursor = offset + Integer.BYTES + Long.BYTES;
        int pendingCount = getInt(image, cursor);
        cursor += Integer.BYTES + pendingCount * Integer.BYTES;
        cursor += 1; // pendingCrashAfterIret
        int shadowOffset = cursor;
        assertEquals(1, image[shadowOffset], "fixture has an active shadow");

        int sharedTrailerLength = currentTrailerLength(image);
        int contentEnd = image.length - sharedTrailerLength;
        byte[] legacy = new byte[contentEnd - 1];
        System.arraycopy(image, 0, legacy, 0, shadowOffset);
        System.arraycopy(image, shadowOffset + 1, legacy, shadowOffset,
                contentEnd - shadowOffset - 1);
        putInt(legacy, 4, session ? MachineSnapshot.LEGACY_MODULE_SESSION_VERSION
                : MachineSnapshot.LEGACY_MODULE_VERSION);
        return legacy;
    }

    /** Returns the empty shared and keyboard trailers of a current fixture. */
    private static int currentTrailerLength(byte[] image) {
        int version = getInt(image, 4);
        if (version != MachineSnapshot.VERSION
                && version != MachineSnapshot.SESSION_VERSION) {
            return 0;
        }
        assertEquals(0, image[image.length - 1],
                "fixture has no shared segment or keyboard input");
        return 2 * Integer.BYTES + 1 + 2;
    }

    /** Sets the same legacy strategy in the session header and handler. */
    private static byte[] withSessionStrategy(byte[] image, String strategy)
            throws Exception {
        return withSessionStrategies(image, strategy, strategy);
    }

    /**
     * Replaces both strategy UTFs and sets a nonzero legacy Clock hand.
     * The fixture has no guest modules and no pending fallback reason.
     */
    private static byte[] withSessionStrategies(byte[] image,
            String headerStrategy, String handlerStrategy) throws Exception {
        // Six integers precede the header strategy: magic, version, RAM,
        // swap, maximum processes and frame-pool size.
        int headerOffset = 6 * Integer.BYTES;
        int headerOldLength = utfLength(image, headerOffset);
        assertEquals(ReplacementStrategy.FIFO.name().length(),
                headerOldLength);
        int headerOldEnd = headerOffset + 2 + headerOldLength;

        // The session trailer is two boolean module flags and two integers.
        // Current snapshots append an empty module state: next ID (long),
        // free-range count (int) and module count (int).
        int emptyModuleStateLength = Long.BYTES + 2 * Integer.BYTES;
        int handlerEnd = image.length - currentTrailerLength(image)
                - emptyModuleStateLength - 2 - 2 * Integer.BYTES;
        assertEquals(0, image[handlerEnd], "no guest scheduler");
        assertEquals(0, image[handlerEnd + 1], "no guest victim selector");
        assertEquals(0, image[handlerEnd - 1], "no fallback reason");
        int handlerSuffix = 3 * Long.BYTES + Integer.BYTES + 1;
        int handlerOffset = handlerEnd - handlerSuffix - 2
                - ReplacementStrategy.FIFO.name().length();
        int handlerOldLength = utfLength(image, handlerOffset);
        assertEquals(ReplacementStrategy.FIFO.name().length(),
                handlerOldLength);
        int handlerOldEnd = handlerOffset + 2 + handlerOldLength;
        int handlerStateOffset = findHandlerState(image, handlerEnd);
        int handlerLengthOffset = handlerStateOffset - Integer.BYTES;
        int oldHandlerLength = getInt(image, handlerLengthOffset);
        assertEquals(handlerEnd, handlerStateOffset + oldHandlerLength);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(image, 0, headerOffset);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeUTF(headerStrategy);
        out.flush();
        bytes.write(image, headerOldEnd, handlerOffset - headerOldEnd);
        out.writeUTF(handlerStrategy);
        out.flush();
        int newHandlerStrategyEnd = bytes.size();
        bytes.write(image, handlerOldEnd, image.length - handlerOldEnd);
        byte[] migrated = bytes.toByteArray();
        // All fixture strategy names are ASCII, so their UTF length deltas
        // are the String length deltas. Move the enclosing state length too.
        int headerDelta = headerStrategy.length()
                - ReplacementStrategy.FIFO.name().length();
        int handlerDelta = handlerStrategy.length()
                - ReplacementStrategy.FIFO.name().length();
        putInt(migrated, handlerLengthOffset + headerDelta,
                oldHandlerLength + handlerDelta);
        putInt(migrated, newHandlerStrategyEnd + 3 * Long.BYTES, 1);
        return migrated;
    }

    /** Finds the unique nested page-fault handler state in this fixture. */
    private static int findHandlerState(byte[] image, int handlerEnd) {
        int found = -1;
        for (int offset = 0; offset + 2 * Integer.BYTES <= handlerEnd;
                offset++) {
            if (getInt(image, offset) == 0x50465331
                    && getInt(image, offset + Integer.BYTES) == 1) {
                assertEquals(-1, found, "duplicate handler-state marker");
                found = offset;
            }
        }
        assertTrue(found >= 0, "handler-state marker is present");
        return found;
    }

    /** Reads one unsigned short UTF length used by DataOutputStream. */
    private static int utfLength(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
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

    /** Reads one big-endian integer used by DataOutputStream. */
    private static int getInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }
}
