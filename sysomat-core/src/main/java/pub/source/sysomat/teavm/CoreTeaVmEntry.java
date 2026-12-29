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
package pub.source.sysomat.teavm;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.kernel.Kernel;
import pub.source.sysomat.kernel.ProcessTable;
import pub.source.sysomat.machine.EventLog;
import pub.source.sysomat.machine.PhysicalMemory;
import pub.source.sysomat.machine.cpu.Registers;
import pub.source.sysomat.machine.cpu.T386SxCpu;
import pub.source.sysomat.machine.devices.ConsoleDevice;
import pub.source.sysomat.machine.devices.DeviceBus;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.devices.KeyboardDevice;
import pub.source.sysomat.machine.devices.SwapDevice;
import pub.source.sysomat.machine.devices.TimerDevice;
import pub.source.sysomat.machine.mmu.Mmu;
import pub.source.sysomat.machine.mmu.MmuBus;
import pub.source.sysomat.machine.mmu.Tlb;
import pub.source.sysomat.scheduler.RoundRobinScheduler;
import pub.source.sysomat.stats.ProcessTimingTracker;

/**
 * TeaVM translation entry point for {@code sysomat-core}.
 *
 * <p>This class exists solely to prove that the headless core module can
 * be translated to JavaScript with TeaVM (Apache 2.0) without
 * modifications (AGENTS.md section 3.2, issue #25). It wires together the
 * central machine components — physical memory, CPU, MMU, device space,
 * devices, and the default kernel — and executes a few instruction
 * steps. The TeaVM Maven plugin compiles this class when the
 * {@code teavm} profile is active; the generated JavaScript is a build
 * artifact and not part of the application.</p>
 *
 * <p>The class deliberately uses only APIs that are available in the
 * TeaVM class library: no file or network access, no threads, no
 * reflection, no AWT/Swing.</p>
 */
public final class CoreTeaVmEntry {

    private CoreTeaVmEntry() {
    }

    /**
     * Entry point exercised by the TeaVM translator.
     *
     * @param args ignored
     */
    public static void main(String[] args) {
        int ramSize = PhysicalMemory.DEFAULT_SIZE;
        PhysicalMemory memory = new PhysicalMemory(ramSize);
        DeviceSpace deviceSpace = new DeviceSpace();
        TimerDevice timer = new TimerDevice();
        ConsoleDevice console = new ConsoleDevice();
        KeyboardDevice keyboard = new KeyboardDevice();
        SwapDevice swap = new SwapDevice(64, memory);
        deviceSpace.addDevice(timer);
        deviceSpace.addDevice(console);
        deviceSpace.addDevice(keyboard);
        deviceSpace.addDevice(swap);

        Registers registers = new Registers();
        DeviceBus deviceBus = new DeviceBus(memory, deviceSpace);
        MmuBus mmuBus = new MmuBus(deviceBus, registers);
        T386SxCpu cpu = new T386SxCpu(mmuBus, deviceSpace, registers);
        cpu.setTlb(mmuBus.getMmu().getTlb());

        Mmu mmu = mmuBus.getMmu();
        Tlb tlb = mmu.getTlb();
        EventLog log = new EventLog();
        BootInfo bootInfo = new BootInfo(memory);
        ProcessTable table = new ProcessTable(BootInfo.DEFAULT_MAX_PROCESSES);
        FramePool pool = new FramePool(0x10000, 16);
        ProcessTimingTracker timing = new ProcessTimingTracker();
        RoundRobinScheduler scheduler = new RoundRobinScheduler();

        Kernel kernel = new Kernel(registers, memory, mmu, cpu, console,
                scheduler, 0x10000, ramSize - 0x10000, 64,
                BootInfo.DEFAULT_MAX_PROCESSES);

        registers.setEip(0x1000);
        for (int i = 0; i < 4; i++) {
            cpu.step();
        }

        if (kernel == null || log == null || bootInfo == null || table == null
                || pool == null || timing == null || tlb == null) {
            throw new IllegalStateException("machine wiring failed");
        }
    }
}
