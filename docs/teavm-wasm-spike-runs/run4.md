# TeaVM WasmGC spike benchmark results

Environment:
- Node.js: v22.24.0
- Platform: linux 6.18.62 x64
- CPU: INTEL(R) XEON(R) PLATINUM 8581C CPU @ 2.30GHz
- CPU count: 5
- Memory: 5.9 GiB
- Date: 2026-12-30T11:04:26.532Z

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
| JS | 45.969 ms | 43.797 ms | 46.760 ms |
| WasmGC (compile + instantiate) | 79.919 ms | 74.882 ms | 80.876 ms |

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
| JS | 0.01 µs | 0.14 µs | 0.01 µs | 0.64 µs |
| WasmGC | 0.06 µs | 0.18 µs | 0.04 µs | 0.94 µs |

### Coarse-grained: `getMachineView()` (13 registers + state + time as string)

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 1.58 µs | 8.57 µs | 0.99 µs | 19.46 µs |
| WasmGC | 1.70 µs | 3.34 µs | 1.19 µs | 10.04 µs |

### Simulated UI cycle: `run(50)` + `getMachineView()` + `getConsoleText()`

This is the backend portion of an end-to-end UI update (instruction batch, state request, console request). DOM rendering is not included; the browser demo measures it separately.

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 77.33 µs | 338.85 µs | 29.75 µs | 917.59 µs |
| WasmGC | 68.66 µs | 184.62 µs | 30.84 µs | 520.97 µs |

## Sustained throughput

### CPU instruction batches (compute-heavy loop)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 16000004 | 6876.492 ms | 2.3 M instr/s |
| WasmGC | 16000004 | 7536.140 ms | 2.1 M instr/s |

### Paging/TLB activity (sweep over 32 data pages, 32 > 16 TLB entries)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 70004 | 54.404 ms | 1.3 M instr/s |
| WasmGC | 70004 | 58.393 ms | 1.2 M instr/s |

### Assembler (generated source, ~1334 lines, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 945.514 ms | 18.910 ms |
| WasmGC | 50 | 215.026 ms | 4.301 ms |

### SysC compilation (parser + analyzer + code generator, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 12.361 ms | 0.247 ms |
| WasmGC | 50 | 3.701 ms | 0.074 ms |

### Snapshot save/restore round trip (byte[] across the boundary)

| Target | Iterations | Save avg | Restore avg | Snapshot size |
|---|---|---|---|---|
| JS | 10 | 41.997 ms | 26.385 ms | 8.00 MiB |
| WasmGC | 10 | 35.030 ms | 21.756 ms | 8.00 MiB |

Note: the snapshot contains the complete physical RAM (4 MiB default) plus machine state. Each save/restore copies the byte[] across the JS/Wasm boundary (Int8Array conversion), so these numbers include the interop copy cost, not only serialization.

