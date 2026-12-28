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
package pub.source.sysomat.lang.teavm;

import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.BinaryFormat;
import pub.source.sysomat.lang.Disassembler;
import pub.source.sysomat.lang.Listing;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.lang.Segment;
import pub.source.sysomat.lang.sysc.SyscAnalyzer;
import pub.source.sysomat.lang.sysc.SyscCodeGenerator;
import pub.source.sysomat.lang.sysc.SyscException;
import pub.source.sysomat.lang.sysc.SyscParser;
import pub.source.sysomat.lang.sysc.SyscUnit;

/**
 * TeaVM translation entry point for {@code sysomat-lang}.
 *
 * <p>This class exists solely to prove that the lang module (assembler,
 * loader, SysC compiler) can be translated to JavaScript with TeaVM
 * (Apache 2.0) without modifications (AGENTS.md section 3.2, issue #25).
 * It assembles a small program, serializes and deserializes it with the
 * binary format, disassembles it, compiles a small SysC unit, and boots
 * the machine through the {@link Loader}. The TeaVM Maven plugin
 * compiles this class when the {@code teavm} profile is active; the
 * generated JavaScript is a build artifact and not part of the
 * application.</p>
 *
 * <p>The class deliberately uses only APIs that are available in the
 * TeaVM class library: no file or network access, no threads, no
 * reflection, no AWT/Swing.</p>
 */
public final class LangTeaVmEntry {

    private LangTeaVmEntry() {
    }

    /**
     * Entry point exercised by the TeaVM translator.
     *
     * @param args ignored
     */
    public static void main(String[] args) {
        try {
            Assembler assembler = new Assembler();
            Program program = assembler.assemble(String.join("\n",
                    "section .text",
                    "start:",
                    "    nop",
                    "    int 0x80"));

            byte[] image = BinaryFormat.write(program);
            Program restored = BinaryFormat.read(image);

            Segment textSegment = restored.getSegment(".text");
            Listing listing = textSegment != null
                    ? Disassembler.disassembleCode(textSegment, restored.getSymbols())
                    : Listing.empty();

            SyscParser parser = new SyscParser("int main() { return 0; }");
            SyscUnit unit = parser.parseUnit();
            SyscAnalyzer.analyze(unit);
            String syscAsm = SyscCodeGenerator.generate(unit);

            Loader loader = new Loader(1024 * 1024);
            loader.load(program);
            loader.getCpu().run(16);

            if (listing == null || syscAsm == null) {
                throw new IllegalStateException("lang wiring failed");
            }
        } catch (AssemblerException | SyscException e) {
            throw new IllegalStateException("lang translation exercise failed", e);
        }
    }
}
