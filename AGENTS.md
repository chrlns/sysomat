# AGENTS.md: Sys-O-Mat

This file is addressed to coding agents (primarily Mistral Vibe) working in this repository. It is binding. Current tasks and acceptance criteria are tracked in GitHub Issues; read the open issues at the beginning of every session. Future ideas that are not in the current implementation backlog are listed in `README.md`.

## 1. Project overview

Sys-O-Mat (package root `pub.source.sysomat`) is an interactive simulator for operating-system internals for teaching at HAW Hamburg (bachelor and master). The software is a didactic playground: guided exercises are created outside the software through worksheets by the instructors. The software itself provides no exercise or grading functions.

A simulated computer (processor with MMU, memory, and devices) is the common foundation for learning modules (memory management, scheduling, and synchronisation). Students write programs in the learning language SysC, inspect the generated assembler, and observe and manipulate the machine and operating system step by step.

## 2. Fixed constraints

1. License: European Union Public Licence (EUPL) v1.2. Every Java source file starts with the license header.
2. User interface: Swing. Visible texts are exclusively bilingual German/English through resource bundles (`src/main/resources/i18n`).
   Exception: The event log protocol (EXTERNAL entries such as "run", "pause", "TLB flush", "breakpoint %08X") is intentionally untranslated technical text. These are deterministic protocol strings, not UI labels.
3. No user accounts, no server component, no telemetry. Entirely client-side.
4. No proprietary dependencies and no runtime that ties the project to a vendor (CheerpJ is explicitly not intended).
5. The product name is consistently **Sys-O-Mat**.

## 3. Architecture

### 3.1 Modules

```
sysomat-core : machine and default operating system, headless, pure Java
sysomat-lang : assembler, loader, SysC compiler (depends only on core)
sysomat-ui   : Swing user interface, thin layer over core and lang
sysomat-web  : browser adapter (TeaVM 0.17.1 WasmGC, issue #101)
sysomat-dist : fat JAR and start scripts
```

`sysomat-teavm-bench` is a standalone benchmark spike, excluded from
the Maven reactor and CI (see `docs/teavm.md`).

Core packages: `machine`, `machine.cpu`, `machine.mmu`, `machine.devices`, `machine.interrupts`, `kernel`, `scheduler`, `stats`; in `sysomat-lang`: `lang`, `lang.sysc`, `lang.teavm`; in `sysomat-web`: `web`, `web.teavm`.

### 3.2 Strict layers

`sysomat-core` and `sysomat-lang` are translatable with TeaVM (Apache 2.0) without modifications; the translation is verified by the `teavm` Maven profile (`mvn -q verify -Pteavm`, see `docs/teavm.md`). The following are forbidden there:

- `java.awt`, `javax.swing`, `javafx.*`
- `java.io.File`, `java.nio.file`, `java.net`
- `Thread`, `java.util.concurrent`
- reflection-based runtime magic and logging frameworks with native bindings
- `sealed`; records in public APIs

Both modules are built with `maven.compiler.release=25`; the runtime is Java 25 LTS. File access and timing belong to the UI module; the core supplies and reads states as `byte[]` and executes instructions on call. Packages whose name contains the component `internal` are off-limits to the UI module.

### 3.3 Operating system: Java by default, replaceable through SysC

The default operating system is Java code in the `kernel` package. It runs outside the simulated CPU but changes the machine only through the same structures as guest code (page tables, trap frame, device registers). Guest code runs simulated in ring 0 and can replace parts:

| Part | Replacement in SysC | Mechanism |
|---|---|---|
| Scheduler | `int sched_pick(int current, int* ready, int n)` returns a PID | Upcall |
| Page replacement | `int page_victim(int n, int* page, int* loaded_at, int* last_access, int* accessed)` returns a frame index | Upcall |
| Trap handlers (including page fault, timer, syscall) | `__interrupt(vector)` function | IDT entry |

Rules:

- **Dispatch:** If the IDT entry of a vector is present, the guest handler runs. Otherwise, the Java handler runs if registered. Otherwise, #GP occurs. Ring transitions and the trap frame are identical in both cases.
- **Upcall:** The Java core calls the guest function in ring 0 with IF=0 on the kernel stack, with a limited instruction budget (default 100,000). It checks the result (PID is ready, frame is evictable). For an invalid result, exception, or budget overrun, the Java default decision applies (scheduler fallback or FIFO page replacement), and an event reports the reason. Before the arguments and sentinel are written, the complete kernel-stack range is preflighted page by page. Missing setup pages are served directly by the Java page-fault handler without guest IDT dispatch, and setup is retried with a bounded retry count; faults during guest execution retain the masked-vector fallback.
- **Protection scope:** Only decisions are checked. Ring-0 guest code can corrupt memory; the machine then enters the defined state "crashed" or exhibits visibly incorrect behavior. The Java application itself must never crash.
- **Guest page-fault handler:** It manages the frame pool itself. It uses the boot-info page and swap device and can optionally provide `void on_process_exit(int pid)`.
- **Module installation:** The assembler records absolute 32-bit address references as relocations; relative branches and numeric constants are not relocated. Unsupported address algebra, narrow address fields, and duplicate or overlapping relocations are rejected before mutation. The loader assigns a first-fit, page-aligned range in `0xE0000000..0xEFFFFFFF`, applies one load delta, and returns a `LoadedKernelModule` handle for relocated symbols and lifetime control. Installations are atomic, use shared kernel mappings in every process address space, and flush the TLB after mapping changes. Private process segments may not use the reserved module region or write through any shared page table; the explicitly declared user-shared page below is the only shared user-mapping exception. GUI component activation keeps a single pending transaction until commit or abort; further module loads, unloads, and process creation are rejected while it is pending. Abort repeats the EIP and mapping safety checks and leaves the pending installation intact if they fail.
- **Module lifetime:** Different component modules coexist in disjoint ranges. Replacing one component loads and activates its successor before unmapping the predecessor and reclaiming its data frames and empty page tables. Component reset detaches the Java fallback and unloads the module. Unload is refused when translating a live or saved EIP would release its instruction frame (including direct-map aliases), when mapping permissions or process links changed (apart from hardware A/D bits), when frame ownership is aliased, or when a frame is already free. Central machine Reset still restores the exact session baseline, including module registry and allocator free ranges.

Java page replacement is deliberately **FIFO only**. LRU and Clock are exercises for guest SysC `page_victim` modules, not selectable Java strategies. Every failed or invalid guest victim choice falls back to FIFO.

`last_access` and `loaded_at` are knowledge of the simulator that real hardware does not provide (needed for exact guest LRU). The documentation must state this.

## 4. Machine model (Teneon T386-SX profile, binding)

The processor family is **Teneon**. Model numbers follow their historical
real-world counterparts (for example T86, T286 and T386). The `-SX` suffix
denotes a reduced/simplified variant; `-DX` denotes a full/realistic variant.
The current implementation is **Teneon T386-SX**, a simplified educational
80386-class teaching machine, not an original Intel product.

Teneon T386-SX is a simplified profile oriented towards the 80386. A correctly
simulated 80386 is a later expansion stage and is **not** implemented now.
Preparation for it: the CPU lies behind the `machine.cpu.Cpu` interface; where
possible, the names, bit positions, and vector numbers of the 80386 apply;
every deviation is documented in `docs/ISA.md`.

The original Intel 80386 source manuals are kept under `docs/references/`,
both as PDF and as automatically extracted plain text (`*.txt`; page markers
refer to PDF page numbers): `80386_Programmers_Reference_Manual_1986` and
`80386_Hardware_Reference_Manual_1986`. Consult them when deciding ISA
details; this file and `docs/ISA.md` remain the binding T386-SX profile.
The Teneon T386-SX Programmer's Reference Manual is built from the LaTeX
sources in `docs/t386-sx-prm/` (see `docs/t386-sx-prm/README.md`).

### 4.1 Registers

- `eax`, `ebx`, `ecx`, `edx` (with low-byte aliases `al`, `bl`, `cl`, `dl`), `ebp`, `esp`, `eip`
- `eflags`: CF (bit 0), ZF (6), SF (7), IF (9), OF (11)
- `cr0` (PG = bit 31), `cr2` (fault address), `cr3` (page directory), `idtr`
- `ksp`: kernel stack pointer for the transition from ring 3 to ring 0 (deviation: replaces the TSS)
- CPL: 0 or 3

There is no segmentation and no GDT. `esi` and `edi` are not part of Teneon T386-SX.

### 4.2 Instructions

| Group | Instructions |
|---|---|
| Transfer | `mov`, `movzx`, `movsx`, `lea`, `xchg`, `push`, `pop` |
| Arithmetic | `add`, `sub`, `inc`, `dec`, `neg`, `imul` (two operands), `div`, `idiv`, `cdq`, `cmp` |
| Logic | `and`, `or`, `xor`, `not`, `test`, `shl`, `shr`, `sar` |
| Jumps | `jmp`, `je`, `jne`, `jl`, `jg`, `jle`, `jge`, `ja`, `jae`, `jb`, `jbe`, `call`, `ret` |
| System | `int`, `iret`, `hlt`, `cli`, `sti`, `lidt`, `in`, `out`, `nop` |

`xchg` with a memory operand is atomic within one instruction step: its memory read and write events have the same logical timestamp, and interrupts are accepted only before or after the complete instruction. T386-SX has no `cmpxchg` (the 80486 introduced it). SysC therefore demonstrates compare-and-swap as a cooperative emulation guarded by an `xchg` spinlock, not as a hardware-atomic instruction.

- Operand width is 32 bits. 8-bit accesses only through `movzx`/`movsx` (loads) and `mov [mem], al|bl|cl|dl` (stores).
- Memory operands: `[disp]`, `[base]`, `[base+disp]`, `[base+index*1|2|4+disp]`. Immediate values are 32 bits.
- `div`, `idiv`, and `cdq` operate on `edx:eax` like the 80386. Division by zero and quotient overflow cause #DE.
- Instructions have a fixed length of 16 bytes and are 16-byte aligned (deviation), so they never cross a page boundary.
- No BCD, no string instructions, no FPU.

**Privileged (in ring 3 → #GP):** `hlt`, `cli`, `sti`, `iret` (deviation), `lidt`, `in`, `out`, `mov` from and to `cr0`, `cr2`, `cr3`, `ksp`.

`int n` is allowed from ring 3 if the gate (IDT entry or Java registration) has DPL 3; otherwise #GP.

`hlt` with IF=1 waits for the next interrupt. `hlt` with IF=0 stops the machine. User programs end with the `exit` syscall.

### 4.3 Exceptions and interrupts

- IDT with 256 entries of 8 bytes each: handler address (4), flags (4: bit 0 present, bits 1–2 DPL). Deviation from the 80386 gate format.
- Vectors: 0–31 exceptions (0 #DE, 6 #UD, 8 #DF, 13 #GP, 14 #PF), 32–47 devices (32 timer, 33 keyboard), 0x80 syscall (DPL 3).
- Trap frame like the 80386. On a ring transition: `ss`, `esp`, `eflags`, `cs`, `eip`; without a ring transition: `eflags`, `cs`, `eip`. The error code is pushed last, so it sits below `eip` and `esp` points at it on handler entry. `cs`/`ss` are pseudo-selectors (kernel 0x08/0x10, user 0x1B/0x23).
- Error code only for 8, 13, and 14. Like the 80386, `iret` ignores it: a guest handler discards it with `add esp, 4` before `iret` (the SysC compiler emits this for `__interrupt` handlers of these vectors); a Java delivery resumes `esp` behind the whole frame. #PF: bit 0 protection violation (otherwise not present), bit 1 write access, bit 2 from ring 3. #GP: 0; for IDT-related errors `vector*8+2`.
- Direct illegal physical accesses with PG=0 and byte or unaligned MMIO accesses raise #GP with error code 0. Device ranges take precedence over RAM: an address registered as a device later becomes valid, while device rule violations remain #GP.
- #PF is reserved for readable page-table entries with P=0 or protection failures. An unreadable PDE/PTE during the page-table walk, an unreadable CR3/table pointer, or a present mapping whose target does not exist raises #DF with error code 0 as the documented T386-SX paging-infrastructure failure (not a general 80386 out-of-RAM rule); if its delivery fails, the machine is "crashed".
- Every entry clears IF; `iret` restores `eflags`.
- Exceptions are precise: the triggering instruction leaves no partial changes, `eip` points to it, and after `iret` it is repeated. For `int`, `eip` points to the following instruction.
- If delivery of an exception fails, #DF follows; if that also fails, the machine is "crashed".
- Interrupts are accepted only between instructions; if several are pending, the lowest vector is accepted first. After `sti`, maskable interrupts are inhibited until after the next instruction (the 80386 interrupt shadow). A `cli` in that instruction prevents delivery; exceptions and software interrupts are still delivered immediately, and a following `sti` starts a new shadow.

### 4.4 Memory and MMU

- Configurable physical RAM (default 4 MiB, maximum 256 MiB), little endian.
- Two-level paging like the 80386: 4 KiB pages, 4-byte entries. Bits: P (0), R/W (1), U/S (2), A (5), D (6), frame address (31–12). A successful page walk sets A in both the page-directory and leaf entries; a write sets D only in the leaf entry.
- Swapped-out page: P=0, bit 9 = "swapped", bits 31–12 = swap slot.
- Like the 80386, ring 0 ignores the R/W bit.
- TLB: fully associative, default 16 entries, FIFO replacement. Invalidation exclusively by writing `cr3` (no `invlpg`, which only exists from the 80486). Non-present entries are never cached. The first write access through an entry with D=0 sets D in the page table. Anyone clearing A bits must flush the TLB.

Virtual layout of a process:

| Address | Content | U/S |
|---|---|---|
| `0x00400000` | `.text`, then `.data` at the next page boundary | User |
| below `0xBFFFF000` | stack, growing downwards | User |
| from `0xC0000000` | direct map of physical RAM (kernel code, kernel stacks, page tables) | Kernel |
| `0xC0001000` | boot-info page: pool start, pool size, number of swap slots, maximum process count, `cr3` per PID | Kernel |
| `0xD0000000` | optional user-shared page, at most 4 KiB, declared by the initial program | User, read/write |
| `0xE0000000..0xEFFFFFFF` | dynamically assigned, isolated kernel-module installations | Kernel |
| `0xF0000000` | timer (MMIO) | Kernel |
| `0xF0001000` | console (MMIO) | User |
| `0xF0002000` | swap device (MMIO) | Kernel |
| `0xF0003000` | keyboard (MMIO) | User |

An optional `.shared` segment starts at `0xD0000000` and occupies at most one page. The initial program defines its layout and initial bytes. Every process links the same machine-wide page table and physical frame; later programs may repeat a byte-identical declaration or omit it, but mismatching declarations and introducing shared memory after boot are rejected. Creating a process never reinitializes shared contents. The page is not swapped and stays outside the managed frame pool. Snapshots preserve both current contents and the initial declaration; a fresh load or explicit pool rebuild starts again from the initial bytes.

With PG=0, virtual equals physical, without page protection. Processes in ring 3 always run with PG=1.

### 4.5 Devices

Every register is accessible through a port (`in`/`out`, ring 0 only) **and** MMIO with identical effect. Accesses are 32 bits. Syntax: `in eax, port`, `out port, eax`; `port` is an immediate value or `edx`. Ring-3 code reaches only the console and keyboard, and only through MMIO.

| Device | Register | Port | MMIO |
|---|---|---|---|
| Timer | Reload (instructions) | 0x40 | `0xF0000000` |
| Timer | Control (bit 0 enable) | 0x41 | `0xF0000004` |
| Timer | Remaining counter (read-only) | 0x42 | `0xF0000008` |
| Console | Data (output character) | 0x60 | `0xF0001000` |
| Console | Status | 0x61 | `0xF0001004` |
| Swap | Slot | 0x70 | `0xF0002000` |
| Swap | physical frame address | 0x71 | `0xF0002004` |
| Swap | Command (1 read in, 2 swap out) | 0x72 | `0xF0002008` |
| Swap | Status | 0x73 | `0xF000200C` |
| Keyboard | Data (current character, read-only) | 0x64 | `0xF0003000` |
| Keyboard | Status (bit 0 available, bit 1 IRQ outstanding) | 0x65 | `0xF0003004` |
| Keyboard | Control (bit 0 IRQ enable) | 0x66 | `0xF0003008` |
| Keyboard | Key code (read-only) | 0x67 | `0xF000300C` |
| Keyboard | Logical timestamp low (read-only) | 0x68 | `0xF0003010` |
| Keyboard | Logical timestamp high (read-only) | 0x69 | `0xF0003014` |
| Keyboard | Acknowledge (write removes current event) | 0x6A | `0xF0003018` |

Swap commands act synchronously with the write access. Keyboard events enter through the deterministic external protocol with logical timestamps and wait in a bounded FIFO (256 entries) until acknowledged. When the FIFO is full, the oldest event is dropped and an overflow counter increases (matching the console device overflow policy). Optional interrupt 33 is requested once per event; reading registers does not acknowledge input. Polling needs no handler, but guests must install an IDT handler for vector 33 before enabling keyboard interrupts.

### 4.6 Processes and syscalls

`int 0x80`, number in `eax`, arguments in `ebx`, `ecx`, result in `eax`:

| No. | Syscall | Effect |
|---|---|---|
| 1 | `exit(code)` | process → terminated |
| 2 | `write(addr, len)` | output on the console |
| 3 | `yield()` | give up the processor |
| 4 | `sleep(ticks)` | process → blocked for `ticks` timer interrupts |

`write(addr, len)` preflights every virtual page and its physical range before producing console output. A missing page is delivered as #PF through a synthetic delivery from the Java syscall handler; after the page is served, the `int 0x80` is retried. If no handler can serve the access, the syscall retains its invalid-address result (exit `0xFF`, vector 14). Physical backing failures are #DF.

#DE, #UD, #GP, and invalid page accesses from ring 3 terminate the process with a visible cause. If no process is ready, the CPU waits with `hlt` (IF=1). If all have ended, the machine stops.

### 4.7 Determinism

Logical time counts executed instructions and idle cycles, never wall-clock time. The same initial state, the same configuration (including seed), and the same execution protocol (external interventions with logical timestamps) produce the identical event sequence. SysC spinlocks and semaphores use the deterministic `yield` syscall while contended; they do not create kernel `BLOCKED` states or wall-clock waits. Their compare-and-swap emulation is atomic only between participants that honor the same guard.

## 5. Programming model

- **Assembler:** Mnemonics from 4.2, labels, `section .text|.data|.shared`, `org`, `db`, `dw` (16 bit), `dd` (32 bit), `equ`. `.shared` accepts data directives only and carries `Segment.FLAG_SHARED` through binary and snapshot round trips.
- **Binary format:** Magic `SYSO`, version, entry address, segment list (virtual address, size, flags, data). Version 2 additionally preserves symbols, linearly address-valued symbols, unsupported address-symbol kinds, and relocation records needed by isolated kernel modules; version 1 remains readable. Address-valued direct branch targets move with the image and need no relocation; numeric or unsupported direct targets are marked and rejected. Address-valued `db`/`dw` fields and unsupported address algebra are likewise rejected for dynamic installation.
- **SysC, stage 1:** Types `int` (32 bit with sign), `char` (8 bit), strict 32-bit unsigned `u32`, `void`, named `struct` declarations with scalar or pointer fields, pointers, one-dimensional arrays, string literals. Struct field access uses `.`; pointer-to-struct access uses `(*p).field`. No `float`, struct methods, nested struct fields, array fields, whole-struct assignment, initializers, expressions, returns, or parameters. Global and local variables, `if`/`while`/`for`/`return`, functions, arithmetic, logical, bit, and comparison operators. Pointer comparisons and `u32` comparisons are unsigned; `u32` arithmetic does not mix with `int`/`char` variables. An integer literal next to a `u32` operand is treated as `u32` in arithmetic and comparisons; literals remain valid for assignment, arguments, and returns. `u32` indices and pointer offsets are rejected. Attributes `__interrupt(n)` and `__kernel`, the global storage class `__shared` for user programs, blocks `asm { ... }` (access to global variables by name, not local variables). `__shared` declarations emit into `.shared` and are rejected in kernel modules.
- **Calling convention:** Arguments are pushed from right to left on the stack; the caller cleans up; the result is in `eax`; `ebx` and `ebp` are preserved by the called function.
- **Listing:** The generated assembler is commented; every line can be traced back to a source line.

## 6. Observation and control

- The core reports every state-relevant step as an event with the changed values (old/new), not with state copies. Exception deliveries (vectors 0–31) additionally emit an event when the delivery starts, before the trap frame is built, so a failed delivery and the resulting #DF cascade are visible in the event log.
- Control: instruction step, micro-step (going through the events of an instruction in the display; execution remains atomic), run/pause, tempo, reset, breakpoints, saving and loading the complete machine state. Current snapshot formats include the kernel-module registry and loader-frame free ranges; legacy formats remain readable with the documented ownership limitation.
- Statistics: throughput, residence and waiting time, page-fault rate, TLB hit rate, working-set history. Export as CSV and PNG.

## 7. Working method

**Pull requests:** Every change to `main` must always be made through a pull request and merged with **squash merge**. Direct commits or pushes to `main` are not allowed. Work on a feature branch, run the required checks, and stop for review and acceptance before merging. For issue-based changes, the issue number must be included in the pull request title and squash-commit message.

**Never use force push.** Do not use `git push --force`, `git push -f`, `--force-with-lease`, or any other forced update of a remote branch. Publish changes with ordinary, non-forced pushes; create a new branch or pull request instead of rewriting published history.

1. Work on **one open GitHub issue per session**, following the requester's priorities. Afterwards, a commit with the issue number, a short report, and a stop for review.
2. No extensions beyond the open GitHub issues and the requester's instructions. Suggestions for non-backlog ideas belong in the "Future ideas" section of `README.md`.
3. Existing tests and golden files must not be changed, deleted, or deactivated just to make the build green. If a test is wrong, justify the change in the associated GitHub issue or pull request description.
4. Identifiers, comments, JavaDoc, README, `AGENTS.md`, GitHub issue titles and bodies, and other developer documentation are in English. UI texts and the user manual remain bilingual German/English.
5. JUnit 5. Every core component has unit tests; machine flows additionally have golden tests with expected event sequences. UI logic resides in testable view models.
6. Only necessary dependencies. No UI libraries in the core; FlatLaf in the UI module is allowed.
7. Domain errors as typed exceptions; no empty `catch` blocks without an explanatory comment.
8. Every completion report contains step-by-step instructions with which the requester can verify the changes themselves (commands, tests, manual GUI path).
9. On ambiguity or contradiction: do not decide on your own. Ask the requester or open a GitHub issue, choose a small conservative interim solution, and do not perform architecture experiments.
10. Code quality: Source code must always be readable, consistently structured, and meaningfully documented. Comments and JavaDoc explain intent, invariants, and non-obvious behavior rather than repeating the implementation; public APIs require JavaDoc.

Commands:

```
mvn -q verify                                            # full build
mvn -q -pl sysomat-core -am test                         # test the core
java -jar sysomat-dist/target/sysomat.jar                # start the application (main-window task)
```

## 8. Definition of Done

1. All acceptance criteria are met; dependencies are completed.
2. `mvn -q verify` is green, with no compiler warnings in `core` and `lang` (`-Xlint:all -Werror`).
3. Tests for new core classes, JavaDoc for public APIs, bilingual UI texts.
4. Architecture check from the project-scaffolding task is green.
5. The associated GitHub issue is closed with a completion note of at most two lines added.
