# TeaVM 0.17 WasmGC spike (issue #115)

Investigative spike evaluating TeaVM 0.17.x with the `WEBASSEMBLY_GC`
target as a possible alternative or complement to the JavaScript backend
for `sysomat-core` and `sysomat-lang`. This document is the spike report:
architecture, exact build/run commands, environment, raw measurements,
interop findings, limitations, and a recommendation.

**Result in short:** WasmGC works. The complete core/lang functionality
used by the vertical slice compiles and runs correctly under
`WEBASSEMBLY_GC`, the JS/Wasm boundary sustains microsecond-scale state
requests, and no blocker was found. The recommendation is to **retain the
JavaScript backend as the default for a future WebUI and keep WasmGC as a
demonstrated, working alternative** ("support both", default JS); see
section 8 for the reasoning.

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
   string) costs 1.5–2.2 µs median on both targets; a simulated UI cycle
   (50 instructions + state + console) costs 63–69 µs median. Both are
   far below the millisecond scale. Details in section 6.3; browser timer
   clamping and rendering are discussed in section 7.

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

Interpretation: both targets answer state requests in the
**microsecond** range, three orders of magnitude below the
millisecond-scale requirement. Fine-grained calls are cheapest on JS
(direct JS function call); coarse string-producing calls are somewhat
cheaper and less spread on WasmGC. p95 values on a shared virtualized
CPU are noisy; medians are the reliable column.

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

Interpretation: the CPU interpreter hot path is ~20% faster on JS,
while compiler workloads (assembler, SysC) are 3.3–3.7× faster on
WasmGC — consistent with WasmGC's strength on allocation-heavy,
pointer-rich code and JS's mature JIT for the interpreter loop. Snapshot
round trips are moderately faster on WasmGC. Cold startup favors JS;
browsers additionally stream-compile Wasm, which narrows the gap.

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

## 7. Limitations

- **No real browser run in this environment.** Execution was verified in
  Node.js 22 (V8), which shares the WasmGC engine with Chromium. DOM
  rendering, `requestAnimationFrame`/vsync alignment, and browser timer
  clamping (typically ≥1 ms resolution, sometimes clamped to 100 ms in
  background tabs) are explicitly out of scope for the numbers above;
  the demo's latency probe exists to measure them on real hardware.
  Backend latency (µs scale) and UI frame latency (ms scale) must not be
  conflated.
- **Shared virtualized CPU, single run.** p95/spread values are noisy;
  absolute throughput numbers are indicative, not a procurement-grade
  benchmark. Reproduce on the target machine before deciding.
- **Default optimization (SIMPLE), unminified.** A production comparison
  should re-run with full optimization and minification on both targets.
- **Prototype scope.** No full WebUI, no golden-test suite ported to the
  browser, no SysC kernel-module workloads, no memory/GC instrumentation
  beyond what Node exposes. Snapshot coverage is one program; legacy
  snapshot formats were not exercised across the boundary.
- The spike module is not part of the reactor and gets no CI coverage;
  that is intentional for a prototype (issue #115 non-goals).

## 8. Recommendation

**Retain the JavaScript backend as the default for a future WebUI;
keep WasmGC as a demonstrated, working alternative (support both, default
JS). Do not stop — no blockers were found.**

Reasoning from the measurements:

1. **Feasibility is proven.** The same facade source compiles to both
   targets with TeaVM 0.17.1; correctness output is identical; the
   `byte[]` boundary works with known copy semantics. Choosing WasmGC
   later is an option, not a research project.
2. **The interpreter hot path favors JS** (~20% more instr/s), and the
   simulator's interactive core is exactly that hot path. JS also wins
   cold startup (48 vs 77 ms) and gzipped transfer size (252 vs 351 KiB)
   and runs in every browser, including ones without WasmGC.
3. **WasmGC's advantage is real but situational**: 3.3–3.7× faster
   assembler/SysC compilation and moderately faster snapshot round
   trips. If a future WebUI makes large SysC compiles interactive, a
   WasmGC backend (or a WasmGC-compiled compiler service module) becomes
   attractive.
4. **Latency is a non-issue on both**: state requests are µs-scale, so
   the millisecond-scale UI requirement is met regardless of backend.
5. **Risk**: WasmGC requires a 2023+ browser baseline and adds a runtime
   glue file; the JS backend is TeaVM's mature target. For a teaching
   tool running on arbitrary student hardware, JS is the safer default.

Suggested follow-up (not part of this spike): re-run the benchmark with
full optimization/minification and in a real browser on the requester's
machine; if compiler latency then matters, prototype a dual-backend
WebUI behind the facade shown here. Any production WebUI remains a
separate implementation decision (issues #101, #115 non-goals).

## 9. Verification instructions (for the requester)

1. `mvn -q verify` — must behave exactly as before this spike (the spike
   module is not in the reactor). Note: in a font-less environment the
   pre-existing Swing UI tests fail with "Fontconfig head is null";
   that is unrelated to this spike (no existing file was modified).
2. `mvn -q install -DskipTests && mvn -f sysomat-teavm-spike/pom.xml -q process-classes -Pjs,wasm-gc`
   — both targets build; artifacts listed in section 3 appear.
3. `node sysomat-teavm-spike/src/main/web/benchmark.mjs sysomat-teavm-spike/target/teavm-js sysomat-teavm-spike/target/teavm-wasm`
   — prints the correctness table (all "yes") and all benchmark tables.
4. `sysomat-teavm-spike/scripts/run-demo.sh`, then serve
   `sysomat-teavm-spike/target/demo` with any static file server and open
   it in a browser: load each backend, assemble & load the default
   program, run it, watch "Hello World" appear in the console panel and
   the register view change; try the latency probe on both backends.

## Appendix: raw benchmark output

```text
# TeaVM WasmGC spike benchmark results

Environment:
- Node.js: v22.24.0
- Platform: linux 6.18.62 x64
- CPU: INTEL(R) XEON(R) PLATINUM 8581C CPU @ 2.30GHz
- CPU count: 5
- Memory: 5.9 GiB
- Date: 2026-12-30T10:49:58.925Z

## Transfer sizes

| Artifact | Raw | Gzip -9 | Brotli |
|---|---|---|---|
| JS target (`sysomat-spike.js`) | 1619.5 KiB | 252.3 KiB | 190.5 KiB |
| WasmGC target (`sysomat-spike.wasm`) | 1054.2 KiB | 341.9 KiB | 262.8 KiB |
| WasmGC runtime (`sysomat-spike.wasm-runtime.js`) | 39.9 KiB | 9.0 KiB | 8.1 KiB |
| WasmGC total (wasm + runtime) | 1094.1 KiB | 350.9 KiB | - |

## Startup (cold, fresh process, median of 5)

| Target | Median | Min | Max |
|---|---|---|---|
| JS | 47.613 ms | 46.091 ms | 48.963 ms |
| WasmGC (compile + instantiate) | 77.041 ms | 72.270 ms | 79.526 ms |

## Correctness comparison

| Check | JS | WasmGC | Match |
|---|---|---|---|
| program image length | 240 | 240 | yes |
| executed steps | 7 | 7 | yes |
| final CPU state | 2 | 2 | yes |
| console output | "Hello World\n" | "Hello World\n" | yes |
| machine view | identical | identical | yes |
| snapshot length | 8389107 | 8389107 | yes |
| snapshot restore ok | true | true | yes |
| machine view after restore | identical | identical | yes |
| SysC output length | 1737 | 1737 | yes |

## JS-to-backend call latency

### Fine-grained: getRegister(6) (eip)

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 0.01 µs | 0.16 µs | 0.01 µs | 0.61 µs |
| WasmGC | 0.04 µs | 0.17 µs | 0.04 µs | 0.88 µs |

### Coarse-grained: getMachineView()

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 2.19 µs | 9.91 µs | 0.90 µs | 19.54 µs |
| WasmGC | 1.50 µs | 3.80 µs | 1.19 µs | 10.06 µs |

### Simulated UI cycle: run(50) + getMachineView() + getConsoleText()

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 62.67 µs | 282.10 µs | 29.01 µs | 713.26 µs |
| WasmGC | 69.30 µs | 168.02 µs | 36.19 µs | 477.55 µs |

## Sustained throughput

### CPU instruction batches (compute-heavy loop)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 16000004 | 6382.282 ms | 2.5 M instr/s |
| WasmGC | 16000004 | 7768.685 ms | 2.1 M instr/s |

### Paging/TLB activity (32 data pages)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 70004 | 52.746 ms | 1.3 M instr/s |
| WasmGC | 70004 | 65.716 ms | 1.1 M instr/s |

### Assembler (~1334 lines, 50 iterations)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 793.128 ms | 15.863 ms |
| WasmGC | 50 | 212.166 ms | 4.243 ms |

### SysC compilation (50 iterations)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 12.641 ms | 0.253 ms |
| WasmGC | 50 | 3.867 ms | 0.077 ms |

### Snapshot save/restore round trip (10 iterations, 8.00 MiB)

| Target | Iterations | Save avg | Restore avg | Snapshot size |
|---|---|---|---|---|
| JS | 10 | 41.784 ms | 28.112 ms | 8.00 MiB |
| WasmGC | 10 | 34.297 ms | 20.228 ms | 8.00 MiB |
```
