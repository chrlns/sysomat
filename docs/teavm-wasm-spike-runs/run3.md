# TeaVM WasmGC spike benchmark results

Environment:
- Node.js: v22.24.0
- Platform: linux 6.18.62 x64
- CPU: INTEL(R) XEON(R) PLATINUM 8581C CPU @ 2.30GHz
- CPU count: 5
- Memory: 5.9 GiB
- Date: 2026-12-30T11:03:57.581Z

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
| JS | 45.072 ms | 43.763 ms | 53.800 ms |
| WasmGC (compile + instantiate) | 83.202 ms | 77.529 ms | 95.346 ms |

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
| JS | 0.01 µs | 0.12 µs | 0.01 µs | 0.56 µs |
| WasmGC | 0.05 µs | 0.12 µs | 0.04 µs | 0.71 µs |

### Coarse-grained: `getMachineView()` (13 registers + state + time as string)

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 2.23 µs | 6.99 µs | 0.98 µs | 12.77 µs |
| WasmGC | 1.64 µs | 3.46 µs | 1.18 µs | 9.31 µs |

### Simulated UI cycle: `run(50)` + `getMachineView()` + `getConsoleText()`

This is the backend portion of an end-to-end UI update (instruction batch, state request, console request). DOM rendering is not included; the browser demo measures it separately.

| Target | Median | p95 | Min | Max |
|---|---|---|---|---|
| JS | 68.57 µs | 287.57 µs | 31.44 µs | 659.48 µs |
| WasmGC | 76.71 µs | 185.72 µs | 31.92 µs | 610.43 µs |

## Sustained throughput

### CPU instruction batches (compute-heavy loop)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 16000004 | 7066.505 ms | 2.3 M instr/s |
| WasmGC | 16000004 | 7686.324 ms | 2.1 M instr/s |

### Paging/TLB activity (sweep over 32 data pages, 32 > 16 TLB entries)

| Target | Instructions | Wall time | Throughput |
|---|---|---|---|
| JS | 70004 | 56.071 ms | 1.2 M instr/s |
| WasmGC | 70004 | 54.576 ms | 1.3 M instr/s |

### Assembler (generated source, ~1334 lines, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 838.225 ms | 16.764 ms |
| WasmGC | 50 | 204.419 ms | 4.088 ms |

### SysC compilation (parser + analyzer + code generator, repeated)

| Target | Iterations | Wall time | Per iteration |
|---|---|---|---|
| JS | 50 | 13.263 ms | 0.265 ms |
| WasmGC | 50 | 4.155 ms | 0.083 ms |

### Snapshot save/restore round trip (byte[] across the boundary)

| Target | Iterations | Save avg | Restore avg | Snapshot size |
|---|---|---|---|---|
| JS | 10 | 45.158 ms | 26.375 ms | 8.00 MiB |
| WasmGC | 10 | 34.751 ms | 20.081 ms | 8.00 MiB |

Note: the snapshot contains the complete physical RAM (4 MiB default) plus machine state. Each save/restore copies the byte[] across the JS/Wasm boundary (Int8Array conversion), so these numbers include the interop copy cost, not only serialization.

