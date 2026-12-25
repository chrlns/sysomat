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
package pub.source.sysomat.lang.sysc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.GuestScheduler;
import pub.source.sysomat.kernel.GuestVictimSelector;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.lang.LoadedKernelModule;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.scheduler.RoundRobinScheduler;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for task T6.6 (AGENTS.md section 3.3): SysC functions replace
 * the Java decisions through upcalls. A guest {@code sched_pick}
 * steers three processes; an invalid result, a guest exception and a
 * budget overrun each fall back to the Java scheduler with a reported
 * reason; a guest FIFO {@code page_victim} produces the same page
 * faults as the Java FIFO order; and a guest {@code __interrupt(14)}
 * handler loads and evicts pages through the swap device on its own.
 */
class SyscUpcallTest {

    private static final int RAM = 4 * 1024 * 1024;
    private static final int POOL_BYTES = 2 * Mmu.PAGE_SIZE;

    // --- helpers ---

    private static String assembleModule(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return SyscCodeGenerator.generate(unit, false);
    }

    private static String generateUser(String source) throws Exception {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return SyscCodeGenerator.generate(unit);
    }

    /** A program that writes one character, yields once and exits. */
    private static String charProgram(char c) {
        return String.join("\n",
                "char ch;",
                "int main() {",
                "  ch = '" + c + "';",
                "  asm {",
                "    mov eax, 2",
                "    mov ebx, ch",
                "    mov ecx, 1",
                "    int 0x80",
                "    mov eax, 3",
                "    int 0x80",
                "  }",
                "  return 0;",
                "}");
    }

    /**
     * A program whose data spans three pages (one 3072-int array); it
     * writes one value per page and prints "O" only when the first
     * page survives an eviction and reload.
     */
    private static String threePageProgram() {
        return String.join("\n",
                "int table[3072];",
                "int main() {",
                "  table[0] = 11;",
                "  table[1024] = 22;",
                "  table[2048] = 33;",
                "  if (table[0] == 11) {",
                "    asm {",
                "      mov eax, 79",
                "      mov [0xF0001000], eax",
                "    }",
                "  } else {",
                "    asm {",
                "      mov eax, 88",
                "      mov [0xF0001000], eax",
                "    }",
                "  }",
                "  return 0;",
                "}");
    }

    /** Steps until the machine stops; asserts a clean end and returns the exit code. */
    private static int runToEnd(
            pub.source.sysomat.lang.Loader loader, Process first,
            int maxSteps) {
        for (int i = 0; i < maxSteps; i++) {
            CpuState state = loader.getCpu().getState();
            if (state == CpuState.STOPPED || state == CpuState.CRASHED) {
                break;
            }
            if (loader.getCpu().run(1) == 0) {
                loader.getCpu().idle();
            }
        }
        assertEquals(ProcessState.TERMINATED, first.getState(),
                "faultVector " + first.getFaultVector());
        assertEquals(0, first.getFaultVector());
        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        return first.getExitCode();
    }

    /** Reads a module global through the machine's current mappings. */
    private static int readModuleWord(
            pub.source.sysomat.lang.Loader loader,
            pub.source.sysomat.lang.Program program, String symbol)
            throws Exception {
        int virtual = program.getSymbols().get(symbol);
        int physical = loader.getMmu().translateAddress(virtual, 0,
                loader.getRegisters().getCr3(), false);
        return loader.getMemory().readWord(physical);
    }

    /**
     * The kernel's fallback reports in order. {@code recordExternal}
     * prefixes every entry with {@code "external: "}, so the reports
     * are cut out from {@code "upcall fallback:"} to keep the
     * assertions about the report content, not the log formatting.
     */
    private static List<String> fallbacks(EventLog log) {
        List<String> result = new ArrayList<>();
        for (String text : log.getTexts()) {
            int at = text.indexOf("upcall fallback:");
            if (at >= 0) {
                result.add(text.substring(at));
            }
        }
        return result;
    }

    // --- acceptance: the guest scheduler steers the processes ---

    /**
     * The guest {@code sched_pick} answers with the highest ready PID —
     * the opposite of the Java round-robin order — and the three
     * processes run in that order: 1, 3, 2. The call counter proves
     * the guest decided every pick; the event log stays free of
     * fallback reports.
     */
    @Test
    void theGuestSchedulerSteersThreeProcesses() throws Exception {
        String module = String.join("\n",
                "int calls;",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  calls = calls + 1;",
                "  int best = -1;",
                "  int i = 0;",
                "  while (i < n) {",
                "    if (best < 0 || ready[i] > best) {",
                "      best = ready[i];",
                "    }",
                "    i = i + 1;",
                "  }",
                "  return best;",
                "}");
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));
        loader.createProcess(assemble(generateUser(charProgram('3'))));
        pub.source.sysomat.lang.Program moduleProgram =
                assemble(assembleModule(module));
        loader.loadKernelModule(moduleProgram);
        EventLog log = new EventLog();
        loader.getKernel().setEventLog(log);
        loader.getKernel().setScheduler(new GuestScheduler(
                loader.getKernel(), new RoundRobinScheduler(),
                moduleProgram.getSymbols().get("sched_pick")));

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first, 200000));
        // The six picks: 1->3, 3->2, 2->3, then the exits pick the
        // highest remaining PID and finally -1 when none is ready.
        assertEquals(6, readModuleWord(loader, moduleProgram, "calls"));
        assertEquals("132", loader.getConsole().getOutputText(),
                "the guest picked the highest ready PID every time");
        assertTrue(fallbacks(log).isEmpty(), "no pick needed a fallback");
    }

    private static pub.source.sysomat.lang.Program assemble(
            String source) throws Exception {
        return new pub.source.sysomat.lang.Assembler().assemble(source);
    }

    // --- acceptance: invalid results, exceptions and budget fall back ---

    @Test
    void anInvalidGuestResultFallsBackWithAReport() throws Exception {
        // A globals-free module: the assembler must not append an
        // empty .data segment at VA 0 (see AssemblerTest).
        String module = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  return 99;",
                "}");
        runFallback(module, "upcall fallback: invalid sched_pick result: 99");
    }

    @Test
    void aGuestExceptionFallsBackWithAReport() throws Exception {
        // The guest writes to address 0: the fault is masked during the
        // upcall, so the runner observes it as a guest exception.
        String module = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  asm {",
                "    mov eax, 0",
                "    mov [eax], edx",
                "  }",
                "  return 7;",
                "}");
        runFallback(module,
                "upcall fallback: sched_pick upcall failed: GUEST_EXCEPTION (vector 14)");
    }

    /**
     * Regression test for the upcall masking of the fault vectors: a
     * guest {@code __interrupt(14)} handler is installed — its IDT gate
     * is present — while the guest {@code sched_pick} faults. The
     * masking must clear the present bit of the gate's flags word (the
     * word at entry+4); reading the handler address word (entry+0)
     * instead would leave the gate present, because an aligned handler
     * address has bit 0 clear, and the fault would recurse into the
     * guest handler instead of reaching the upcall recorder. The fault
     * must surface as a GUEST_EXCEPTION fallback, the machine must not
     * crash, and the guest gate must be restored afterwards.
     */
    @Test
    void aFaultingUpcallMasksAnInstalledGuestFaultGate() throws Exception {
        String module = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  asm {",
                "    mov eax, 0",
                "    mov [eax], edx",
                "  }",
                "  return 7;",
                "}",
                "__interrupt(14) void onFault() {",
                "}");
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));
        pub.source.sysomat.lang.Program moduleProgram =
                assemble(assembleModule(module));
        LoadedKernelModule installedModule = loader.loadKernelModule(moduleProgram);
        SyscUnit moduleUnit = new SyscParser(module).parseUnit();
        SyscAnalyzer.analyze(moduleUnit);
        SyscKernelModules.installInterruptHandlers(loader, moduleUnit,
                installedModule);
        int handlerAddress = moduleProgram.getSymbols().get("onFault");
        // The handler lives in the module region at a mapped, 16-byte
        // aligned address that collides with nothing; bit 0 of its
        // address word is clear, which is exactly what the masking must
        // not mistake for the present bit.
        assertEquals(0xE0000000, handlerAddress & 0xF0000000,
                "the handler lives in the module region");
        assertEquals(0, handlerAddress & 0xF,
                "the handler address is 16-byte aligned");
        int entry = loader.getIdtFrame() + 14 * 8;
        assertEquals(handlerAddress, loader.getMemory().readWord(entry));
        assertEquals(1, loader.getMemory().readWord(entry + 4),
                "the guest gate is present (DPL 0) before the run");

        EventLog log = new EventLog();
        log.attach(loader.getCpu());
        loader.getKernel().setEventLog(log);
        loader.getKernel().setScheduler(new GuestScheduler(
                loader.getKernel(), new RoundRobinScheduler(),
                moduleProgram.getSymbols().get("sched_pick")));

        Process first = loader.getKernel().getRunning();
        runToEnd(loader, first, 600000);
        assertEquals("12", loader.getConsole().getOutputText(),
                "the Java round-robin kept the processes running");
        List<String> reports = fallbacks(log);
        assertEquals(4, reports.size(), "one report per pick: " + reports);
        for (String report : reports) {
            assertEquals("upcall fallback: sched_pick upcall failed:"
                    + " GUEST_EXCEPTION (vector 14)", report);
        }

        // The guest gate is restored: the handler address and the DPL
        // are untouched and the present bit is set again.
        assertEquals(handlerAddress, loader.getMemory().readWord(entry),
                "the handler address survives the upcalls");
        assertEquals(1, loader.getMemory().readWord(entry + 4),
                "the present bit is restored after every upcall");
    }

    @Test
    void aBudgetOverrunFallsBackWithAReport() throws Exception {
        String module = String.join("\n",
                "__kernel int sched_pick(int current, int* ready, int n) {",
                "  while (1) {",
                "  }",
                // The analyzer requires a return on every path; the
                // loop never reaches it, which is the point of the test.
                "  return -1;",
                "}");
        runFallback(module,
                "upcall fallback: sched_pick upcall failed: BUDGET_EXCEEDED");
    }

    /**
     * Runs two processes with the module's {@code sched_pick} and
     * asserts that every pick fell back with the given report: the
     * machine ends cleanly with the round-robin order "12", and the
     * event log holds exactly the four expected reports.
     */
    private void runFallback(String module, String expectedReport)
            throws Exception {
        pub.source.sysomat.lang.Loader loader =
                new pub.source.sysomat.lang.Loader(RAM);
        loader.load(assemble(generateUser(charProgram('1'))));
        loader.createProcess(assemble(generateUser(charProgram('2'))));
        pub.source.sysomat.lang.Program moduleProgram =
                assemble(assembleModule(module));
        loader.loadKernelModule(moduleProgram);
        EventLog log = new EventLog();
        log.attach(loader.getCpu());
        loader.getKernel().setEventLog(log);
        loader.getKernel().setScheduler(new GuestScheduler(
                loader.getKernel(), new RoundRobinScheduler(),
                moduleProgram.getSymbols().get("sched_pick")));

        Process first = loader.getKernel().getRunning();
        // The budget overrun runs 100000 guest steps per pick.
        runToEnd(loader, first, 600000);
        assertEquals("12", loader.getConsole().getOutputText(),
                "the Java round-robin kept the processes running");
        List<String> reports = fallbacks(log);
        assertEquals(4, reports.size(), "one report per pick: " + reports);
        for (String report : reports) {
            assertEquals(expectedReport, report);
        }
    }

    // --- acceptance: the guest FIFO victim matches the Java FIFO ---

    @Test
    void theGuestFifoVictimMatchesTheJavaFifo() throws Exception {
        // Run one: the Java FIFO order alone.
        pub.source.sysomat.lang.Loader java =
                newPoolLoader();
        java.load(assemble(generateUser(threePageProgram())));
        runToEnd(java, java.getKernel().getRunning(), 200000);
        String javaConsole = java.getConsole().getOutputText();
        long javaServed = java.getPageFaultHandler().getServedFaultCount();
        long javaEvictions = java.getPageFaultHandler().getEvictionCount();

        // Run two: the guest picks the oldest-loaded candidate, the
        // same choice the FIFO order makes.
        String module = String.join("\n",
                "int calls;",
                "__kernel int page_victim(int n, int* page,"
                        + " int* loaded_at, int* last_access,"
                        + " int* accessed) {",
                "  calls = calls + 1;",
                "  int best = 0;",
                "  int i = 1;",
                "  while (i < n) {",
                "    if (loaded_at[i] < loaded_at[best]) {",
                "      best = i;",
                "    }",
                "    i = i + 1;",
                "  }",
                "  return best;",
                "}");
        pub.source.sysomat.lang.Loader guest = newPoolLoader();
        guest.load(assemble(generateUser(threePageProgram())));
        pub.source.sysomat.lang.Program moduleProgram =
                assemble(assembleModule(module));
        guest.loadKernelModule(moduleProgram);
        EventLog log = new EventLog();
        guest.getKernel().setEventLog(log);
        guest.getPageFaultHandler().setVictimSelector(
                new GuestVictimSelector(guest.getKernel(),
                        moduleProgram.getSymbols().get("page_victim")));

        runToEnd(guest, guest.getKernel().getRunning(), 200000);

        assertEquals("O", javaConsole,
                "the Java run survived the eviction and reload");
        assertEquals("O", guest.getConsole().getOutputText(),
                "the guest run survived the same eviction and reload");
        assertEquals(4, javaServed);
        assertEquals(2, javaEvictions);
        assertEquals(javaServed,
                guest.getPageFaultHandler().getServedFaultCount(),
                "the guest produced the same page faults");
        assertEquals(javaEvictions,
                guest.getPageFaultHandler().getEvictionCount(),
                "the guest produced the same evictions");
        assertEquals(2,
                readModuleWord(guest, moduleProgram, "calls"),
                "the guest chose both victims");
        assertTrue(fallbacks(log).isEmpty(), "the guest never failed");
    }

    private pub.source.sysomat.lang.Loader newPoolLoader() {
        return new pub.source.sysomat.lang.Loader(RAM, 1024,
                pub.source.sysomat.kernel.BootInfo
                        .DEFAULT_MAX_PROCESSES, POOL_BYTES);
    }

    // --- acceptance: the guest page-fault handler serves and evicts ---

    /**
     * A guest {@code __interrupt(14)} handler replaces the Java
     * strategy completely: it walks the page tables through the direct
     * map, loads pages through the swap device, evicts the oldest
     * loaded page when the two-frame pool is full (swapping out the
     * dirty page first), rewrites the leaf entries and flushes the TLB
     * by writing {@code cr3}. The Java handler must never run.
     */
    @Test
    void theGuestPageFaultHandlerServesAndEvicts() throws Exception {
        String module = String.join("\n",
                "int poolStart;",
                "int frameCount;",
                "int frameBusy[8];",
                "int nLoaded;",
                "int loadedVp[8];",
                "int loadedFrame[8];",
                "int faults;",
                "int evictions;",
                "int cr2Val;",
                "int walkVa;",
                "int walkLeafVa;",
                "int memAddr;",
                "int memVal;",
                "int swapSlot;",
                "int swapFrame;",
                "int swapStatus;",
                "int bootOffset;",
                "int bootVal;",
                "",
                "__kernel int readCr2() {",
                "  asm {",
                "    mov eax, cr2",
                "    mov [cr2Val], eax",
                "  }",
                "  return cr2Val;",
                "}",
                "",
                "__kernel void readBoot() {",
                "  asm {",
                "    mov eax, 0xC0001000",
                "    mov ecx, [bootOffset]",
                "    add eax, ecx",
                "    mov eax, [eax]",
                "    mov [bootVal], eax",
                "  }",
                "}",
                "",
                "__kernel void walkPage() {",
                "  asm {",
                "    mov eax, cr3",
                "    add eax, 0xC0000000",
                "    mov ecx, [walkVa]",
                "    shr ecx, 22",
                "    shl ecx, 2",
                "    add eax, ecx",
                "    mov eax, [eax]",
                "    and eax, 0xFFFFF000",
                "    add eax, 0xC0000000",
                "    mov ecx, [walkVa]",
                "    and ecx, 0x3FF000",
                "    shr ecx, 10",
                "    add eax, ecx",
                "    mov [walkLeafVa], eax",
                "  }",
                "}",
                "",
                "__kernel void readWordAt() {",
                "  asm {",
                "    mov eax, [memAddr]",
                "    mov eax, [eax]",
                "    mov [memVal], eax",
                "  }",
                "}",
                "",
                "__kernel void writeWordAt() {",
                "  asm {",
                "    mov eax, [memAddr]",
                "    mov edx, [memVal]",
                "    mov [eax], edx",
                "  }",
                "}",
                "",
                "__kernel void pageInSwap() {",
                "  asm {",
                "    mov eax, [swapSlot]",
                "    out 0x70, eax",
                "    mov eax, [swapFrame]",
                "    out 0x71, eax",
                "    mov eax, 1",
                "    out 0x72, eax",
                "    in eax, 0x73",
                "    mov [swapStatus], eax",
                "  }",
                "}",
                "",
                "__kernel void pageOutSwap() {",
                "  asm {",
                "    mov eax, [swapSlot]",
                "    out 0x70, eax",
                "    mov eax, [swapFrame]",
                "    out 0x71, eax",
                "    mov eax, 2",
                "    out 0x72, eax",
                "    in eax, 0x73",
                "    mov [swapStatus], eax",
                "  }",
                "}",
                "",
                "__kernel void flushTlb() {",
                "  asm {",
                "    mov eax, cr3",
                "    mov cr3, eax",
                "  }",
                "}",
                "",
                "__kernel int acquireFrame() {",
                "  int i = 0;",
                "  while (i < frameCount) {",
                "    if (frameBusy[i] == 0) {",
                "      frameBusy[i] = 1;",
                "      return poolStart + i * 4096;",
                "    }",
                "    i = i + 1;",
                "  }",
                "  evictPage(loadedVp[0], loadedFrame[0]);",
                "  return acquireFrame();",
                "}",
                "",
                "__kernel void evictPage(int vp, int frame) {",
                "  walkVa = vp * 4096;",
                "  walkPage();",
                "  memAddr = walkLeafVa;",
                "  readWordAt();",
                "  int leaf = memVal;",
                "  if ((leaf & 64) != 0) {",
                "    swapSlot = (leaf / 4096) % 1048576;",
                "    swapFrame = frame;",
                "    pageOutSwap();",
                "  }",
                "  memAddr = walkLeafVa;",
                "  memVal = ((leaf / 4096) % 1048576) * 4096 | 512"
                        + " | (leaf & 6);",
                "  writeWordAt();",
                "  frameBusy[(frame - poolStart) / 4096] = 0;",
                "  int i = 0;",
                "  while (i < nLoaded - 1) {",
                "    loadedVp[i] = loadedVp[i + 1];",
                "    loadedFrame[i] = loadedFrame[i + 1];",
                "    i = i + 1;",
                "  }",
                "  nLoaded = nLoaded - 1;",
                "  evictions = evictions + 1;",
                "}",
                "",
                "__interrupt(14) void onFault() {",
                "  int va = readCr2();",
                "  int vp = va / 4096;",
                "  int i = 0;",
                "  while (i < nLoaded) {",
                "    if (loadedVp[i] == vp) {",
                "      return;",
                "    }",
                "    i = i + 1;",
                "  }",
                "  if (frameCount == 0) {",
                "    bootOffset = 0;",
                "    readBoot();",
                "    poolStart = bootVal;",
                "    bootOffset = 4;",
                "    readBoot();",
                "    frameCount = bootVal / 4096;",
                "  }",
                "  faults = faults + 1;",
                "  walkVa = va;",
                "  walkPage();",
                "  memAddr = walkLeafVa;",
                "  readWordAt();",
                "  int leaf = memVal;",
                "  if ((leaf & 1) != 0) {",
                "    return;",
                "  }",
                "  int slot = (leaf / 4096) % 1048576;",
                "  int frame = acquireFrame();",
                "  swapSlot = slot;",
                "  swapFrame = frame;",
                "  pageInSwap();",
                // acquireFrame may have evicted a page, and evictPage
                // reuses the walkVa/walkLeafVa globals; re-walk the
                // faulting page so its own leaf gets the new frame.
                "  walkVa = va;",
                "  walkPage();",
                "  memAddr = walkLeafVa;",
                "  memVal = (frame - (frame % 4096)) | 39;",
                "  writeWordAt();",
                "  loadedVp[nLoaded] = vp;",
                "  loadedFrame[nLoaded] = frame;",
                "  nLoaded = nLoaded + 1;",
                "  frameBusy[(frame - poolStart) / 4096] = 1;",
                "  flushTlb();",
                "}");
        pub.source.sysomat.lang.Loader loader = newPoolLoader();
        loader.load(assemble(generateUser(threePageProgram())));
        pub.source.sysomat.lang.Program moduleProgram =
                assemble(assembleModule(module));
        LoadedKernelModule installedModule = loader.loadKernelModule(moduleProgram);
        SyscUnit moduleUnit = new SyscParser(module).parseUnit();
        SyscAnalyzer.analyze(moduleUnit);
        SyscKernelModules.installInterruptHandlers(loader, moduleUnit,
                installedModule);

        Process first = loader.getKernel().getRunning();
        assertEquals(0, runToEnd(loader, first, 200000));
        assertEquals("O", loader.getConsole().getOutputText(),
                "the guest handler kept the written value across the"
                        + " eviction and reload");
        assertEquals(0, loader.getPageFaultHandler().getServedFaultCount(),
                "the Java strategy never ran");
        assertEquals(4,
                readModuleWord(loader, moduleProgram, "faults"),
                "three data pages plus the reload");
        assertEquals(2,
                readModuleWord(loader, moduleProgram, "evictions"),
                "the third and fourth touch each freed a frame");
        assertEquals(2,
                readModuleWord(loader, moduleProgram, "nLoaded"));
    }
}