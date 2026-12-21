# TASKS.md: Sys-O-Mat

Task list for coding agents. Specifications and working rules are in `AGENTS.md`; references such as "§4.2" refer to that file. Milestones are worked on in order, and within a milestone according to the dependencies. A task is completed only when all acceptance criteria and the Definition of Done are met.

Legend: [ ] open, [x] completed. Dependencies are in parentheses; "—" means none.

## M0: Project scaffolding

- [x] T0.1 (—) Create the Maven multi-module project (sysomat-core, sysomat-lang, sysomat-ui, sysomat-dist), Java 21 LTS, `release=17` for core and lang, JUnit 5, EUPL-1.2 license text and license headers, README (German and English).
  - Acceptance: `mvn -q verify` is green, all four modules are present, and every Java file has a license header.
  - Completed: Parent POM with four modules, JUnit 5 BOM, `-Xlint:all -Werror` for core and lang, package structure according to §3.1, EUPL text, and bilingual README. The README has since been reduced to English developer documentation; user documentation remains bilingual.
- [x] T0.2 (T0.1) Automated architecture check (for example ArchUnit) for the prohibitions in §3.2.
  - Acceptance: The check runs in `verify`. A test proves with a violation fixture in the test code that the rule triggers.
  - Completed: ArchUnit rules in core (shared test JAR for lang) plus a UI rule against `internal` packages; fixtures cover AWT, File, Thread, reflection, records, and sealed.

## M1: Machine core

- [x] T1.1 (T0.2) Physical memory (default 64 MiB), byte and word accesses, access listeners, reset. The CPU accesses it only through a memory-bus interface into which the MMU will later be inserted.
  - Acceptance: Tests for boundary cases (last address, overflow), listeners fire on every access.
  - Completed: `MemoryBus` interface, `PhysicalMemory` (little endian, unaligned accesses allowed), `MemoryAccessEvent` with old/new values, `MemoryRangeException` without partial effects.
- [x] T1.2 (T1.1) `Cpu` interface, registers and flags according to §4.1, reset, serialization.
  - Acceptance: Tests for flag setting, low-byte aliases, and serialization roundtrip.
  - Completed: `Cpu`/`CpuState`, `Registers` with flags (CF/ZF/SF/IF/OF), low-byte aliases, cr0/cr2/cr3/idtr/ksp, CPL check, little-endian serialization with magic/version.
- [x] T1.3 (T1.2) Instruction encoding (16 bytes, described in `docs/ISA.md`), decode and execute for transfer, arithmetic, and logic with all addressing modes. Interpreter, no JIT. Events with old and new values.
  - Acceptance: Golden test per instruction, `div`/`idiv` error cases report #DE as a core exception, invalid opcode reports #UD.
  - Note: Encoding is defined in `docs/ISA.md`; golden tests (transfer/arithmetic/faults) cover all instructions; unsigned `div` uses restoring division so overflow cleanly reports #DE.
- [x] T1.4 (T1.3) Jumps, `call`/`ret`, `push`/`pop`, `nop`, `hlt`, `cli`, `sti`; CPL and privilege checks.
  - Acceptance: Golden tests per instruction, interaction with `esp`, privileged instructions report #GP in ring 3, precise exceptions (no partial effects).
  - Note: Jump targets are PC-relative through imm32 or indirect (ISA.md §1.4); `hlt` sets WAITING/STOPPED and reports `StateChangeEvent`; #GP through `GeneralProtectionFault` (vector 13).
- [x] T1.5 (T1.4) Execution control without own threads: `step`, `run(n)`, states running/waiting/stopped/crashed, breakpoints, logical time, reset.
  - Acceptance: Tests for control signals and breakpoints; two runs of the same program produce the same event sequence.
  - Note: `run(n)` stops on a state change, breakpoint (checked before the instruction), or maximum count; logical time counts executed instructions plus `idle()` cycles; the determinism golden test (countdown program, 22 instructions) is covered.

## M2: Interrupts, privileges, devices

- [x] T2.1 (T1.5) IDT, exceptions, `int`, `iret`, `lidt`, `ksp`, ring transitions, trap frame, and guest-before-Java dispatch according to §3.3 and §4.3.
  - Acceptance: Golden test of an `int`/`iret` cycle with ring transition; DPL check; error codes; empty vector; #DF and "crashed"; identical frame for Java and guest handlers.
  - Note: Faults are now delivered through the IDT instead of being thrown from `step()`; `FaultGoldenTest` therefore checks CRASHED instead of an exception (the test was designed for the old state, see AGENTS.md §7 item 3). 190 tests green.
- [x] T2.2 (T2.1) Timer with reload, enable/disable, vector 32, next due date queryable; port and MMIO access, `in`/`out`.
  - Acceptance: Tests for configuration and triggering through both access paths, pending interrupt with IF=0, `hlt` with IF=1 is awakened.
  - Note: Devices are in `machine.devices` (Device, TimerDevice, DeviceSpace, DeviceBus); one tick per instruction step, ISA.md section 6. 223 tests green.
- [x] T2.3 (T2.2) Console with observable output buffer, port and MMIO.
  - Acceptance: Test program writes through both paths; `out` from ring 3 causes #GP. (Page protection for MMIO ranges follows in T3.1.)
  - Note: `ConsoleDevice` with output buffer (list + text), status always ready; keyboard backlog open. 235 tests green.

## M3: MMU and paging

- [x] T3.1 (T2.3) Two-level paging according to §4.4 with `cr0`, `cr2`, `cr3`; translation in both directions for debugging (physical → virtual returns all hits).
  - Acceptance: Tests for valid translation, #PF with error code and `cr2`, U/S and R/W (including ring-0 behavior), A/D bits, access across a page boundary without partial effects, console through MMIO from ring 3 allowed, timer not allowed.
  - Note: Mmu/MmuBus, #PF with error code+cr2, fetch fault precise, straddling without partial effects, MMIO protection as required. The IDT page must be user-accessible (ISA.md §7.5); 265 tests green.
- [x] T3.2 (T3.1) TLB according to §4.4: configurable size, counters, events, injectable faults (fixed points in time or probability with seed).
  Note: Fully associative, FIFO, flush only on cr3 changes (no invlpg); deviation in ISA.md §7.5. TLB events go through TlbListener, not through the CPU event stream.
  - Acceptance: Capacity limits, counters, clearing through `cr3` writes, stale entry remains effective without flushing.
- [x] T3.3 (T3.2) Frame pool, swap device, and Java page-fault handler with FIFO. All pages not permanently loaded begin in swap; code and stack pages are permanently loaded by default and do not count toward the pool.
  Note: FIFO eviction, dirty pages are swapped out beforehand, TLB flush after eviction (kernel path, ISA.md §7.2.1); unserved #PF throws `UnservedPageFaultException` with a typed cause.
  - Acceptance: More virtual pages than frames run without data loss, frames are reused, the instruction is repeated, invalid access returns a typed cause.

## M4: Assembler and loader

- [x] T4.1 (T3.3) Two-pass assembler and disassembler according to §5, error diagnosis with line, symbolic listing. All instruction families, directives, forward/backward references, and roundtrip tests covered.
  Note: Binary format magic `SYSO` little endian; assembler emits symbolic listing with source-line references, disassembler renders unknown opcodes as `db`.
  - Acceptance: Roundtrip tests, error messages with line number, forward and backward references, every directive tested.
- [x] T4.2 (T4.1) Loader: load binary format, build address space according to §4.4, establish initial state.
  - Acceptance: Test program runs in ring 3 until `int 0x80`, memory contents and page permissions are correct.
  Note: Loader builds the complete machine (RAM, MMU, devices, IDT, park page); the 0x80 handler parks for now, real syscalls follow in T5.2.

## M5: Processes and scheduling

- [x] T5.1 (T4.2) Process table, context, states ready/running/blocked/terminated, context switch through the trap frame including `ksp` and `cr3`, boot-info page.
  - Acceptance: Golden test of a context switch with complete state verification, two processes with separate address spaces.
  Note: Kernel (core) with ProcessTable/BootInfo; `switchTo(target, frame)` takes the escape state from the frame, TLB flush on cr3 change; `Loader.createProcess` for further processes; IDT/park at fixed addresses below 0x400000.
- [x] T5.2 (T5.1) Syscalls according to §4.6, process termination on exceptions, idle.
  Note: exit/write/yield/sleep through 0x80; errors (0/6/13/14) terminate only the ring-3 process; timer wakes sleep; dispatch enforces IF, `idle()` ticks devices.
  - Acceptance: Test per syscall, `sleep` blocks and wakes correctly, a faulty process terminates only itself.
- [x] T5.3 (T5.2) Scheduler interface in Java (occasion: timer, `yield`, `sleep`, termination) and round robin with configurable quantum.
  Note: Scheduler interface mirrors the SysC upcall `sched_pick`; timer period is the quantum; `ProcessTimingTracker` supplies run/wait/blocked times in logical time.
  - Acceptance: Three processes produce the expected order; residence and waiting time in logical time are correct.
- [x] T5.4 (T5.3) Complete snapshot (CPU, RAM, swap, TLB, devices, kernel state, configuration) and execution log.
  Note: `MachineSnapshot` (lang) serializes the whole machine; `EventLog` (core) records events with logical timestamps; save/load/continuation is golden-tested.
  - Acceptance: Saving, loading, and continuing produces the same event sequence as the uninterrupted run.

## M6: SysC

- [x] T6.1 (T5.4) Grammar (`docs/sysc-grammar.ebnf`), lexer, parser, AST.
  Note: Package `lang.sysc` with SyscLexer/SyscParser/SyscException and AST; asm blocks are captured as raw lines; 64 positive/negative tests with line and column.
  - Acceptance: Positive and negative tests per construct, errors with line and column.
- [x] T6.2 (T6.1) Semantic analysis: types, visibility, array bounds at constant indices.
  Note: `SyscAnalyzer` checks types, scope, constant bounds, function and return rules; errors with line/column; the AST now also carries columns.
  - Acceptance: Test per error type with position.
- [x] T6.3 (T6.2) Code generator for expressions, variables, control flow; `_start` calls `main` and then `exit`.
  Note: `SyscCodeGenerator` emits commented assembler (`; sysc <line>`); golden test plus end-to-end runs on the simulated machine check exit codes.
  - Acceptance: Golden tests; commented assembler with source-line references is processed by T4.1.
- [x] T6.4 (T6.3) Code generator for functions, recursion, pointers, arrays, `char`, and strings; calling convention documented.
  - Acceptance: Golden tests for recursion, pointer arithmetic, array indexing, and string output.
- [x] T6.5 (T6.4) `__kernel`, `__interrupt(n)` (save registers, remove error code, `iret`), `asm` blocks, loading as a kernel module and IDT entry.
  - Acceptance: A SysC timer handler replaces the Java handler and returns correctly.
- [x] T6.6 (T6.5) Replacement points according to §3.3: upcalls for `sched_pick` and `page_victim`, guest handler for vector 14.
  - Acceptance: SysC round robin controls three processes; SysC FIFO produces the same page faults as Java FIFO; a SysC page-fault handler swaps correctly in and out; invalid result, exception, and infinite loop in an upcall lead to Java fallback with an event.
  Note: The upcall contract (ring 0, IF=0, sentinel 0, budget 100k, masked vectors {0,6,13,14}, array pointers to a scratch page, `sched_pick` validity including `current`/`-1`) is in `docs/upcalls.md`; `loaded_at`/`last_access` are simulator knowledge, not hardware. Six SysC integration tests (`SyscUpcallTest`) cover all acceptance criteria.

## M7: Swing user interface (machine views)

- [x] T7.1 (T6.6) Main window with menu, runtime language switching, session load/save (snapshot from T5.4 plus view settings), light and dark theme.
  - Acceptance: Language switch without restart, no hard-coded visible text.
- [x] T7.2 (T7.1) Registers and flags, hexdump with virtual and physical addresses, disassembly with `eip` highlighting, stack view.
  - Acceptance: ViewModel tests, update on every step, scrolling and updating 10,000 hexdump rows in under 100 ms (virtualized display).
- [x] T7.3 (T7.2) Step, micro-step, run, pause, tempo slider (instructions per second), reset, breakpoints, filterable event list (ring buffer, default 100,000 entries).
  - Acceptance: Core runs in its own executor of the UI module, UI remains operable during run.

## M8: Memory laboratory

- [x] T8.1 (T7.3) Page tables as a tree per process, editable entry bits, TLB contents with statistics, "Flush TLB" button. At least five updates per second during run.
  - Acceptance: Deleting P on a loaded page and flushing the TLB causes #PF on the next access and process termination with displayed cause; view is consistent after a context switch.
  - Memory laboratory with complete process tree, bit editor, TLB statistics, and explicit flush; 100-ms refresh under read lock, changes as logged write-lock mutations, `MachineViewsTest` extended by the fifth tab.
  - Acceptance tested: Delete P + flush → #PF (vector 14, code 4), cause also visible immediately after switching to another process; at least 15 refreshes in 1.5 s also with 256 MiB RAM, two processes, and timer changes in the Swing smoke test.
- [x] T8.2 (T8.1) FIFO, LRU, and Clock selectable, frame count configurable, page-fault statistics per process and globally. Clock: pointer starts at frame 0, newly loaded pages have A=1, deleting A flushes the TLB.
  - Acceptance: Reference sequence 1,2,3,4,1,2,5,1,2,3,4,5 gives 9 faults with FIFO (3 frames) and 10 (4 frames), with LRU 10 and 8; Clock golden test.
  - FIFO/LRU/Clock with ascending clock free list, cr3-sharp handler bookkeeping, and Java-handler statistics, pool rebuild only with retained programs; reset/snapshot limits documented.
  - Real CPU/MMU/TLB tested: FIFO 9/10, LRU 10/8, Clock 9/10, additionally Clock golden and multi-cr3 eviction; 367/203/114 tests and UI smoke green. `MachineViewsTest` extended by the sixth tab, VictimTest TLB set to PD for the listener context.
  - Review cleanup: per-`(cr3, virtual page)` keys resolved the earlier single-address-space limitation; low-bit CR3 normalization remains tracked in GitHub issue #12.
- [ ] T8.3 (T8.2) "Page faults" tab exclusively with live statistics: working-set size per process and Java-handler page-fault rate over a configurable window in logical time, live strategy switching, export as CSV and PNG.
  - Acceptance: Live diagram matches core statistics, CSV contains all displayed individual points, PNG generation is in the UI module.
  - Completed: Pure live tab with working set, window 1..1,000,000 ticks, strategy switching, and CSV/PNG; the earlier offline experiment including simulator, tests, and bundle keys was completely removed.
  - Verified: 355/204/125 tests, i18n parity, independent review, and FAT-JAR/view smokes green. Review improvement: scale maximum/middle labeled, X-axis in chart, lines instead of dense markers, PNG at least 640×480.
  - Deferred for later (review): Diagram rendering is still not optimal; numbers are sometimes written on top of each other. Layout and labeling are to be fundamentally revised later; acceptance is not granted until then. GitHub issue #17 tracks the rework.

## M9: Documentation and examples

- [x] T9.1 (T8.3) At least twelve examples (assembler and SysC): Hello World, loops, function call, page fault, working set, TLB behavior, timer interrupt, context switch, round robin in SysC, page replacement in SysC, page-fault handler in SysC, ring-3 access conflict.
  - Acceptance: Every example runs reproducibly to the documented end state (`exit`, `hlt`, or process abort) and describes the expected behavior.
  - Completed: Twelve logical examples with nine assembler and eight SysC files under `examples/`, bilingual overview and README references; nine assembler plus three SysC tests check all end states.
  - Verified: 355/204/137 tests, documented Maven command, and independent review green. Continued on explicit request despite deferred T8.3; T8.3 remains open.
- [x] T9.2 (T9.1) User manual German/English: installation, views, machine model with instruction table, SysC reference, illustrated; Markdown plus exportable document.
  - Acceptance (agent): All sections present, examples and commands checked.
  - Acceptance (human): A third person uses the software alone with the manual; review note is present.
  - Agent implementation: German and English Markdown manuals with table of contents, anchors, and individual reference of all assembler instructions, four screenshots per language, and standalone HTML exports; README links both versions.
  - Swing extension: Help menu with F1 opens the manual in a non-modal `ManualPanel`; robust ID/NAME anchor navigation, Swing basic formatting, screen-dependent dialog size, HTML resources, image extraction, language switching, and hyperlinks are unit-tested.
  - Verified: Example end-to-end tests, export repeatability, codeblock comparison with canonical examples, `ManualSupport`/`ManualPanel` tests, `mvn -q verify`, and FAT-JAR smoke test with dialog size and same-page/cross-page anchors green.
  - Completed: Human acceptance by a third person with the manual has taken place.
- [x] T9.3 (T9.1) JavaDoc for all public core APIs, architecture overview in sysomat-core.
  - Acceptance: `mvn javadoc:javadoc` without warnings for core and lang.
  - Agent implementation: JavaDoc for public APIs in core/lang, package overviews, and architecture overview in `sysomat-core`; missing default constructors explicitly documented and incorrect MMU package declaration corrected.
  - Verified: `mvn -pl sysomat-core,sysomat-lang -am clean javadoc:javadoc` without source warnings and `mvn -q verify` green.
- [x] T9.4 (T9.3) Switch at runtime between three UI variants: existing normal UI, retro color-scheme UI, and full-blown CRT optics UI.
  - Acceptance: Switching without restart through the view menu; normal UI remains unchanged, retro changes the color scheme, CRT adds pixel font, scanlines, and phosphor optics; all views, multilingual texts, and functions remain fully operable in all three modes.
  - Agent implementation: `UiVariant` NORMAL/RETRO/CRT with property events and view menu; reversible retro/CRT colors and fonts, CRT scanlines also in the manual; sessions version 2 with variant, version 1 remains NORMAL and byte-compatible.
  - Verified: `mvn -q verify`, model/session/style tests, and Xvfb smoke test with all six tabs, language switch, step operation, CRT manual, and return to NORMAL green.
- [x] T9.5 (T9.4) Completely clean up UI JavaDoc for the Swing module so the root invocation runs without warnings and errors.
  - Acceptance: `mvn javadoc:javadoc` without warnings or errors for all modules; `mvn -q verify` green.
  - Agent implementation: Added missing main descriptions, field and constructor JavaDoc in Swing classes; fixed the unresolved `MachineSnapshot` link through the necessary import without changing behavior.
  - Verified: `mvn clean javadoc:javadoc` with 0 warnings and 0 errors in all modules and `mvn -q verify` green.

- [ ] T9.6 (T9.5) Reorganize and correct the bilingual documentation into focused page pairs; tracked in GitHub issue #18.
  - Scope: index, getting started, UI/sessions/variants, all eight views, editor and OS modules, machine model, assembler, SysC, examples, and limitations/troubleshooting; update the HTML exporter, Swing help, README, screenshots, and stale developer references.
  - Acceptance: every menu, tab, button, and central workflow is documented in German and English; automated tests enforce heading parity, valid links/anchors, and canonical code blocks; HTML export is reproducible and cross-page links work in browsers and Swing help; `mvn -q verify` and Javadoc warnings-as-errors are green.
  - Human acceptance: a third person uses only the new pages to open `01-hello.asm`, check and run it, observe its output, install a safe module, and save/load a session in the other UI language. This final walkthrough depends on the console view (#13) and safe module workflow (#15).

## Backlog (not in this expansion stage; coordinate with the requester upon reaching M9)

- Synchronisation: visible interleavings, test-and-set/compare-and-swap, semaphores in SysC, producer-consumer, readers-writers, dining philosophers, deadlock view, banker's algorithm.
- SysC: `struct`, `unsigned`.
- Keyboard input, web delivery with TeaVM, touch operation, CI pipeline, disk device, and simple file system.

## Backlog prioritization

The following order is a work proposal for the M9 coordination. Point 1 is implemented; the other points are suggestions and must be confirmed with the requester before implementation.

1. **CI pipeline** — implemented in `.github/workflows/build.yml`.
   - Acceptance: A GitHub Actions pipeline builds with JDK 21 and Maven, runs `mvn -q verify` and `mvn clean javadoc:javadoc`, and reports tests and Javadoc warnings as errors.
   - Completed: The workflow runs verify, reactor installation, and Javadoc with `-Dmaven.javadoc.failOnWarnings=true`; all steps are green locally, and a temporary warning probe made the Javadoc build fail as expected.
2. **SysC: `struct`, `unsigned`** — creates the language foundations for later synchronisation examples.
   - Acceptance: Parser, analysis, code generator, listing, and tests support the previously defined minimal scope of struct declarations/field accesses and unsigned 32-bit values; documentation explicitly names limits, and further struct functions are not silently included.
3. **Synchronisation** — split into two subtasks: first primitives, then examples and observation.
   - Acceptance (primitives): Test-and-set/compare-and-swap and SysC semaphores are deterministic and proven with visible interleavings and unit/golden tests.
   - Acceptance (examples): Producer-consumer, readers-writers, dining philosophers, and deadlock/banker views exist as executable, documented examples with expected end states.
4. **Keyboard input and touch operation** — extends the existing UI without wall-clock dependency.
   - Acceptance: Keyboard events are deterministic inputs with logical timestamps; touch has the same effect; focus, multilingual texts, and tests are covered.
5. **Disk device and simple file system** — after the language and synchronisation foundations.
   - Acceptance: The simulated disk device uses deterministic, byte-based device accesses; the simple file system is reproducible through snapshots and golden tests; host file accesses remain in the UI module.
6. **TeaVM web delivery** — only after checking the core/lang boundaries and without CheerpJ.
   - Acceptance: `sysomat-core` and `sysomat-lang` can be translated with TeaVM (Apache 2.0); forbidden APIs remain forbidden and the boundaries are documented.

## Later ideas (not part of the current implementation backlog)

- I386 profile: correctly simulated 80386 as a second `Cpu` implementation (original instruction encoding, segmentation, GDT, TSS, gate format, `esi`/`edi`, complete registers and flags). Deliberately postponed; not part of the current expansion stage.

## GUI redesign

The redesigns are implemented as vertical, individually acceptable phases. Existing controls, bilingual texts, and the NORMAL/RETRO/CRT variants must be preserved in every phase. GUI-1, GUI-2, GUI-3, GUI-3a, GUI-4, GUI-5, GUI-6a, GUI-6b, and GUI-6 (sessions) are accepted. The scope and acceptance criteria of later phases must be confirmed with the requester before implementation.

1. **GUI-1: Central system overview (read-only)** — new start page with CPU, memory, processes, and operating-system components; detail links lead to the existing views.
   - [x] Status: accepted; GUI-1 is complete.
   - Acceptance: All components are visible and reachable through detail links; step, start, stop, pause, reset, and tempo remain central and work; unit and Swing tests cover navigation, languages, and all three UI variants.
   - Agent implementation: Headless snapshots and five read-only cards (CPU, memory, processes, operating system, devices); detail links to registers, memory laboratory, page faults, and hexdump; central controls unchanged.
   - Review improvement: CPU as a drawn chip with complete register grid, memory as RAM/TLB boards with chips and contacts; all register values from the same snapshot, paint and variant tests added.
   - Test note: `MachineViewsTest` expects eight tabs after GUI-2 (overview, six detail tabs, editor); detail-tab orders remain unchanged.
2. **Integrated program editor for assembler and SysC** — new, open/load, and edit with simple syntax highlighting; no automatic execution yet.
   - [x] Status: accepted; GUI-2 is complete.
   - Acceptance: Assembler and SysC source text can be created, loaded, and changed; highlighting and editor state are preserved across language and variant changes; editor model and Swing tests are green.
   - Agent implementation: Editor tab with assembler/SysC selection, new and UTF-8 open, editable `JTextPane`, and tolerant token highlighting; no build, loading into the machine, or start in GUI-2. Text, caret, and selection remain intact across language/variant changes.
   - Test note: `MachineViewsTest` contains the eighth editor tab; model, scanner, file-loading, highlighting, and variant tests added.
3. **Automatic build and start** — SysC goes through assembler to a program, assembler directly to a program; step/start builds and loads in a controlled fresh machine.
   - [x] Status: accepted; GUI-3 is complete.
   - Acceptance: Changed programs of both languages are automatically built and executed; compiler/assembler errors show line/column and leave the previous machine unchanged; controller changes are race-free and tested.
   - Agent implementation: Execution guard before step/start; build only when editor build is required, outside the machine lock; only after success pause and fresh loader through `AppModel.replaceMachine`. RAM, swap, process limit, frame pool, and replacement strategy are retained; SysC runs through parser/analyzer/code generator/assembler. Errors show line/column (assembler without column: column 1); generated SysC assembler lines are mapped back through `; sysc` markers.
   - Test note: `ProgramBuilderTest`, `EditorBuildManagerTest`, and guard/controller tests cover both languages, errors, and loader changes; FAT-JAR smoke runs assembler step and SysC start until exit.
4. **Replace scheduler** — extend the editor with guest kernel modules using the existing `sched_pick` upcall.
   - Acceptance: A valid SysC scheduler is loaded and determines scheduling decisions; invalid result, exception, or budget overrun visibly fall back to the Java default strategy; without a module, previous behavior is preserved.
5. **Further operating-system components** — separate, sequentially acceptable steps for page replacement and trap handlers on the same validated module path.
   - Acceptance: Each component can be replaced individually and reset to the Java default strategy; errors and fallbacks are visible and proven by tests.
6. **Sessions, manual, and overall acceptance** — make sources and OS modules persistent, define reset behavior, and supplement documentation.
   - [x] Status: accepted; requester acceptance confirmed and merged via PR #3.
   - Acceptance: Saved sessions reproducibly restore programs and modules; reset behavior is documented; manual and complete build/Swing tests are green.
   - Requester confirmation: the complete package was approved. Backward compatibility was explicitly waived because the project has not been in productive use; versions 1 and 2 nevertheless remain readable as a low-cost compatibility measure.
   - Agent implementation: session format 3 stores all project documents (including read-only system nodes), source languages/texts, build flags, selection, and installed module records. Session snapshot version 2 additionally preserves pool geometry, retained programs, Java page-fault/pool bookkeeping, replacement strategy, and guest scheduler/victim addresses. `AppModel` owns the shared project and active-module registry; Swing rebinding restores tree/editor state.
   - Reset semantics: Save also establishes the reset baseline. Central Reset restores the last saved/loaded/created machine and module baseline while preserving current editor texts, language/theme/variant, and breakpoints. New resets project and machine. Applying a different frame count is an explicit fresh rebuild and drops installed modules and custom timer settings; this is documented in both manuals and the reset/apply tooltips.
   - Test note: `SessionPersistenceTest` covers project/source/selection round trips, UTF-8 large texts, scheduler/trap/victim reattachment, a realistic scheduler upcall, pool/page-fault/upcall-scratch/swap-cursor state, and reset; `SessionViewsTest` covers Swing New/Load rebinding. Full `mvn -q verify` is green.

### GUI-3a: Inline program check

- [x] Status: accepted; GUI-3a is complete.
- Acceptance: A check button compiles/assembles without loading or starting a machine; compiler/assembler errors show line/column directly in the editor with error-line highlighting instead of modal build popups; errors from step/start use the same inline display and leave the previous machine unchanged.
- Agent implementation: `ProgramBuilder.check` and `EditorBuildManager.check` without loader creation; editor check button, inline message line, and variant-capable error-line coloring; a successful check clears the error without changing build requirement or machine.
- Test note: `EditorBuildManagerTest` and `ProgramEditorPanelTest` cover checking without machine changes and inline display; FAT-JAR smoke `INLINE_SMOKE_OK` checks errors through check and step and successful check without popup.

### GUI-4: Project tree and multiple editable documents

- [x] Status: accepted; GUI-4 is complete.
- Acceptance: The editor tab contains a sorted, localized project tree on the left for programs, scheduler, page replacement, and trap handlers. New/open, component selection, and assembler/SysC selection are supported; switching documents preserves their own source texts and build states. The eight existing tabs and central controls remain.
- Agent implementation: Headless `ProjectModel`, `ProjectTreePanel` with UTF-8 new/open, component hint and selection callback, `ProgramEditorPanel.setModel`, and supplier-based build management. The three existing OS components are visible as read-only system documents with active implementation/configuration; new replacement documents are editable and receive SysC function skeletons. Step/start loads only selected programs; OS component documents receive a bilingual inline hint until installation follows.
- Test note: `ProjectModelTest`, `ProjectTreePanelTest`, editor/build tests, and `MachineViewsTest` added; full build, Javadoc, and Swing smoke tests green. `PROJECT_SMOKE_OK` opens the existing scheduler read-only and creates a new scheduler module.
- Review improvement: Component/language selection now follows tree selection; "New document…" creates the document of the selected component instead of always a program. Read-only system nodes propose SysC because only SysC templates contain component skeletons.
- Delimitation: Installing scheduler, page-replacement, and trap modules into the simulated OS is a later phase. System documents show no Java source code. A disassembler for translating assembler back to SysC is not part of GUI-4.

### GUI-5: Install scheduler module

- [x] Status: accepted; GUI-5 is complete.
- Requester confirmation: Installation through an explicit button in the editor; the module is loaded into the **running** machine (no reset), so the change is observable.
- Acceptance: A valid SysC scheduler is loaded as a kernel module into the running machine and determines scheduling decisions; invalid result, exception, or budget overrun visibly (event display) fall back to the Java default strategy; "Reset" deactivates the module; without a module, previous behavior is preserved.
- Agent implementation: `SchedulerModuleInstaller` (headless build/install/reset), module buttons in the editor toolbar (only SysC scheduler documents), `MachineController.mutateSync`, i18n DE/EN; fallback events go through the kernel event log.
- Test note: `SchedulerModuleInstallerTest` (control, fallback message, reset, build guards); `mvn verify` and Javadoc green; Swing smoke test under Xvfb: installation -> GuestScheduler, reset -> RoundRobinScheduler.
- Review improvement: The redundant language combo box was removed from editor and project tree; language selection for new documents happens in a dialog. The editor split starts with a fixed tree width and is secured by a layout test.
- Delimitation: Page replacement and trap handlers follow in GUI-6 on the same validated path; assembler scheduler documents are not installed in GUI-5.

### GUI-6: Install further operating-system components

Two sequentially acceptable steps on the validated GUI-5 path: GUI-6a page replacement (`page_victim`), GUI-6b trap handler (`__interrupt`).

#### GUI-6a: Install page-replacement module

- [x] Status: accepted; GUI-6a is complete.
- Acceptance (human): The described flow was manually confirmed.
- Agent implementation: `VictimModuleInstaller` (headless build/install/reset through `GuestVictimSelector`/`PageFaultHandler.setVictimSelector`), module buttons now also appear on editable page-replacement documents, `MainWindow` dispatches install/reset by document kind, read-only document "Page replacement (System)" shows the guest selector; i18n DE/EN; new core getter `PageFaultHandler.getVictimSelector()`.
- Test note: `VictimModuleInstallerTest` (guest FIFO equal to Java FIFO including module counter variable, fallback message for invalid index, reset, build guards); visibility of module buttons in `MachineViewsTest`; `mvn verify` and Swing smoke under Xvfb green.
- Delimitation: Trap handlers follow as GUI-6b.
- Fix (review report): Installation on machines without a frame pool (default machine of a fresh GUI session) threw a NullPointerException; `VictimModuleInstaller.install` now reports an understandable error message before the change ("machine has no frame pool …"); regression test added.
- Fix (review report): The read-only system documents "Scheduler (System)" and "Page replacement (System)" incorrectly showed module buttons because `MachineViews.selectDocument` checked only the document kind. On read-only documents, "New…"/"Open…"/"Check" were disabled and "Reset" was active — the impression "buttons do not react". Module buttons now appear only on editable module documents; regression test in `MachineViewsTest` added.
- Fix (review report): The project tree was initially too narrow for long system-document names such as "Trap handler (System)". Initial width was increased to 280 pixels; the layout test now also checks complete visibility of all tree rows.
- Review improvement after acceptance: The redundant "New…"/"Open…" buttons were removed from the editor toolbar; creating and importing documents remains available in the project tree. Editor and project-tree tests were adapted accordingly.

### GUI-6b: Install trap-handler modules

- [x] Status: accepted; GUI-6b is complete.
- Acceptance (human): Confirmed by the requester; approved for squash merge.
- Scope: Install SysC modules with `__interrupt(n)` functions and Assembler modules with `interrupt_<vector>:` labels in `.text` into the running machine. Decimal and `0x` hexadecimal vectors are accepted; the prefix is case-insensitive. All vectors are supported; vector `0x80` uses DPL 3 so ring-3 `int 0x80` works, all other vectors use DPL 0. Installing a new trap module replaces the previous guest handlers. Reset clears only the vectors installed by the trap-module installer and restores the Java handlers.
- Acceptance: Valid SysC and Assembler modules install into the running machine and their guest handlers replace the Java handlers; multiple vectors and reset are covered by tests. Build errors remain inline and leave the machine unchanged. Read-only system documents have no module buttons; scheduler and page-replacement behavior remains unchanged. DE/EN texts and the full build are green.
- Delimitation: A faulting guest trap handler follows the existing #DF/crashed machine semantics; GUI-6b does not add an automatic Java fallback for a crashing guest handler. Session persistence was subsequently implemented by GUI-6; the explicit Apply pool-rebuild limitation remains documented.
- Agent implementation: `TrapModuleInstaller` builds SysC and Assembler modules, installs multiple IDT handlers, and tracks reset vectors per loader; `Loader.clearIdtHandler` restores the no-guest-gate state. `MainWindow`, `MachineViews`, and the editor support trap documents; Assembler stubs and DE/EN texts are included.
- Test note: Eight `TrapModuleInstallerTest` tests cover both languages, real timer and ring-3 syscall execution, multiple vectors, replacement/reset, DPL, and invalid labels; loader and UI tests are green. `mvn -q verify`, Javadoc with warnings as errors, and an Xvfb Swing smoke (`GUI6B_SMOKE_OK`) are green.

Every phase ends with `mvn -q verify`, targeted tests, and a Swing smoke test. A phase is completed only after its respective acceptance.

## Review notes

- Larger findings from the 2ad9971 review are tracked in GitHub issues #5–#17; the documentation overhaul is T9.6/issue #18.
- Test justification: `EditorBuildManagerTest` previously required the stale message that OS modules would be installed “in a later phase”. The updated assertion checks the actual Install-module workflow instead; no test was weakened to hide a regression.

## Open questions of the agent

- (Task, question, chosen conservative interim solution)
- (GUI-3/GUI-6, should Step/Start re-attach installed OS modules after a program rebuild or explicitly warn that they are deactivated?, interim solution: current behavior remains unchanged and the decision is tracked in GitHub issue #10.)
- (T3.2, semantics of injectable TLB faults: force a miss or fake a malfunction?, interim solution: lookup returns forced miss, but page walk still answers — machine remains correct, miss path only observable.)
- (T3.3, swap status encoding not specified, interim solution: 0=ok, 1=invalid slot, 2=invalid frame, 3=command status; status register readable.)
- (T3.3, how does the kernel report unserved page faults to the application?, interim solution: `UnservedPageFaultException` (RuntimeException) from `step()`, typical cause + cr2 + error code; machine restores previous context.)
- (T4.1, entry address not specified, interim solution: entry = base address of first segment; no `entry` directive.)
- (T4.1, comments and section names not defined, interim solution: comments from `;`, only `.text`/`.data`; `org` sets the location counter absolutely; movzx/movsx take optional `byte`/`word` keyword, default 8 bit.)
- (T4.2, default parameters of loader not specified, interim solution: RAM 64 MiB (minimum 1 MiB), 1024 swap slots, user stack 4 pages, kernel stack 2 pages; IDT/park page directly after the segments.)
- (T4.2, kernel direct map: full RAM below 0xC0000000, MMIO pages mapped identically (console user-readable, timer/swap kernel only); boot-info page at 0xC0001000 is filled only in T5.1.)
- (T5.1, IDT and park page need fixed addresses across all processes, interim solution: reserved pages 0x003FE000/0x003FF000 below conventional .text; programs that `org` there collide.)
- (T5.1, kernel register write on context switch does not appear in the CPU event stream (direct setters, §6 requires events), interim solution: golden test documents visible trap push/restore; own kernel events possibly with the observation layer (M7).)
- (T5.1, loader API for multiple processes: getPageDirectory()/getKernelStackTop() omitted (single-process concepts), `load()` returns the first process, frame pool from 0x2000 (boot info at 0x1000), maxProcesses default 64.)
- (T5.2, dispatch enforces IF in the resumed flags (ring 3 cannot `sti`, otherwise the timer could not wake sleep); the T5.1 golden test remains unchanged (12 events) because kernel register writes do not see the CPU event stream (see above).)
- (T5.2, unknown syscall number terminates the process with exit 0xFF and faultVector 0x80. The former write invalid-address interim is superseded by the virtual-page requirements; reproduced cross-page and swapped-page bugs are tracked in GitHub issue #5.)
- (T5.2, Java error handler for 0/6/13/14 vs. T3.3 PageFaultHandler: the kernel handler applies only to ring-3 faults, ring-0 faults throw IllegalStateException (kernel bug). IDT guest handlers would have priority (AGENTS.md 3.3).)
- (T5.2, `idle()` continues ticking devices (a waiting CPU must not block the timer); `run()` aborts at WAITING without a pending interrupt, the test script calls `idle()`.)
- (T5.3, quantum = timer period: the loader sets no default reload, tests configure `timer.setReload(quantum)` plus enable; every timer interrupt now preempts (round robin).)
- (T5.3, timing attribution: a dispatch within a delivery step charges its cycle to the incoming process; the invariant `turnaround = run + wait + blocked` is tested, finer-grained accounting follows with UI statistics.)
- (T5.4, snapshot format is versioned (magic `SYSS`, version 1); file access intentionally belongs to the UI module (AGENTS.md 3.2), `MachineSnapshot` works only on `byte[]`. Breakpoints travel with it.)
- (T6.1, comment and escape sequences in SysC not specified (AGENTS.md 5 mentions none), interim solution: no comments, no escapes; `asm` lines pass through raw. Add in M9 if needed.)
- (T6.2, non-void functions need at least one `return` with a value; functions that only run in infinite loops (`for(;;)`) are rejected. Conservative interim solution without path analysis.)
- (T6.2, global initializers only as constants (number, character, string for `char*`, negated number); `&global` is rejected. Conservative interim solution.)
- (T6.2, pointer arithmetic (`p+1`, `p-q`) is allowed and scaled by element size in T6.4; unsigned pointer comparisons are a code-generation decision (jb/ja), not a check.)
- (T6.3, local variables are not zeroed (C semantics); anyone reading uninitialized locals gets stack remnants. Golden tests read only initialized variables.)
- (T6.4, code-generation fix: local arrays now occupy element-wise slots (previously one slot, which overwrote ebp and the return address). Calling convention and asm access to globals are in `docs/sysc-codegen.md`.)
- (T6.5, fix: `iret` read the user stack after the CPL change (ring-3 return faulted on the kernel stack); now before it. Addresses are treated as unsigned 32-bit: `org`, layout counter, and segment guards accept kernel addresses (module region 0xE0000000, see `docs/sysc-codegen.md` §10).)
- (T6.6a, does every `cr3` write flush the TLB or only a write with a changed value?, interim solution: every write flushes (like the 80386, which always reloads `cr3`); switch to "only on change" if needed.)
- (T6.6, `page_victim` returns a candidate index (0..n-1), not a frame or page address; the four arrays are parallel and in load order. Conservative interpretation of §3.3; contract in `docs/upcalls.md` §6.)
- (T6.6, `sched_pick` validity: §3.3 mentions only "PID is ready"; additionally `current` (keep running process) and `-1` (nobody ready) are allowed because timer/yield paths read `-1` as "keep CPU". Confirmed by the requester. See `docs/upcalls.md` §3.)
- (T6.6, during an upcall vectors {0,6,13,14} are masked (IDT entry non-present, Java handler replaces), so an error in the guest never recursively hits a guest handler. Vector selection conservative; contract in `docs/upcalls.md` §5.)
- (T6.6, golden-test change after §7.3: `PagingSwapGoldenTest.moreVirtualPagesThanFramesRunWithoutDataLoss` expected `getFrameOf(DATA0_P)==0x7000`; the old value encoded a double-allocation bug (two pages on one frame, which `evict()` returned twice). After the fix page 2 legitimately occupies 0x7000 and the next eviction frees 0x8000 — expectation now 0x8000; regression test `PageFaultHandlerVictimTest.aFaultAfterAnEvictionGetsItsOwnFrame` added.)
- (T6.6, fix: the assembler added an empty segment at VA 0 for a module without `.data` content (guard `data.base >= 0` is always true because `base` defaults to 0); the kernel module loader rejected it ("leaves kernel space"). Now `.data` is appended only with `data.baseSet` (actually written bytes). Dummy globals in tests removed; regression test `AssemblerTest.omitsEmptyDataSegment`.)
- (T7.1/GUI-6, FlatLaf 3.4.1 (AGENTS.md §7 item 6 allows, no transitive dependencies) carries light/dark; logic is headless in the view model and unit-tested, Swing remains a thin layer; locale is normalized to de/en; session = magic "SES1" + version + language + theme + snapshot, with project documents and module records added in version 3; versions 1 and 2 remain readable; file access in UI module (AGENTS.md §3.2).)
- (T7.2, own side-effect-free page walk (`MemoryReader`) instead of `Mmu.translateAddress`, which changes A/D bits and the TLB and throws for non-present pages. The loader provides no symbols after `load()`, so disassembly shows target addresses instead of names (`setSymbols` prepared). Observation reads of views (hexdump/disassembly/stack) run through `PhysicalMemory.readByte/readWord` and fire `MemoryAccessEvent` — harmless in T7.2 (no listeners), the event list in T7.3 must hide own UI reads. The default machine loads a small example program so views have content.)
- (T7.3, executor with 10-ms batches, tempo 1..10000 (default 100, including idle cycles); views format snapshots under read lock, UI reads remain event-free. Micro-step only after manual step, resume executes the current breakpoint instruction once, reset preserves language/theme/current breakpoints; event list ring 100000 with kind/text filter. The example loops over the whole program so run produces visible register/event changes; the symbol test accordingly expects `jmp start`.)
- (T8.1, tree scope and invalidation while editing not defined, conservative interim solution: all 1024 PDEs and under every non-empty PDE all 1024 PTEs; P/RW/US/A/D/SW editable, no automatic flush. The view follows context switches; a manual process selection remains stable until the next switch, while a visible fault cause remains pinned until the user explicitly selects a process not terminated by a fault.)
- (T8.2, runtime frame count and pool state in the original snapshots were not specified; the original `MachineSnapshot.save` format therefore retains its documented limitation. GUI-6 session snapshot version 2 now preserves pool/handler state and retained programs for sessions. The explicit Apply pool rebuild still starts fresh and drops guest modules and custom timer settings; central Reset restores the session baseline.)

- (T9.2, assembler accepts `movzx`/`movsx` with `word` also for register sources, but the CPU then causes #UD; are 16-bit memory sources valid?, interim solution: the manual distinguishes register and memory sources and points to runtime #UD; align assembler/ISA later.)
- (GUI-6a, install button for page-replacement modules on machines without a frame pool: disable or show an error on click?, interim solution: error message on click (understandable, machine unchanged); deactivation including tooltip hint possibly with GUI-6b.)
- (T9.2, EBNF allows only one expression in the `for` initializer, parser and code generator also accept declarations?, interim solution: the manual describes implemented declaration behavior; align EBNF later.)
- (T9.2, entry address is the base of the first segment, not automatically `start`/`_start`?, interim solution: the manual documents actual loader behavior and places entry code first.)
- (T9.2, assembler syntax for base registers and kernel `org` is not described in ISA.md?, interim solution: the manual names base registers first and kernel addresses as a single `org` literal; add to ISA.md later.)
- (T9.2, SysC lexer accepts backslash as a normal character, EBNF excludes it; no escapes exist?, interim solution: the manual deliberately documents no escape sequences and no comments.)
- (GUI-3, trigger build on a pure language change without text change?, interim solution: yes, because the build language changes; still only on step/start, not automatically on switching.)
- (GUI-4, should the Java source code of existing default components additionally be shown read-only?, interim solution: system documents show active implementation and configuration, but no Java source code; a separate Java-source view remains open.)

## Suggestions

- (T8.2, extend the Java `PageFaultHandler` with `onProcessExit(cr3)` to deregister terminated address spaces and release their frames; until now they remain occupied until eviction, and per-process keys make the accounting visible.)
- (T5.4/T7.1, stream RAM snapshots instead of saving them through `ByteArrayOutputStream` with multiple copies; with 256 MiB RAM the `AppModel` start already failed in the stress test with a 1 GiB heap before the T8.1 view, with 3 GiB it ran.)
- (Task, suggestion, rationale)
