# TeaVM WasmGC spike benchmark results

Environment:
- Node.js: v26.15.1
- Platform: darwin 25.6.0 arm64
- CPU: Apple M3 Max
- CPU count: 14
- Memory: 96.0 GiB
- Date: 2026-12-30T12:41:13.929Z

## Transfer sizes

| Artifact | Raw | Gzip -9 | Brotli |
|---|---|---|---|
| JS target (`sysomat-spike.js`) | 1619.5 KiB | 251.9 KiB | 190.5 KiB |
| WasmGC target (`sysomat-spike.wasm`) | 1054.2 KiB | 339.5 KiB | 262.8 KiB |
| WasmGC runtime (`sysomat-spike.wasm-runtime.js`) | 39.9 KiB | 9.0 KiB | 8.1 KiB |
| WasmGC total (wasm + runtime) | 1094.1 KiB | 348.5 KiB | - |

## Startup (cold, fresh process, median of 5)

| Target | Median | Min | Max |
|---|---|---|---|
| JS | 23.498 ms | 23.026 ms | 24.212 ms |
| WasmGC (compile + instantiate) | 21.288 ms | 20.907 ms | 21.605 ms |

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
| JS | 0.01 µs | 0.04 µs | 0.01 µs | 0.09 µs |
| WasmGC | 0.03 µs | 0.08 µs | 0.03 µs | 0.23 µs |

### Coarse-grained: `getMachineView()` (13 registers + state + time as string)

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 0.71 µs | 2.17 µs | 0.59 µs | 2.71 µs |
| WasmGC | 1.20 µs | 1.86 µs | 0.41 µs | 5.34 µs |

### Simulated UI cycle: `run(50)` + `getMachineView()` + `getConsoleText()`

This is the backend portion of an end-to-end UI update (instruction batch, state request, console request). DOM rendering is not included; the browser demo measures it separately.

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 40.04 µs | 141.29 µs | 26.33 µs | 265.75 µs |
| WasmGC | 47.17 µs | 109.58 µs | 20.92 µs | 162.17 µs |

## Sustained throughput

### CPU instruction batches (compute-heavy loop)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 16000004 | 5859.693 ms | 2.7 M instr/s |
| WasmGC | 16000004 | 5474.695 ms | 2.9 M instr/s |

### Paging/TLB activity (sweep over 32 data pages, 32 > 16 TLB entries)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 70004 | 39.437 ms | 1.8 M instr/s |
| WasmGC | 70004 | 38.924 ms | 1.8 M instr/s |

### Assembler (generated source, ~1334 lines, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 508.831 ms | 10.177 ms |
| WasmGC | 50 | 109.111 ms | 2.182 ms |

### SysC compilation (parser + analyzer + code generator, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 5.866 ms | 0.117 ms |
| WasmGC | 50 | 3.042 ms | 0.061 ms |

### Snapshot save/restore round trip (byte[] across the boundary)

| Target | Iterations | Save avg | Restore avg | Snapshot size |
|---|---|---|---|---|
| JS | 10 | 20.177 ms | 13.225 ms | 8.00 MiB |
| WasmGC | 10 | 19.704 ms | 9.056 ms | 8.00 MiB |

Note: the snapshot contains the complete physical RAM (4 MiB default) plus machine state. Each save/restore copies the byte[] across the JS/Wasm boundary (Int8Array conversion), so these numbers include the interop copy cost, not only serialization.

