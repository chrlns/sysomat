# TeaVM 0.17 WasmGC spike (issue #115)

Investigative spike evaluating TeaVM 0.17.x with the `WEBASSEMBLY_GC`
target as a possible alternative or complement to the JavaScript backend
for `sysomat-core` and `sysomat-lang`. This document is the spike report:
architecture, exact build/run commands, environment, raw measurements,
interop findings, limitations, and a recommendation.

**Result in short:** WasmGC works. The complete core/lang functionality
used by the vertical slice compiles and runs correctly under
`WEBASSEMBLY_GC`, the JS/Wasm boundary sustains microsecond-scale state
requests, and no blocker was found. **The recommendation is to retain
the JavaScript backend and not invest in a WasmGC backend now**: across
two environments (shared Xeon VM and the requester's Apple M3 Max) plus
a real browser check, WasmGC's measured advantages sit below the human
perception threshold or in workloads that are already interactive fast
on JS, while the UX hot path (startup, interpreter, UI cycle) favors JS
or ties. WasmGC remains a documented option with explicit revisit
triggers; see sections 6.7, 6.8, and 8.

## 1. Questions and answers

1. **Can the required core/lang functionality and JS interoperability be
   compiled and run with WasmGC?**
   Yes. TeaVM 0.17.1 compiles `sysomat-core`, `sysomat-lang`, and the
   spike facade to WasmGC without modifications to the existing modules
   and without compiler errors. The translated machine boots, runs
   programs, handles syscalls and page faults, produces console output,
   compiles SysC, and saves/restores snapshots. Correctness output is
   identical to the JS target (section 6.2).
2. **Can a minimal browser UI obtain machine-state data across the
   JS/Wasm boundary with millisecond-scale latency, and how does that
   compare with the JS backend?**
   Yes, with large headroom. A coarse-grained state request
   (`getMachineView`, 13 registers + CPU state + logical time as one
   string) costs about 0.7–2.0 µs median depending on environment and
   target; a simulated UI cycle (50 instructions + state + console)
   costs roughly 39–72 µs median. All values are far below the
   millisecond scale, in the sandbox as well as on the requester's
   Apple M3 Max and in a real browser (sections 6.3, 6.7, 6.8). Browser
   timer clamping and rendering are discussed in section 7.

## 2. Architecture

The spike adds one new module, `sysomat-teavm-spike`, which is
**deliberately not listed in the parent `pom.xml` `<modules>`**: the
production build (`mvn -q verify`) is untouched, and the prototype cannot
leak into the fat JAR or the Swing UI. The module contains:

```
sysomat-teavm-spike/
  pom.xml                         pins TeaVM 0.17.1, profiles js + wasm-gc
  src/main/java/pub/source/sysomat/spike/SpikeFacade.java
  src/main/web/index.html         minimal demo UI (vanilla JS, no libraries)
  src/main/web/app.js
  src/main/web/style.css
  src/main/web/benchmark.mjs      Node benchmark harness (both targets)
  src/main/web/interop-probe.mjs  JS/Wasm boundary behavior probe
  scripts/run-demo.sh             assembles target/demo for local serving
```

`SpikeFacade` is a coarse-grained, static facade around core/lang with
operations `init`, `assemble`, `compileSysc`, `loadProgram`, `step`,
`run`, `getRegister`, `getMachineView`, `getConsoleText`, `getCpuState`,
`saveSnapshot`, `restoreSnapshot`, `getLastError`. All methods are
annotated with `@JSExport` (org.teavm.jso) and use only primitives,
`String`, and `byte[]` across the boundary — the types both backends
convert. Errors are reported via `getLastError()` instead of thrown
exceptions, because exception transport differs between backends and is
itself an interop variable. The AGENTS.md layer rules and forbidden-API
boundaries are unchanged; the facade only calls public core/lang APIs
from a separate module.

Both targets are compiled from the **same Java source** with the **same
TeaVM version (0.17.1)** and the **same settings** (default optimization
level SIMPLE, no minification, no debug info), so the comparison is
controlled. The production `teavm` profile in core/lang keeps its
independent TeaVM 0.14.1 pin; nothing existing was modified.

### Maven configuration for WEBASSEMBLY_GC (pinned 0.17.1)

```xml
<properties>
  <teavm.version>0.17.1</teavm.version>
</properties>
<!-- profile wasm-gc, teavm-maven-plugin: -->
<configuration>
  <mainClass>pub.source.sysomat.spike.SpikeFacade</mainClass>
  <targetDirectory>${project.build.directory}/teavm-wasm</targetDirectory>
  <targetFileName>sysomat-spike.wasm</targetFileName>
  <targetType>WEBASSEMBLY_GC</targetType>
  <minifying>false</minifying>
  <debugInformationGenerated>false</debugInformationGenerated>
  <sourceMapsGenerated>false</sourceMapsGenerated>
</configuration>
<!-- plus a second execution of goal copy-webassembly-gc-runtime with
     runtimeFileName sysomat-spike.wasm-runtime.js; the runtime glue is
     NOT emitted by the compile goal alone. -->
```

The JS target uses the same plugin with `<targetType>JAVASCRIPT</targetType>`
and `<targetFileName>sysomat-spike.js</targetFileName>`. Both profiles are
in `sysomat-teavm-spike/pom.xml`.

## 3. Build and run (exact commands)

Prerequisites: JDK 25, Maven 3.9+, Node.js 22+ (for benchmarks; Node 22
ships V8 with WasmGC enabled).

```sh
# 1. Install core/lang into the local repository (spike is standalone):
mvn -q install -DskipTests

# 2. Build both spike targets with TeaVM 0.17.1:
mvn -f sysomat-teavm-spike/pom.xml -q process-classes -Pjs,wasm-gc

# Artifacts:
#   sysomat-teavm-spike/target/teavm-js/sysomat-spike.js
#   sysomat-teavm-spike/target/teavm-wasm/sysomat-spike.wasm
#   sysomat-teavm-spike/target/teavm-wasm/sysomat-spike.wasm-runtime.js

# 3. Run the benchmark (correctness check + all workloads, Markdown to stdout):
node sysomat-teavm-spike/src/main/web/benchmark.mjs \
  sysomat-teavm-spike/target/teavm-js \
  sysomat-teavm-spike/target/teavm-wasm

# 4. Probe JS/Wasm boundary behavior (copies, conversions, error cases):
node sysomat-teavm-spike/src/main/web/interop-probe.mjs \
  sysomat-teavm-spike/target/teavm-js \
  sysomat-teavm-spike/target/teavm-wasm

# 5. Assemble and run the browser demo:
sysomat-teavm-spike/scripts/run-demo.sh
cd sysomat-teavm-spike/target/demo
python3 -m http.server 8080
# open http://localhost:8080/ in a WasmGC-capable browser
# (Chrome/Edge 119+, Firefox 120+, Safari 18+)
```

The demo needs a static file server only because browsers refuse Wasm
loading from `file://` URLs; there is no application server component
(AGENTS.md section 2.3). The demo offers backend selection (WasmGC/JS),
assemble & load, step/run/pause/reset controls, a register view, console
output, and a latency probe.

## 4. Environment

Measurements were taken in a cloud sandbox, not on the requester's
machine; treat absolute numbers as indicative and reproduce locally:

- Node.js v22.24.0 (V8 with WasmGC; same engine family as Chrome/Edge)
- Linux 6.18.62 x64, 5 vCPUs, 5.9 GiB RAM
- CPU: Intel Xeon Platinum 8581C @ 2.30 GHz (shared/virtualized)
- TeaVM 0.17.1 for both targets, default optimization (SIMPLE),
  unminified, no debug info
- Temurin JDK 25.0.5.1 to compile the Java sources (class file v69;
  TeaVM 0.17.1 accepts it)
- Date: 2026-12-30

**Four complete benchmark runs** were executed in this environment to
assess run-to-run variance on the shared CPU. Sections 6.1–6.6 show one
representative run (run 1); section 6.7 aggregates all four runs
(mean/min/max per metric). The complete raw output of every run is
preserved in `docs/teavm-wasm-spike-runs/run1.md` … `run4.md`.
Section 6.8 adds a second environment: four runs on the requester's
Apple M3 Max (`macbook-run1.md` … `macbook-run4.md`) plus a real
browser check.

No browser was available in the sandbox. Execution was verified in
Node.js, which uses the same V8 WasmGC implementation as Chromium;
DOM rendering cost is therefore not included in the numbers (section 7).

## 5. Vertical slice coverage

| Issue #115 requirement | Status |
|---|---|
| Pin exact TeaVM 0.17.x + document WEBASSEMBLY_GC config | Done (0.17.1, section 2) |
| Facade with `assemble`, `loadProgram`, `step`, `getMachineView` | Done, plus `run`, `compileSysc`, snapshot ops |
| Minimal UI: step/run, register view, console | Done (`src/main/web/`) |
| Load WasmGC module + glue in a browser, JS owns DOM | Demo provided; executed in Node/V8, browser run documented |
| Exercise `byte[]` boundary (program/snapshot) | Done; `Int8Array` copies both directions (section 6.4) |
| Benchmark: call latency, UI latency, startup, throughput, sizes | Done (section 6) |
| Correctness vs JS target incl. snapshot round trip | Done; all checks match (section 6.2) |
| Report + demo + recommendation | This document |

## 6. Measurements

Sections 6.1–6.6 show one representative run (run 1 of 4); section 6.7
aggregates all four runs. Raw outputs of every run are in
`docs/teavm-wasm-spike-runs/`.

### 6.1 Transfer sizes

| Artifact | Raw | Gzip -9 | Brotli |
|---|---|---|---|
| JS target (`sysomat-spike.js`) | 1619.5 KiB | 252.3 KiB | 190.5 KiB |
| WasmGC target (`sysomat-spike.wasm`) | 1054.2 KiB | 341.9 KiB | 262.8 KiB |
| WasmGC runtime (`sysomat-spike.wasm-runtime.js`) | 39.9 KiB | 9.0 KiB | 8.1 KiB |
| WasmGC total (wasm + runtime) | 1094.1 KiB | 350.9 KiB | – |

WasmGC is smaller raw (~32% less) but larger once gzipped (~39% more);
the JS target compresses better. Both are unminified spike artifacts;
minification changes the ratios.

### 6.2 Correctness comparison (same workload on both targets)

| Check | JS | WasmGC | Match |
|---|---|---|---|
| program image length | 240 | 240 | yes |
| executed steps | 7 | 7 | yes |
| final CPU state | 2 (STOPPED) | 2 (STOPPED) | yes |
| console output | `"Hello World\n"` | `"Hello World\n"` | yes |
| machine view (13 registers + state + time) | identical | identical | yes |
| snapshot length | 8389107 | 8389107 | yes |
| snapshot restore ok | true | true | yes |
| machine view after restore | identical | identical | yes |
| SysC output length | 1737 | 1737 | yes |

The benchmark aborts on any mismatch; none occurred. This covers
assembler, binary format round trip, loader/boot, CPU execution, syscall
console output, snapshot save/restore, and SysC compilation.

### 6.3 Latency (median/p95 over batches, after warmup)

Fine-grained `getRegister(6)` (one int across the boundary):

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 0.01 µs | 0.16 µs | 0.01 µs | 0.61 µs |
| WasmGC | 0.04 µs | 0.17 µs | 0.04 µs | 0.88 µs |

Coarse-grained `getMachineView()` (state string across the boundary):

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 2.19 µs | 9.91 µs | 0.90 µs | 19.54 µs |
| WasmGC | 1.50 µs | 3.80 µs | 1.19 µs | 10.06 µs |

Simulated UI cycle `run(50)` + `getMachineView()` + `getConsoleText()`
(backend portion only, no DOM):

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 62.67 µs | 282.10 µs | 29.01 µs | 713.26 µs |
| WasmGC | 69.30 µs | 168.02 µs | 36.19 µs | 477.55 µs |

Interpretation (single run; four-run aggregates in section 6.7): both
targets answer state requests in the **microsecond** range, three orders
of magnitude below the millisecond-scale requirement. Fine-grained calls
are cheapest on JS (direct JS function call); coarse string-producing
calls are somewhat cheaper and less spread on WasmGC. For the simulated
UI cycle the single run showed JS marginally ahead in the median — the
four repeated runs revised this to a **statistical tie** (section 6.7),
while WasmGC's p95 tail latency was consistently lower in every run.
p95 values on a shared virtualized CPU are noisy; medians are the more
reliable column, which is why section 6.7 reports both.

### 6.4 Sustained throughput

CPU instruction batches (compute-heavy loop, 16M instructions):

| Target | Wall time | Throughput |
|---|---|---|
| JS | 6382 ms | 2.5 M instr/s |
| WasmGC | 7769 ms | 2.1 M instr/s |

Paging/TLB activity (sweep over 32 data pages, 32 > 16 TLB entries):

| Target | Wall time | Throughput |
|---|---|---|
| JS | 52.7 ms | 1.3 M instr/s |
| WasmGC | 65.7 ms | 1.1 M instr/s |

Assembler (generated ~1334-line source, 50 iterations):

| Target | Per iteration |
|---|---|
| JS | 15.86 ms |
| WasmGC | 4.24 ms (3.7× faster) |

SysC compilation (parser + analyzer + codegen, 50 iterations):

| Target | Per iteration |
|---|---|
| JS | 0.253 ms |
| WasmGC | 0.077 ms (3.3× faster) |

Snapshot save/restore round trip (8.00 MiB snapshot, includes the
byte[] boundary copy; 10 iterations):

| Target | Save avg | Restore avg |
|---|---|---|
| JS | 41.78 ms | 28.11 ms |
| WasmGC | 34.30 ms | 20.23 ms |

Startup (cold, fresh process, median of 5):

| Target | Median | Min | Max |
|---|---|---|---|
| JS (module load/eval) | 47.6 ms | 46.1 ms | 49.0 ms |
| WasmGC (compile + instantiate) | 77.0 ms | 72.3 ms | 79.5 ms |

Interpretation (single run; four-run aggregates in section 6.7): the CPU
interpreter hot path is faster on JS (~12% in the four-run mean), while
compiler workloads (assembler, SysC) are 3.2–4.0× faster on WasmGC —
consistent with WasmGC's strength on allocation-heavy, pointer-rich code
and JS's mature JIT for the interpreter loop. Snapshot round trips are
moderately faster on WasmGC. Cold startup clearly favors JS; browsers
additionally stream-compile Wasm, which narrows the gap.

### 6.5 JS/Wasm boundary behavior (interop probe, both targets)

Empirically verified with `interop-probe.mjs`:

- `byte[]` returns as **`Int8Array`** on both targets; passing it back is
  accepted. **Copies, not views**: mutating the returned array is not
  visible to later calls, and each `saveSnapshot()` returns a fresh
  array. Budget the copy cost for large data (the 8 MiB snapshot copy is
  included in the section 6.4 numbers).
- Plain JS arrays are accepted where `byte[]` is expected (converted);
  `null` arrives as an empty array (the facade reported "binary too
  short" — an application-level error, not a crash).
- A string passed for an `int` parameter is coerced to `0` on both
  targets; wrong types are not reliably rejected at the boundary, so the
  facade validates at the application level.
- Unicode strings cross the boundary without errors on both targets.
- A 1 MB string argument costs 11.6 ms (JS) / 17.9 ms (WasmGC) for an
  assemble call — large string transfer is noticeable and should be
  avoided in UI hot paths.
- Calling a non-existent export raises a plain `TypeError` on both.
- Design consequence: the facade deliberately transports `long` values
  (logical time) inside strings, not as `bigint`, and avoids `@JSBody`
  inline JS entirely so one source compiles to both targets. Object
  references, JS class instances, and by-reference array sharing are not
  used; per TeaVM's documented WasmGC constraints, arbitrary JS object
  graphs cannot be passed into Wasm and arrays cannot be shared by
  reference.

### 6.6 Compiler/interop errors

**None.** TeaVM 0.17.1 compiled all reachable core/lang/facade code for
`WEBASSEMBLY_GC` on the first attempt, including Java 25 class files
(v69), exceptions, in-memory streams, and the full machine wiring. No
reproduction case for a compiler failure exists because no failure
occurred. The only build issue encountered was configuration-level: the
WasmGC runtime glue (`*.wasm-runtime.js`) is emitted by the separate
`copy-webassembly-gc-runtime` goal, not by `compile` — documented in
section 2.

### 6.7 Four-run statistics (variance check)

The complete benchmark was repeated four times in the same environment
(raw outputs: `docs/teavm-wasm-spike-runs/run1.md` … `run4.md`).
Correctness checks matched in all four runs. The table below reports the
mean over the four runs with the observed min–max range; latency values
are the per-run medians/p95, throughput and compiler values are per-run
averages as printed by the harness.

| Metric | JS mean (min–max) | WasmGC mean (min–max) | Consistent winner |
|---|---|---|---|
| Startup, cold median | **46.7 ms** (45.1–48.2) | 81.1 ms (77.0–84.3) | JS, all 4 runs |
| CPU interpreter throughput | **2.35 M instr/s** (2.3–2.5) | 2.10 M instr/s (2.1–2.1) | JS, all 4 runs |
| Paging throughput | 1.28 M instr/s (1.2–1.3) | 1.23 M instr/s (1.1–1.3) | tie |
| UI cycle median | 67.9 µs (62.7–77.3) | 71.6 µs (68.7–76.7) | **tie** (WasmGC ahead in run 4) |
| UI cycle p95 | 297.8 µs (282–339) | **178.1 µs** (168–186) | WasmGC, all 4 runs |
| `getRegister` median | **0.01 µs** (0.01–0.01) | 0.05 µs (0.04–0.06) | JS (both negligible) |
| `getMachineView` median | 2.05 µs (1.6–2.2) | **1.65 µs** (1.5–1.8) | WasmGC, all 4 runs |
| `getMachineView` p95 | 8.3 µs (7.0–9.9) | **3.5 µs** (3.3–3.8) | WasmGC, all 4 runs |
| Assembler per iteration | 17.1 ms (15.9–18.9) | **4.3 ms** (4.1–4.6) | WasmGC, all 4 runs (~4.0×) |
| SysC per iteration | 0.256 ms (0.247–0.265) | **0.079 ms** (0.074–0.083) | WasmGC, all 4 runs (~3.2×) |
| Snapshot save avg | 43.5 ms (41.8–45.2) | **35.0 ms** (34.3–35.7) | WasmGC, all 4 runs |
| Snapshot restore avg | 27.4 ms (26.4–28.6) | **20.4 ms** (19.4–21.8) | WasmGC, all 4 runs |

Key corrections relative to the single run in sections 6.3–6.4:

- **UI cycle median is a statistical tie**, not a JS win: the per-run
  medians overlap heavily (JS 62.7–77.3 µs, WasmGC 68.7–76.7 µs), and
  WasmGC was ahead in run 4. What *is* consistent across all four runs
  is WasmGC's lower p95 tail latency (178 vs 298 µs mean) — WasmGC
  produces fewer slow outliers on this shared CPU.
- The JS interpreter advantage is ~12% in the four-run mean (not ~20%
  as the single run suggested), but consistent in direction in every
  run.
- Startup and the compiler-workload advantages replicate cleanly;
  transfer sizes are deterministic and identical across runs.

### 6.8 Second environment: Apple M3 Max, plus a real browser check

The requester repeated the full benchmark four times on their own
machine and tested the browser demo. Raw outputs:
`docs/teavm-wasm-spike-runs/macbook-run1.md` … `macbook-run4.md`.
Correctness checks matched in all four runs; transfer sizes are
identical to the sandbox (deterministic artifacts).

Environment: Apple M3 Max (14 cores), 96 GiB RAM, macOS (darwin 25.6.0
arm64), Node.js v26.15.1, 2026-12-30. Table: four-run means with
min–max ranges, next to the sandbox means from section 6.7.

| Metric | Sandbox JS / WasmGC | MacBook JS | MacBook WasmGC | MacBook winner |
|---|---|---|---|---|
| Startup, cold median | 46.7 / 81.1 ms | 23.5 ms (23.0–23.9) | **21.3 ms** (21.1–21.8) | WasmGC, all 4 runs (~9%) |
| UI cycle median | 67.9 / 71.6 µs (tie) | **38.9 µs** (38.3–40.0) | 43.6 µs (38.0–47.2) | JS in 3 of 4 runs |
| UI cycle p95 | 297.8 / **178.1 µs** | 142.9 µs (136–147) | **110.5 µs** (109.6–111.6) | WasmGC, all 4 runs |
| `getMachineView` median | 2.05 / **1.65 µs** | **0.72 µs** (0.71–0.75) | 1.21 µs (1.20–1.22) | JS, all 4 runs |
| `getMachineView` p95 | 8.3 / **3.5 µs** | 2.18 µs (2.13–2.26) | **1.89 µs** (1.85–1.98) | WasmGC, all 4 runs |
| CPU interpreter | **2.35** / 2.10 M instr/s | **3.23 M** (2.7–3.4) | 2.93 M (2.9–3.0) | JS on mean; noisy, WasmGC ahead in run 2 |
| Paging throughput | 1.28 / 1.23 M instr/s | **1.98 M** (1.8–2.1) | 1.78 M (1.7–1.8) | JS slight |
| Assembler per iteration | 17.1 / **4.3 ms** | 10.3 ms (10.2–10.5) | **2.20 ms** (2.18–2.21) | WasmGC, all 4 runs (~4.7×) |
| SysC per iteration | 0.256 / **0.079 ms** | 0.116 ms (0.115–0.117) | **0.060 ms** (0.059–0.061) | WasmGC, all 4 runs (~1.9×) |
| Snapshot save avg | 43.5 / **35.0 ms** | 20.1 ms (20.1–20.2) | **19.5 ms** (19.4–19.7) | WasmGC slight, all 4 runs |
| Snapshot restore avg | 27.4 / **20.4 ms** | 13.2 ms (13.2–13.2) | **8.8 ms** (8.6–9.1) | WasmGC, all 4 runs (~34%) |

**Browser check (same MacBook, single run each):** the demo's latency
probe (batch timing, 75,000 state requests) reported p95 ≈ **3 µs on
WasmGC vs ≈ 6 µs on JS** per state request. The browser name/version
was not recorded; treat as an indicative single data point. Both values
are far below any frame budget.

Key observations:

- **Two sandbox conclusions reverse on real hardware.** Startup favored
  JS strongly in the sandbox (46.7 vs 81.1 ms) but favors WasmGC on the
  M3 Max (21.3 vs 23.5 ms, all four runs) — the newer Node/V8 compiles
  Wasm faster, and the sandbox's shared CPU penalized it. The
  `getMachineView` median favored WasmGC in the sandbox but favors JS
  on the M3 Max (0.72 vs 1.21 µs, all four runs).
- **The p95 tail-latency advantage of WasmGC replicates everywhere**:
  sandbox Node, MacBook Node, and the real browser (3 vs 6 µs). This is
  the most robust relative finding of the spike.
- **The interpreter comparison is noisy on the M3 Max**: JS ranges
  2.7–3.4 M instr/s across runs while WasmGC stays at 2.9–3.0 M; JS wins
  the mean but WasmGC was ahead in one of four runs.
- **Compiler and snapshot advantages replicate** (assembler ~4.7×, SysC
  ~1.9×, restore ~34% faster on WasmGC), with smaller SysC margin than
  in the sandbox.
- Absolute levels matter for the decision: on the M3 Max, JS assembles
  ~1300 lines in ~10 ms and compiles SysC in ~0.12 ms — already
  interactive without WasmGC.

## 7. Limitations

- **No real browser run in this environment.** Execution was verified in
  Node.js 22 (V8), which shares the WasmGC engine with Chromium. DOM
  rendering, `requestAnimationFrame`/vsync alignment, and browser timer
  clamping (typically ≥100 µs resolution in Chrome, ≥1 ms in Firefox
  without cross-origin isolation, sometimes clamped to 100 ms in
  background tabs) are explicitly out of scope for the numbers above.
  The demo's latency probe therefore times **batches** of state requests
  and divides, because single microsecond-scale calls always read
  0.0 ms under clamping — a 0.0 ms single-call reading means "below
  timer resolution", not "instant". Backend latency (µs scale) and UI
  frame latency (ms scale) must not be conflated.
- **Shared virtualized CPU.** Four repeated runs show meaningful
  run-to-run variance (section 6.7); p95/spread values are noisy and
  absolute throughput numbers are indicative, not a procurement-grade
  benchmark. Reproduce on the target machine before deciding — the
  relative JS-vs-WasmGC comparison on one machine is the meaningful
  signal.
- **Default optimization (SIMPLE), unminified.** A production comparison
  should re-run with full optimization and minification on both targets.
- **Prototype scope.** No full WebUI, no golden-test suite ported to the
  browser, no SysC kernel-module workloads, no memory/GC instrumentation
  beyond what Node exposes. Snapshot coverage is one program; legacy
  snapshot formats were not exercised across the boundary.
- The spike module is not part of the reactor and gets no CI coverage;
  that is intentional for a prototype (issue #115 non-goals).

## 8. Recommendation

**Retain the JavaScript backend. Do not invest in a WasmGC backend
now.** WasmGC is technically proven (section 6) and remains a
documented option, but its measured advantages do not justify the
integration effort for this application. This is the "retain JS"
outcome among the options issue #115 offered, based on measurements in
two environments plus a real browser check (sections 6.7, 6.8) — not on
a vendor preference.

The decision weighting follows the requester's prioritization: the
UX-relevant metrics — **UI cycle, startup, and CPU interpreter** — are
the primary criteria; compiler-workload throughput is secondary for
interactive simulation.

Reasoning from the measurements:

1. **The UX hot path favors JS or ties.** On the requester's M3 Max,
   JS leads the UI cycle median (38.9 vs 43.6 µs, 3 of 4 runs), the
   `getMachineView` median (0.72 vs 1.21 µs, all 4 runs), and the
   interpreter throughput (3.23 vs 2.93 M instr/s mean, though noisy).
   In the sandbox the UI cycle was a tie and the interpreter favored JS
   by ~12%. Nowhere does WasmGC win a UX-hot-path metric clearly and
   consistently.
2. **WasmGC's remaining wins sit below the human perception threshold
   or on rare operations.** Its most robust finding — better p95 tail
   latency — replicates in all three environments (browser: 3 vs 6 µs),
   but both values are orders of magnitude below a frame budget.
   Startup on the M3 Max favors WasmGC by ~2 ms (21.3 vs 23.5 ms),
   imperceptible; snapshot restore is ~34% faster (8.8 vs 13.2 ms) but
   is an on-demand operation.
3. **The compiler advantages are real but not decision-relevant at
   current workloads.** WasmGC assembles ~4.7× and compiles SysC ~1.9×
   faster on the M3 Max — but JS already assembles ~1300 lines in
   ~10 ms and SysC in ~0.12 ms, firmly interactive. A 4.7× speedup of
   an already-imperceptible wait changes no user experience.
4. **The costs of adoption are real:** a 2023+ browser baseline
   (WasmGC), a second build target with runtime glue, a doubled test
   matrix, and more complex interop (array copies instead of views, no
   shared references). For a teaching tool on arbitrary student
   hardware, the universal JS backend is also the safer baseline.
5. **Feasibility is proven and preserved.** The same facade source
   compiles to both targets with TeaVM 0.17.1, correctness output is
   identical in every run, and the `byte[]` boundary semantics are
   documented. Should the revisit triggers below ever fire, adopting
   WasmGC is an engineering task, not a research project — the spike
   module and this report are the starting point.

**Revisit triggers** (when to re-open the WasmGC question):

- Large SysC projects become a routine *interactive* compile workload
  (e.g. students compiling multi-thousand-line units in a future
  WebUI), where JS compile times actually become perceptible.
- Snapshot save/restore becomes a hot, frequent workflow rather than an
  on-demand feature.
- The target audience is restricted to WasmGC-capable browsers, removing
  the baseline concern.
- A visualization need emerges where p95 tail latency (not median)
  drives perceived smoothness at scales above the current µs measurements.

Suggested follow-up (not part of this spike): none required for the
backend decision. If a future WebUI (issue #101) materializes, re-run
this benchmark on the actual target devices with full optimization and
minification before finalizing the backend choice. Any production WebUI
remains a separate implementation decision (issues #101, #115
non-goals).

## 9. Verification instructions (for the requester)

1. `mvn -q verify` — must behave exactly as before this spike (the spike
   module is not in the reactor). Note: in a font-less environment the
   pre-existing Swing UI tests fail with "Fontconfig head is null";
   that is unrelated to this spike (no existing file was modified).
2. `mvn -q install -DskipTests && mvn -f sysomat-teavm-spike/pom.xml -q process-classes -Pjs,wasm-gc`
   — both targets build; artifacts listed in section 3 appear.
3. `node sysomat-teavm-spike/src/main/web/benchmark.mjs sysomat-teavm-spike/target/teavm-js sysomat-teavm-spike/target/teavm-wasm`
   — prints the correctness table (all "yes") and all benchmark tables.
   For variance-aware numbers, repeat four times and compare means:
   ```sh
   for i in 1 2 3 4; do
     node sysomat-teavm-spike/src/main/web/benchmark.mjs \
       sysomat-teavm-spike/target/teavm-js \
       sysomat-teavm-spike/target/teavm-wasm > bench-run$i.md
   done
   ```
   The harness prints CPU/Node/environment info in the report header;
   compare primarily the relative JS-vs-WasmGC values measured on your
   own machine, not the absolute sandbox figures in this report.
4. `sysomat-teavm-spike/scripts/run-demo.sh`, then serve
   `sysomat-teavm-spike/target/demo` with any static file server and open
   it in a browser: load each backend, assemble & load the default
   program, run it, watch "Hello World" appear in the console panel and
   the register view change; try the latency probe on both backends.

## Appendix: raw benchmark outputs

The complete, unedited output of all four benchmark runs is preserved
next to this report:

| File | Content |
|---|---|
| `docs/teavm-wasm-spike-runs/run1.md` | Full raw output, run 1 (the representative run shown in sections 6.1–6.6) |
| `docs/teavm-wasm-spike-runs/run2.md` | Full raw output, run 2 |
| `docs/teavm-wasm-spike-runs/run3.md` | Full raw output, run 3 |
| `docs/teavm-wasm-spike-runs/run4.md` | Full raw output, run 4 |
| `docs/teavm-wasm-spike-runs/macbook-run1.md` … `macbook-run4.md` | Full raw outputs of the four runs on the requester's Apple M3 Max (section 6.8), supplied by the requester |

Each file contains the environment header, transfer sizes, startup,
the correctness comparison (all checks matched in every run), call
latencies, and all throughput tables exactly as printed by
`benchmark.mjs`. Section 6.7 aggregates the four sandbox runs into
mean/min/max statistics; section 6.8 does the same for the MacBook runs
and records the browser data point.
