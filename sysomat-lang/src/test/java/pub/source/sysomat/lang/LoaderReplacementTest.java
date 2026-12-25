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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.kernel.BootInfo;
import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ReplacementStrategy;
import pub.source.sysomat.machine.cpu.CpuState;
import pub.source.sysomat.machine.mmu.Mmu;

/** Tests for explicit frame-pool reconfiguration (task T8.2). */
class LoaderReplacementTest {

    @Test
    void rebuildChangesGeometryAndRetainsProcessOrder()
            throws Exception {
        Loader original = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        Program program = new Assembler().assemble(String.join("\n",
                "section .text",
                "start:",
                "    mov eax, [value]",
                "    int 0x80",
                "section .data",
                "value:",
                "    dd 7"));
        original.load(program);
        original.createProcess(program);

        Loader rebuilt = original.rebuildWithFramePool(3,
                ReplacementStrategy.FIFO);

        assertNotSame(original, rebuilt);
        assertEquals(2, original.getFramePool().getCapacity());
        assertEquals(3, rebuilt.getFramePool().getCapacity());
        assertEquals(ReplacementStrategy.FIFO,
                rebuilt.getPageFaultHandler().getReplacementStrategy());
        assertEquals(2, rebuilt.getKernel().getTable().size());
        assertEquals(1, rebuilt.getKernel().getRunning().getPid());
        assertEquals(2, rebuilt.getKernel().getTable().getAll().get(1).getPid());
        for (pub.source.sysomat.kernel.Process process
                : rebuilt.getKernel().getTable().getAll()) {
            assertEquals(-1, rebuilt.getPageFaultHandler().getFrameOf(
                    process.getContext().getCr3(), 0x401),
                    "each address space has its own swapped data page");
        }
    }

    @Test
    void realMmuReferenceStringMatchesFifoCounts() throws Exception {
        assertEquals(9, runRealReferenceMachine(3));
        assertEquals(10, runRealReferenceMachine(4));
    }

    private static long runRealReferenceMachine(int frames) throws Exception {
        int[] references = {1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5};
        StringBuilder source = new StringBuilder("section .text\nstart:\n");
        for (int page : references) {
            source.append("    mov eax, [p").append(page).append("]\n");
        }
        source.append("    mov eax, 1\n"
                + "    xor ebx, ebx\n"
                + "    int 0x80\n"
                + "section .data\n");
        for (int page = 1; page <= 5; page++) {
            if (page > 1) {
                source.append("org 0x")
                        .append(Integer.toHexString(0x401000
                                + (page - 1) * Mmu.PAGE_SIZE))
                        .append('\n');
            }
            source.append('p').append(page).append(":\n"
                    + "    dd ").append(page).append('\n');
        }
        Loader loader = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, frames * Mmu.PAGE_SIZE);
        loader.load(new Assembler().assemble(source.toString()));
        Process process = loader.getKernel().getRunning();

        loader.getCpu().run(2000);

        assertEquals(CpuState.STOPPED, loader.getCpu().getState());
        assertEquals(0, process.getExitCode());
        assertEquals(0, process.getFaultVector());
        return loader.getPageFaultHandler().getPageFaultCount();
    }

    @Test
    void rebuildValidatesConfigurationAndRetainedPrograms() throws Exception {
        Loader loader = new Loader(2 * 1024 * 1024, 1024,
                BootInfo.DEFAULT_MAX_PROCESSES, 2 * Mmu.PAGE_SIZE);
        Program program = new Assembler().assemble("section .text\n"
                + "start:\n    int 0x80\n");
        loader.load(program);
        assertThrows(IllegalArgumentException.class,
                () -> loader.rebuildWithFramePool(0, ReplacementStrategy.FIFO));
        assertThrows(IllegalArgumentException.class,
                () -> loader.rebuildWithFramePool(2, null));

        Loader restored = MachineSnapshot.restore(MachineSnapshot.save(loader));
        assertThrows(IllegalStateException.class,
                () -> restored.rebuildWithFramePool(2, ReplacementStrategy.FIFO),
                "a restored snapshot has no retained Program objects");
    }
}
