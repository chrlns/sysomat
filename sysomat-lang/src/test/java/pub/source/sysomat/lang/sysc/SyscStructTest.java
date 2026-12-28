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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import pub.source.sysomat.kernel.Process;
import pub.source.sysomat.kernel.ProcessState;
import pub.source.sysomat.lang.Assembler;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.lang.Program;
import pub.source.sysomat.machine.cpu.CpuState;
import org.junit.jupiter.api.Test;

/** Tests for the deliberately small struct and u32 language subset. */
class SyscStructTest {

    private static final int RAM = 4 * 1024 * 1024;

    private final Assembler assembler = new Assembler();

    private static SyscUnit analyze(String source) throws SyscException {
        SyscUnit unit = new SyscParser(source).parseUnit();
        SyscAnalyzer.analyze(unit);
        return unit;
    }

    private static String generate(String source) throws Exception {
        return SyscCodeGenerator.generate(analyze(source));
    }

    private int runForExitCode(String source) throws Exception {
        Program program = assembler.assemble(generate(source));
        Loader loader = new Loader(RAM);
        loader.load(program);
        Process first = loader.getKernel().getRunning();
        for (int i = 0; i < 20000; i++) {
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
        return first.getExitCode();
    }

    @Test
    void computesNaturalLayoutAndFieldOffsets() throws Exception {
        SyscUnit unit = analyze("struct Pair { char tag; int value; };\n"
                + "struct Pair global;\n"
                + "int main() { struct Pair local; return 0; }");
        SyscStruct pair = unit.getStructs().get(0);
        assertEquals(0, pair.getOffset("tag"));
        assertEquals(4, pair.getOffset("value"));
        assertEquals(8, pair.byteSize());
        assertEquals(4, pair.alignment());
        assertEquals(SyscType.Kind.STRUCT, unit.getGlobals().get(0).getType().getKind());
    }

    @Test
    void runsGlobalLocalPointerAndArrayFields() throws Exception {
        String source = String.join("\n",
                "struct Pair { int left; int right; };",
                "struct Pair pair;",
                "struct Pair pairs[2];",
                "int main() {",
                "  struct Pair local;",
                "  pair.left = 40;",
                "  pair.right = 2;",
                "  struct Pair* p = &pair;",
                "  (*p).right = 3;",
                "  local.left = 5;",
                "  pairs[1].left = 7;",
                "  return pair.left + (*p).right + local.left + pairs[1].left;",
                "}");
        assertEquals(55, runForExitCode(source));
    }

    @Test
    void scalesNonPowerOfTwoStructArraysAndEmitsExactZeroData() throws Exception {
        String source = String.join("\n",
                "struct Bytes { char a; char b; char c; char d; char e; };",
                "struct Bytes values[2];",
                "int main() {",
                "  values[1].e = 9;",
                "  return values[1].e;",
                "}");
        String generated = generate(source);
        assertTrue(generated.contains("mov edx, 5"), generated);
        assertTrue(generated.contains("imul ecx, edx"), generated);
        assertTrue(generated.contains("    dd 0, 0\n    db 0, 0"), generated);
        assertEquals(9, runForExitCode(source));
    }

    @Test
    void runsUnsignedDivisionModuloAndComparisonsWithLiterals() throws Exception {
        String source = String.join("\n",
                "int main() {",
                "  u32 a = 4294967295;",
                "  u32 b = 2;",
                "  u32 q = a / 2;",
                "  u32 r = a % 2;",
                "  u32 wrapped = a + 1;",
                "  if (q != 2147483647 || r != 1 || wrapped != 0) { return 1; }",
                "  if (a < b || 1 > b) { return 2; }",
                "  return 0;",
                "}");
        String generated = generate(source);
        assertTrue(generated.contains("div ecx"), generated);
        assertTrue(generated.contains("jae"), generated);
        assertEquals(0, runForExitCode(source));
    }

    @Test
    void runsUnsignedArraysAndPointers() throws Exception {
        String source = String.join("\n",
                "int main() {",
                "  u32 values[2];",
                "  u32* p = values;",
                "  values[0] = 4294967295;",
                "  p[1] = 2;",
                "  u32 q = values[0] / p[1];",
                "  if (q != 2147483647) { return 1; }",
                "  return 0;",
                "}");
        assertEquals(0, runForExitCode(source));
    }

    @Test
    void rejectsMixedU32VariablesAndWholeStructOperations() {
        assertThrows(SyscException.class, () -> analyze(
                "int main() { u32 a = 1; int b = 2; return a + b; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; };\n"
                        + "int main() { struct Pair a; struct Pair b; a = b; return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; };\n"
                        + "int main() { struct Pair a = 1; return 0; }"));
    }

    @Test
    void rejectsUnknownFieldsAndUnsupportedFieldDeclarations() {
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; };\n"
                        + "int main() { struct Pair p; return p.missing; }"));
        assertThrows(SyscException.class, () -> new SyscParser(
                "struct Bad { int values[2]; };").parseUnit());
        assertThrows(SyscException.class, () -> new SyscParser(
                "struct Bad { struct Pair value; };").parseUnit());
    }

    @Test
    void runsLocalStructArraysAndPointerParameters() throws Exception {
        String source = String.join("\n",
                "struct Pair { int left; int right; };",
                "struct Pair* update(struct Pair* p) {",
                "  (*p).left = (*p).left + 1;",
                "  return p;",
                "}",
                "int main() {",
                "  struct Pair pairs[2];",
                "  pairs[0].left = 10;",
                "  pairs[0].right = 20;",
                "  pairs[1].left = 30;",
                "  pairs[1].right = 40;",
                "  struct Pair* p = &pairs[1];",
                "  struct Pair* q = update(p);",
                "  struct Pair* alias = &*q;",
                "  return (*alias).right + pairs[0].right;",
                "}");
        assertEquals(60, runForExitCode(source));
    }

    @Test
    void alignsGlobalStructsAfterOddSizedData() throws Exception {
        String source = String.join("\n",
                "struct Pair { int left; int right; };",
                "char tag = 7;",
                "struct Pair pair;",
                "struct Pair pairs[2];",
                "int main() {",
                "  pair.left = 40;",
                "  pair.right = 2;",
                "  pairs[1].left = 7;",
                "  return tag + pair.left + pair.right + pairs[1].left;",
                "}");
        String generated = generate(source);
        assertTrue(generated.contains(
                "tag:\n    db 7\n    db 0, 0, 0\npair:\n"), generated);
        assertTrue(generated.contains(
                "pair:\n    dd 0, 0\npairs:\n    dd 0, 0, 0, 0\n"), generated);
        assertEquals(56, runForExitCode(source));
    }

    @Test
    void runsPointerAndCharFields() throws Exception {
        String source = String.join("\n",
                "struct Pair { char tag; int value; };",
                "struct Node { struct Pair* pair; u32 count; };",
                "struct Node node;",
                "int main() {",
                "  struct Pair pair;",
                "  pair.tag = 7;",
                "  pair.value = 40;",
                "  node.pair = &pair;",
                "  node.count = 2;",
                "  (*node.pair).value = (*node.pair).value + 2;",
                "  if (node.count != 2) { return 1; }",
                "  return (*node.pair).tag + (*node.pair).value;",
                "}");
        assertEquals(49, runForExitCode(source));
    }

    @Test
    void rejectsArrayInitializersAndInvalidIndexOrPointerOperations() {
        assertThrows(SyscException.class, () -> analyze(
                "int a[2] = 1; int main() { return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "int main() { int a[2] = 1; return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "int main() { int a[2]; u32 i = 1; return a[i]; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; }; int main() {"
                        + " struct Pair* p; u32 i = 1; struct Pair* q = p + i; return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; }; int main() {"
                        + " struct Pair* p; int n = 1; return n - p; }"));
    }

    @Test
    void rejectsOversizedArrayBoundsAndWholeStructSignatures() {
        assertThrows(SyscException.class, () -> new SyscParser(
                "int a[2147483648]; int main() { return 0; }").parseUnit());
        assertThrows(SyscException.class, () -> new SyscParser(
                "int main() { int a[2147483648]; return 0; }").parseUnit());
        assertThrows(SyscException.class, () -> new SyscParser(
                "int main() { return 999999999999999999999999; }").parseUnit());
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; }; struct Pair values[1073741824];"
                        + " int main() { return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; }; struct Pair f() { return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; }; int f(struct Pair p) { return 0; }"));
        assertThrows(SyscException.class, () -> analyze(
                "struct Pair { int x; }; struct Bad { struct Pair value; };"
                        + " int main() { return 0; }"));
    }
}
