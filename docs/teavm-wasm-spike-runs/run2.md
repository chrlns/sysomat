# TeaVM WasmGC spike benchmark results

Environment:
- Node.js: v22.24.0
- Platform: linux 6.18.62 x64
- CPU: INTEL(R) XEON(R) PLATINUM 8581C CPU @ 2.30GHz
- CPU count: 5
- Memory: 5.9 GiB
- Date: 2026-12-30T11:03:31.345Z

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
| JS | 48.232 ms | 45.871 ms | 49.197 ms |
| WasmGC (compile + instantiate) | 84.323 ms | 73.822 ms | 112.379 ms |

Note: JS time is Node module load/evaluation of the generated file; WasmGC time is `WebAssembly.compile` + `instantiate` plus runtime initialization. Browser numbers differ (streaming compilation, HTTP cache); see the report for interpretation.

Loading targets for the remaining benchmarks...

## Correctness comparison

| Check | JS | WasmGC | Match |
|---|---|---|---|
| program image length | 240 | 240 | yes |
| executed steps | 7 | 7 | yes |
| final CPU state | 2 | 2 | yes |
| console output | "Hello World\n" | "Hello World\n" | yes |
| machine view | 1,0,c,0,0,bffff000,400070,240,80000000,0,6000,3fe000,c001... | 1,0,c,0,0,bffff000,400070,240,80000000,0,6000,3fe000,c001... | yes |
| snapshot length | 8389107 | 8389107 | yes |
| snapshot restore ok | true | true | yes |
| machine view after restore | 1,0,c,0,0,bffff000,400070,240,80000000,0,6000,3fe000,c001... | 1,0,c,0,0,bffff000,400070,240,80000000,0,6000,3fe000,c001... | yes |
| SysC output length | 1737 | 1737 | yes |

All checks match. Console output on both targets: "Hello World\n"

## JS-to-backend call latency

Per-call times measured in batches (median/p95 over batches), after warmup. `getRegister` is the finest-grained call (one int across the boundary); `getMachineView` additionally builds and converts a string.

### Fine-grained: `getRegister(6)` (eip)

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 0.01 µs | 0.13 µs | 0.01 µs | 0.62 µs |
| WasmGC | 0.05 µs | 0.10 µs | 0.04 µs | 1.94 µs |

### Coarse-grained: `getMachineView()` (13 registers + state + time as string)

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 2.18 µs | 7.76 µs | 0.63 µs | 125.82 µs |
| WasmGC | 1.76 µs | 3.32 µs | 1.23 µs | 55.27 µs |

### Simulated UI cycle: `run(50)` + `getMachineView()` + `getConsoleText()`

This is the backend portion of an end-to-end UI update (instruction batch, state request, console request). DOM rendering is not included; the browser demo measures it separately.

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 63.02 µs | 282.50 µs | 30.89 µs | 691.80 µs |
| WasmGC | 71.84 µs | 174.21 µs | 36.19 µs | 545.59 µs |

## Sustained throughput

### CPU instruction batches (compute-heavy loop)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 16000004 | 6894.739 ms | 2.3 M instr/s |
| WasmGC | 16000004 | 7584.557 ms | 2.1 M instr/s |

### Paging/TLB activity (sweep over 32 data pages, 32 > 16 TLB entries)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 70004 | 53.046 ms | 1.3 M instr/s |
| WasmGC | 70004 | 53.524 ms | 1.3 M instr/s |

### Assembler (generated source, ~1334 lines, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 845.765 ms | 16.915 ms |
| WasmGC | 50 | 229.044 ms | 4.581 ms |

### SysC compilation (parser + analyzer + code generator, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 12.914 ms | 0.258 ms |
| WasmGC | 50 | 4.085 ms | 0.082 ms |

### Snapshot save/restore round trip (byte[] across the boundary)

| Target | Iterations | Save avg | Restore avg | Snapshot size |
|---|---|---|---|---|
| JS | 10 | 45.146 ms | 28.561 ms | 8.00 MiB |
| WasmGC | 10 | 35.724 ms | 19.398 ms | 8.00 MiB |

Note: the snapshot contains the complete physical RAM (4 MiB default) plus machine state. Each save/restore copies the byte[] across the JS/Wasm boundary (Int8Array conversion), so these numbers include the interop copy cost, not only serialization.

