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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.Segment;
import pub.source.sysomat.machine.cpu.CpuState;

/** Headless, read-only snapshots of synchronization state and metadata. */
final class SynchronizationModel {

    private static final String PROCESS_COUNT = "syncProcessCount";
    private static final String WAIT_FOR = "syncWaitFor";
    private static final int MAX_OBSERVED_PROCESSES = 64;
    private static final int MAX_BANK_RESOURCES = 8;

    private Loader loader;
    private Snapshot snapshot;

    SynchronizationModel(Loader loader) {
        setLoader(loader);
    }

    void setLoader(Loader loader) {
        if (loader == null) {
            throw new IllegalArgumentException("loader must not be null");
        }
        this.loader = loader;
        refresh();
    }

    Loader getLoader() {
        return loader;
    }

    Snapshot refresh() {
        snapshot = capture(loader);
        return snapshot;
    }

    Snapshot getSnapshot() {
        return snapshot;
    }

    private static Snapshot capture(Loader loader) {
        SharedLayout layout = SharedLayout.find(loader);
        List<Process> processList = loader.getKernel().getTable().getAll();
        List<WaitRow> waits = captureWaits(loader, layout);
        List<Integer> cycle = findCycle(waits);
        List<ProcessRow> processes = new ArrayList<>(processList.size());
        Process running = loader.getKernel().getRunning();
        for (Process process : processList) {
            int waitFor = waitTarget(waits, process.getPid());
            int eip = process == running
                    ? loader.getRegisters().getEip()
                    : process.getContext().getEip();
            processes.add(new ProcessRow(process.getPid(), process.getState(),
                    eip, waitFor, process.getExitCode(),
                    process.getFaultVector()));
        }
        return new Snapshot(loader.getCpu().getState(),
                loader.getCpu().getLogicalTime(),
                loader.getSharedUserFrame(),
                layout == null ? 0 : layout.size,
                layout != null,
                captureWords(loader, layout), processes, waits, cycle,
                captureBanker(loader, layout));
    }

    private static List<WordRow> captureWords(Loader loader,
            SharedLayout layout) {
        if (layout == null) {
            return List.of();
        }
        List<WordRow> rows = new ArrayList<>();
        int symbolIndex = 0;
        for (int offset = 0; offset < layout.size; offset += 4) {
            int address = Loader.SHARED_VA + offset;
            while (symbolIndex < layout.symbols.size()
                    && layout.symbols.get(symbolIndex).address <= address) {
                symbolIndex++;
            }
            String label = "";
            if (symbolIndex > 0) {
                Symbol symbol = layout.symbols.get(symbolIndex - 1);
                int delta = address - symbol.address;
                label = delta == 0 ? symbol.name
                        : symbol.name + "+" + delta;
            }
            rows.add(new WordRow(offset, address, label,
                    readWord(loader, layout, offset)));
        }
        return List.copyOf(rows);
    }

    private static List<WaitRow> captureWaits(Loader loader,
            SharedLayout layout) {
        if (layout == null) {
            return List.of();
        }
        int countOffset = layout.offset(PROCESS_COUNT);
        int waitsOffset = layout.offset(WAIT_FOR);
        if (!layout.contains(countOffset, 4)
                || !layout.contains(waitsOffset, 4)) {
            return List.of();
        }
        int count = readWord(loader, layout, countOffset);
        if (count < 1 || count > MAX_OBSERVED_PROCESSES
                || !layout.contains(waitsOffset, count * 4)) {
            return List.of();
        }
        List<WaitRow> rows = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            rows.add(new WaitRow(index + 1,
                    readWord(loader, layout, waitsOffset + index * 4)));
        }
        return List.copyOf(rows);
    }

    private static int waitTarget(List<WaitRow> waits, int pid) {
        if (pid >= 1 && pid <= waits.size()) {
            return waits.get(pid - 1).targetPid;
        }
        return 0;
    }

    private static List<Integer> findCycle(List<WaitRow> waits) {
        for (int start = 1; start <= waits.size(); start++) {
            List<Integer> path = new ArrayList<>();
            int current = start;
            while (current >= 1 && current <= waits.size()
                    && !path.contains(current)) {
                path.add(current);
                current = waits.get(current - 1).targetPid;
            }
            int cycleStart = path.indexOf(current);
            if (cycleStart >= 0) {
                return List.copyOf(path.subList(cycleStart, path.size()));
            }
        }
        return List.of();
    }

    private static BankerSnapshot captureBanker(Loader loader,
            SharedLayout layout) {
        if (layout == null) {
            return null;
        }
        String[] required = {"bankProcessCount", "bankResourceCount",
                "bankAvailable", "bankWork", "bankMaximum",
                "bankAllocation", "bankNeed", "bankFinish", "bankSafe",
                "bankSafeLength", "bankSafeResult"};
        for (String symbol : required) {
            if (!layout.contains(layout.offset(symbol), 4)) {
                return null;
            }
        }
        int processCount = readWord(loader, layout,
                layout.offset("bankProcessCount"));
        int resourceCount = readWord(loader, layout,
                layout.offset("bankResourceCount"));
        if (processCount < 1 || processCount > MAX_OBSERVED_PROCESSES
                || resourceCount < 1 || resourceCount > MAX_BANK_RESOURCES) {
            return null;
        }
        int matrixBytes;
        try {
            matrixBytes = Math.multiplyExact(processCount, resourceCount) * 4;
        } catch (ArithmeticException exception) {
            return null;
        }
        String[] matrices = {"bankAvailable", "bankWork", "bankMaximum",
                "bankAllocation", "bankNeed"};
        for (String matrix : matrices) {
            int bytes = matrix.equals("bankAvailable")
                    || matrix.equals("bankWork")
                    ? resourceCount * 4 : matrixBytes;
            if (!layout.contains(layout.offset(matrix), bytes)) {
                return null;
            }
        }
        if (!layout.contains(layout.offset("bankFinish"), processCount * 4)
                || !layout.contains(layout.offset("bankSafe"),
                        processCount * 4)) {
            return null;
        }
        List<Integer> available = readVector(loader, layout,
                "bankAvailable", resourceCount);
        List<Integer> work = readVector(loader, layout, "bankWork",
                resourceCount);
        List<List<Integer>> maximum = readMatrix(loader, layout,
                "bankMaximum", processCount, resourceCount);
        List<List<Integer>> allocation = readMatrix(loader, layout,
                "bankAllocation", processCount, resourceCount);
        List<List<Integer>> need = readMatrix(loader, layout, "bankNeed",
                processCount, resourceCount);
        List<Integer> finish = readVector(loader, layout, "bankFinish",
                processCount);
        int safeLength = readWord(loader, layout,
                layout.offset("bankSafeLength"));
        int safeResult = readWord(loader, layout,
                layout.offset("bankSafeResult"));
        int storedSafe = Math.max(0, Math.min(safeLength, processCount));
        List<Integer> safe = readVector(loader, layout, "bankSafe",
                storedSafe);
        return new BankerSnapshot(processCount, resourceCount, available,
                work, maximum, allocation, need, finish, safe, safeLength,
                safeResult);
    }

    private static List<Integer> readVector(Loader loader,
            SharedLayout layout, String symbol, int count) {
        int offset = layout.offset(symbol);
        List<Integer> values = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            values.add(readWord(loader, layout, offset + index * 4));
        }
        return List.copyOf(values);
    }

    private static List<List<Integer>> readMatrix(Loader loader,
            SharedLayout layout, String symbol, int rows, int columns) {
        int offset = layout.offset(symbol);
        List<List<Integer>> matrix = new ArrayList<>(rows);
        for (int row = 0; row < rows; row++) {
            List<Integer> values = new ArrayList<>(columns);
            for (int column = 0; column < columns; column++) {
                values.add(readWord(loader, layout,
                        offset + (row * columns + column) * 4));
            }
            matrix.add(List.copyOf(values));
        }
        return List.copyOf(matrix);
    }

    private static int readWord(Loader loader, SharedLayout layout,
            int offset) {
        int value = 0;
        for (int index = 0; index < 4 && offset + index < layout.size;
                index++) {
            value |= (loader.getMemory().readByte(
                    layout.frame + offset + index) & 0xFF) << (8 * index);
        }
        return value;
    }

    static final class Snapshot {
        private final CpuState cpuState;
        private final long logicalTime;
        private final int sharedFrame;
        private final int sharedSize;
        private final boolean metadataPresent;
        private final List<WordRow> words;
        private final List<ProcessRow> processes;
        private final List<WaitRow> waits;
        private final List<Integer> waitCycle;
        private final BankerSnapshot banker;

        private Snapshot(CpuState cpuState, long logicalTime, int sharedFrame,
                int sharedSize, boolean metadataPresent, List<WordRow> words,
                List<ProcessRow> processes, List<WaitRow> waits,
                List<Integer> waitCycle, BankerSnapshot banker) {
            this.cpuState = cpuState;
            this.logicalTime = logicalTime;
            this.sharedFrame = sharedFrame;
            this.sharedSize = sharedSize;
            this.metadataPresent = metadataPresent;
            this.words = List.copyOf(words);
            this.processes = List.copyOf(processes);
            this.waits = List.copyOf(waits);
            this.waitCycle = List.copyOf(waitCycle);
            this.banker = banker;
        }

        CpuState getCpuState() {
            return cpuState;
        }

        long getLogicalTime() {
            return logicalTime;
        }

        int getSharedFrame() {
            return sharedFrame;
        }

        int getSharedSize() {
            return sharedSize;
        }

        boolean isMetadataPresent() {
            return metadataPresent;
        }

        List<WordRow> getWords() {
            return words;
        }

        List<ProcessRow> getProcesses() {
            return processes;
        }

        List<WaitRow> getWaits() {
            return waits;
        }

        List<Integer> getWaitCycle() {
            return waitCycle;
        }

        BankerSnapshot getBanker() {
            return banker;
        }
    }

    static final class ProcessRow {
        private final int pid;
        private final ProcessState state;
        private final int eip;
        private final int waitFor;
        private final int exitCode;
        private final int faultVector;

        private ProcessRow(int pid, ProcessState state, int eip, int waitFor,
                int exitCode, int faultVector) {
            this.pid = pid;
            this.state = state;
            this.eip = eip;
            this.waitFor = waitFor;
            this.exitCode = exitCode;
            this.faultVector = faultVector;
        }

        int getPid() {
            return pid;
        }

        ProcessState getState() {
            return state;
        }

        int getEip() {
            return eip;
        }

        int getWaitFor() {
            return waitFor;
        }

        int getExitCode() {
            return exitCode;
        }

        int getFaultVector() {
            return faultVector;
        }
    }

    static final class WordRow {
        private final int offset;
        private final int address;
        private final String symbol;
        private final int value;

        private WordRow(int offset, int address, String symbol, int value) {
            this.offset = offset;
            this.address = address;
            this.symbol = symbol;
            this.value = value;
        }

        int getOffset() {
            return offset;
        }

        int getAddress() {
            return address;
        }

        String getSymbol() {
            return symbol;
        }

        int getValue() {
            return value;
        }
    }

    static final class WaitRow {
        private final int pid;
        private final int targetPid;

        private WaitRow(int pid, int targetPid) {
            this.pid = pid;
            this.targetPid = targetPid;
        }

        int getPid() {
            return pid;
        }

        int getTargetPid() {
            return targetPid;
        }
    }

    static final class BankerSnapshot {
        private final int processCount;
        private final int resourceCount;
        private final List<Integer> available;
        private final List<Integer> work;
        private final List<List<Integer>> maximum;
        private final List<List<Integer>> allocation;
        private final List<List<Integer>> need;
        private final List<Integer> finish;
        private final List<Integer> safe;
        private final int safeLength;
        private final int safeResult;

        private BankerSnapshot(int processCount, int resourceCount,
                List<Integer> available, List<Integer> work,
                List<List<Integer>> maximum, List<List<Integer>> allocation,
                List<List<Integer>> need, List<Integer> finish,
                List<Integer> safe, int safeLength, int safeResult) {
            this.processCount = processCount;
            this.resourceCount = resourceCount;
            this.available = List.copyOf(available);
            this.work = List.copyOf(work);
            this.maximum = copyMatrix(maximum);
            this.allocation = copyMatrix(allocation);
            this.need = copyMatrix(need);
            this.finish = List.copyOf(finish);
            this.safe = List.copyOf(safe);
            this.safeLength = safeLength;
            this.safeResult = safeResult;
        }

        private static List<List<Integer>> copyMatrix(
                List<List<Integer>> matrix) {
            List<List<Integer>> copy = new ArrayList<>(matrix.size());
            for (List<Integer> row : matrix) {
                copy.add(List.copyOf(row));
            }
            return List.copyOf(copy);
        }

        int getProcessCount() {
            return processCount;
        }

        int getResourceCount() {
            return resourceCount;
        }

        List<Integer> getAvailable() {
            return available;
        }

        List<Integer> getWork() {
            return work;
        }

        List<List<Integer>> getMaximum() {
            return maximum;
        }

        List<List<Integer>> getAllocation() {
            return allocation;
        }

        List<List<Integer>> getNeed() {
            return need;
        }

        List<Integer> getFinish() {
            return finish;
        }

        List<Integer> getSafe() {
            return safe;
        }

        int getSafeLength() {
            return safeLength;
        }

        int getSafeResult() {
            return safeResult;
        }
    }

    private static final class SharedLayout {
        private final int frame;
        private final int size;
        private final Program program;
        private final List<Symbol> symbols;

        private SharedLayout(int frame, int size, Program program) {
            this.frame = frame;
            this.size = size;
            this.program = program;
            List<Symbol> sharedSymbols = new ArrayList<>();
            long base = Integer.toUnsignedLong(Loader.SHARED_VA);
            for (var entry : program.getSymbols().entrySet()) {
                long address = Integer.toUnsignedLong(entry.getValue());
                if (address >= base && address - base < size) {
                    sharedSymbols.add(new Symbol(entry.getKey(),
                            entry.getValue()));
                }
            }
            sharedSymbols.sort(Comparator.comparingInt((Symbol symbol) ->
                    symbol.address).thenComparing(symbol -> symbol.name));
            symbols = List.copyOf(sharedSymbols);
        }

        private static SharedLayout find(Loader loader) {
            if (loader.getSharedUserFrame() < 0) {
                return null;
            }
            for (Program program : loader.getRetainedPrograms()) {
                for (Segment segment : program.getSegments()) {
                    if ((segment.getFlags() & Segment.FLAG_SHARED) != 0) {
                        return new SharedLayout(loader.getSharedUserFrame(),
                                segment.getSize(), program);
                    }
                }
            }
            return null;
        }

        private int offset(String symbol) {
            Integer address = program.getSymbols().get(symbol);
            if (address == null) {
                return -1;
            }
            long offset = Integer.toUnsignedLong(address)
                    - Integer.toUnsignedLong(Loader.SHARED_VA);
            return offset < 0 || offset >= size ? -1 : (int) offset;
        }

        private boolean contains(int offset, int bytes) {
            return offset >= 0 && bytes >= 0 && offset <= size - bytes;
        }
    }

    private static final class Symbol {
        private final String name;
        private final int address;

        private Symbol(String name, int address) {
            this.name = name;
            this.address = address;
        }
    }
}
