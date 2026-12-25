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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Golden event window for execution through a relocated module mapping. */
class KernelModuleGoldenTest {

    @Test
    void relocatedAbsoluteReadHasGoldenEventSequence() throws Exception {
        Assembler assembler = new Assembler();
        Loader loader = new Loader(4 * 1024 * 1024);
        loader.load(assembler.assemble("section .text\nstart:\n    nop"));
        Program image = assembler.assemble(String.join("\n",
                "section .text",
                "org 0xE0000000",
                "entry:",
                "    mov eax, [value]",
                "    ret",
                "section .data",
                "value:",
                "    dd 41"));
        loader.loadKernelModule(image);
        LoadedKernelModule relocated = loader.loadKernelModule(image);
        assertEquals(0xE0002000, relocated.getBaseAddress());
        int entry = relocated.getSymbolAddress("entry");
        int value = relocated.getSymbolAddress("value");
        // Prewarm the translation; the golden window also covers a TLB hit.
        loader.getMmu().translateAddress(value, 0,
                loader.getRegisters().getCr3(), false);

        loader.getRegisters().setCpl(0);
        loader.getRegisters().setEax(0);
        loader.getRegisters().setEip(entry);
        List<String> events = new ArrayList<>();
        loader.getCpu().addCpuListener(event -> events.add(event.describe()));

        loader.getCpu().step();

        assertEquals(41, loader.getRegisters().getEax());
        assertEquals(List.of(
                String.format(Locale.ROOT,
                        "read [%08X] size=4 value=%08X", value, 41),
                "reg EAX 00000000 -> 00000029",
                String.format(Locale.ROOT, "reg EIP %08X -> %08X",
                        entry, entry + 16)), events);
    }
}
