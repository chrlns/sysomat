# Sys-O-Mat

[![License: EUPL-1.2](https://img.shields.io/badge/License-EUPL--1.2-blue.svg)](LICENCE)

Sys-O-Mat is an interactive operating-system internals simulator for teaching
purposes. A simulated computer (processor with
MMU, memory, and devices) is the shared foundation for learning modules on
memory management, scheduling, and synchronisation. An optional user-shared
page supports deterministic `XCHG`-based locks, cooperative compare-and-swap,
and SysC semaphores.

Students write programs in the learning language **SysC** or assembler, inspect the
generated assembler code, and observe and manipulate the machine and the
operating system step by step — via instruction stepping and views for
registers, memory, page tables, and devices.

The software is a didactic playground and provides
no exercise or grading features.

### Simulated processor

The current teaching CPU is **Teneon T386-SX**, a simplified educational
80386-class machine, not an original Intel product. The processor family is
**Teneon**; model numbers follow historical counterparts (T86, T286, T386).
The `-SX` suffix marks a reduced/simplified variant, while `-DX` marks a
full/realistic variant for future models.

### Modules

| Module | Content |
|---|---|
| `sysomat-core` | Machine and default operating system, headless, pure Java |
| `sysomat-lang` | Assembler, loader, SysC compiler |
| `sysomat-web` | Static browser UI and TeaVM JavaScript adapter (issue #101, staged) |
| `sysomat-ui` | Swing user interface, thin layer over core and lang |
| `sysomat-dist` | Fat JAR and start scripts |

### Build and run

Requirements: JDK 25 or newer, Maven 3.9 or newer.

```sh
mvn -q verify                                # full build
mvn -q verify -Pteavm                        # full build + TeaVM translation check (core/lang)
mvn -q -pl sysomat-core -am test             # test the kernel
sysomat-web/scripts/run-demo.sh              # assemble the browser demo
java -jar sysomat-dist/target/sysomat.jar    # start the Swing application
```

### Examples

Several executable assembler and SysC examples with expected end states are
available in [`examples/`](examples/README.md). The bilingual overview there
also contains the Maven command that verifies every example end to end.

### User manual

The bilingual modular manual contains the overview, getting started,
user-interface, and dedicated SysC reference pages:

- [German as Markdown](docs/user-manual/index.md) /
  [HTML](docs/user-manual/index.html)
- [English as Markdown](docs/user-manual/index-en.md) /
  [HTML](docs/user-manual/index-en.html)

The dedicated SysC reference is available as
[German Markdown](docs/user-manual/sysc-reference.md) /
[HTML](docs/user-manual/sysc-reference.html) and
[English Markdown](docs/user-manual/sysc-reference-en.md) /
[HTML](docs/user-manual/sysc-reference-en.html).

The complete previous manuals remain available as legacy references:
[German](docs/user-manual/user-manual.md) /
[English](docs/user-manual/user-manual-en.md).

### Developer documentation

- [AGENTS.md](AGENTS.md): architecture, constraints, and working rules
- [Documentation overview](docs/README.md): layout of `docs/`
- [Teneon T386-SX Programmer's Reference Manual](docs/t386-sx-prm/README.md):
  LaTeX sources of the CPU reference manual (build with `lualatex`)
- [Original Intel 80386 manuals](docs/references/README.md): reference
  material for ISA decisions (PDF and extracted plain text)
- [ISA reference](docs/ISA.md): binding T386-SX instruction set specification
- [GUI smoke tests](docs/gui-smoke-tests.md): reproducible headless/Xvfb main-window checks
- [GitHub Issues](https://github.com/chrlns/sysomat/issues): current tasks, acceptance criteria, and open questions

### Future ideas and open design questions (not in the current implementation backlog)

The following ideas are intentionally postponed and require requester
confirmation before implementation:

- **Teneon T386-DX:** a correctly simulated 80386 as a second `Cpu`
  implementation, including its original instruction encoding,
  segmentation, GDT, TSS, gate format, `esi`/`edi`, and complete registers
  and flags.
- **Teneon T586-SX (pipelined, Pentium-class):** a pipelined variant as a
  further `Cpu` implementation behind the existing `machine.cpu.Cpu`
  interface, modelled on the Pentium/Pentium Pro (the 80386 has no
  pipeline; the 80486 introduced the first one). Starting point: a simple
  in-order pipeline (IF/ID/EX/MEM/WB) with hazard visualisation (stalls,
  load-use, branch delay, forwarding) in both UIs, later superscalar or
  out-of-order à la Pentium Pro/OoOpsie. The motivation is didactic:
  pipelining makes the precise-exception and interrupt-acceptance
  guarantees that the kernel's trap-frame model relies on visible and
  explainable.
- **OS lifecycle cleanup:** extend the Java `PageFaultHandler` with
  `onProcessExit(cr3)` to deregister terminated address spaces and release
  their frames instead of keeping them occupied until eviction.
- **Memory-efficient snapshots:** stream RAM snapshots instead of using
  `ByteArrayOutputStream` with multiple copies; this avoids the high heap
  requirement observed with 256 MiB of simulated RAM.
- **Read-only Java source view:** optionally show the default operating-system
  components as read-only Java source in addition to their active
  implementation and configuration.
- **SysC language clarifications:** comments and escape sequences, richer
  global initializers, return-path analysis, and grammar for `for`
  initializers remain open design questions.
- **Assembler/ISA alignment:** `movzx`/`movsx` with `word` register sources
  and base-register/kernel `org` syntax need alignment and documentation.
- **Core observation and loader limitations:** fixed IDT/park-page addresses,
  kernel register writes outside the CPU event stream, the single-process
  loader API, and finer timing attribution remain candidates for later
  refinement.
- **Fault-injection and editor semantics:** TLB fault-injection behavior and
  page-table tree invalidation while editing remain conservative interim
  decisions.

### License

European Union Public Licence (EUPL) v1.2, see [LICENCE](LICENCE).

### Note on AI Coding

This software is created using generative AI coding tools but under
human direction. For the most part, *Mistral 5 Nano* and
*Qwen4-35B-A3B* were used, running on a MacBook powered by solar energy.

