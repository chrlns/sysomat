// Benchmark harness for the TeaVM WasmGC spike (issue #115).
//
// Compares the JAVASCRIPT and WEBASSEMBLY_GC targets of sysomat-teavm-spike,
// both compiled with the same TeaVM version, in the same Node.js process
// (startup is measured in fresh child processes). Node.js 22+ is required
// for WebAssembly GC support.
//
// Usage:
//   node benchmark.mjs <jsDir> <wasmDir> [--quick]
//
// <jsDir>   directory containing sysomat-spike.js
// <wasmDir> directory containing sysomat-spike.wasm and
//           sysomat-spike.wasm-runtime.js
//
// The script prints a Markdown report to stdout. It runs a correctness
// comparison first; if the targets disagree, the benchmark aborts.

import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { createRequire } from 'node:module';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);

const args = process.argv.slice(2);
const quick = args.includes('--quick');
const positional = args.filter(a => a !== '--quick');

if (positional.length === 2) {
  main(positional[0], positional[1], quick).catch(e => {
    console.error(e);
    process.exit(1);
  });
} else if (positional.length === 3 && positional[0] === '--startup-only') {
  startupOnly(positional[1], positional[2]);
} else {
  console.error('usage: node benchmark.mjs <jsDir> <wasmDir> [--quick]');
  process.exit(2);
}

// ---------------------------------------------------------------------------
// Workload programs
// ---------------------------------------------------------------------------

const HELLO_PROGRAM = [
  'section .text',
  'start:',
  '    mov eax, 2',
  '    mov ebx, message',
  '    mov ecx, 12',
  '    int 0x80',
  '    mov eax, 1',
  '    xor ebx, ebx',
  '    int 0x80',
  'section .data',
  'message:',
  '    db 72, 101, 108, 108, 111, 32, 87, 111, 114, 108, 100, 10',
].join('\n');

function computeProgram(loopIterations) {
  return [
    'section .text',
    'start:',
    `    mov ecx, ${loopIterations}`,
    'loop:',
    '    mov eax, ecx',
    '    shl eax, 1',
    '    add eax, 7',
    '    xor eax, 5',
    '    mov edx, eax',
    '    dec ecx',
    '    cmp ecx, 0',
    '    jg loop',
    '    mov eax, 1',
    '    xor ebx, ebx',
    '    int 0x80',
  ].join('\n');
}

function pagingProgram(pageCount, sweeps) {
  const lines = [
    'section .text',
    'start:',
    `    mov ecx, ${sweeps}`,
    'sweep:',
  ];
  // One read per page; addresses are patched in below via org directives.
  for (let i = 0; i < pageCount; i++) {
    lines.push(`    mov eax, [p${i}]`);
  }
  lines.push(
    '    dec ecx',
    '    cmp ecx, 0',
    '    jg sweep',
    '    mov eax, 1',
    '    xor ebx, ebx',
    '    int 0x80',
    'section .data',
  );
  for (let i = 0; i < pageCount; i++) {
    lines.push(`org 0x${(0x401000 + i * 0x1000).toString(16)}`);
    lines.push(`p${i}:`);
    lines.push(`    dd ${i + 1}`);
  }
  return lines.join('\n');
}

function assemblerSource(lineCount) {
  const lines = ['section .text', 'start:'];
  for (let i = 0; i < lineCount; i++) {
    lines.push(`    mov eax, ${i}`);
    lines.push(`    add eax, ${i * 3}`);
    lines.push(`    xor eax, 5`);
    lines.push(`    mov [data${i % 64}], eax`);
  }
  lines.push('    mov eax, 1');
  lines.push('    xor ebx, ebx');
  lines.push('    int 0x80');
  lines.push('section .data');
  for (let i = 0; i < 64; i++) {
    lines.push(`data${i}:`);
    lines.push('    dd 0');
  }
  return lines.join('\n');
}

const SYSC_SOURCE = [
  'int g;',
  'int compute(int n) {',
  '    int i;',
  '    int sum;',
  '    sum = 0;',
  '    i = 0;',
  '    while (i < n) {',
  '        sum = sum + i;',
  '        i = i + 1;',
  '    }',
  '    return sum;',
  '}',
  'int main() {',
  '    g = compute(10);',
  '    return g;',
  '}',
].join('\n');

// ---------------------------------------------------------------------------
// Target loading
// ---------------------------------------------------------------------------

async function loadWasm(wasmDir) {
  const runtimePath = path.resolve(wasmDir, 'sysomat-spike.wasm-runtime.js');
  await import(runtimePath);
  const wasmBytes = fs.readFileSync(path.resolve(wasmDir, 'sysomat-spike.wasm'));
  const teavm = await globalThis.TeaVM.wasmGC.load(wasmBytes);
  return teavm.exports;
}

function loadJs(jsDir) {
  return require(path.resolve(jsDir, 'sysomat-spike.js'));
}

// ---------------------------------------------------------------------------
// Statistics helpers
// ---------------------------------------------------------------------------

function stats(nanosecondsPerOp) {
  const sorted = [...nanosecondsPerOp].sort((a, b) => a - b);
  const pick = q => sorted[Math.min(sorted.length - 1, Math.floor(q * sorted.length))];
  const median = pick(0.5);
  const p95 = pick(0.95);
  const min = sorted[0];
  const max = sorted[sorted.length - 1];
  const mean = sorted.reduce((a, b) => a + b, 0) / sorted.length;
  return { median, p95, min, max, mean };
}

function fmtUs(ns) {
  return (ns / 1000).toFixed(2) + ' µs';
}

function fmtMs(ns) {
  return (ns / 1e6).toFixed(3) + ' ms';
}

// Measures `opsPerBatch` calls of fn per batch over `batches` batches and
// returns per-call time statistics in nanoseconds.
function measureCallLatency(fn, batches, opsPerBatch) {
  for (let i = 0; i < 3; i++) {
    for (let j = 0; j < opsPerBatch; j++) {
      fn();
    }
  }
  const perCall = [];
  for (let b = 0; b < batches; b++) {
    const start = process.hrtime.bigint();
    for (let j = 0; j < opsPerBatch; j++) {
      fn();
    }
    const elapsed = Number(process.hrtime.bigint() - start);
    perCall.push(elapsed / opsPerBatch);
  }
  return stats(perCall);
}

// ---------------------------------------------------------------------------
// Startup measurement (fresh process per run)
// ---------------------------------------------------------------------------

function startupOnly(target, dir) {
  const start = process.hrtime.bigint();
  if (target === 'wasm') {
    loadWasm(dir).then(() => {
      const elapsed = Number(process.hrtime.bigint() - start);
      process.stdout.write(String(elapsed));
    }).catch(e => {
      console.error(e);
      process.exit(1);
    });
  } else {
    loadJs(dir);
    const elapsed = Number(process.hrtime.bigint() - start);
    process.stdout.write(String(elapsed));
  }
}

function measureStartup(target, dir, runs) {
  const self = fileURLToPath(import.meta.url);
  const times = [];
  for (let i = 0; i < runs; i++) {
    const r = spawnSync(process.execPath, [self, '--startup-only', target, dir],
      { encoding: 'utf8' });
    if (r.status !== 0) {
      throw new Error('startup child failed: ' + r.stderr);
    }
    times.push(Number(r.stdout.trim()));
  }
  return stats(times);
}

// ---------------------------------------------------------------------------
// Main benchmark
// ---------------------------------------------------------------------------

async function main(jsDir, wasmDir, quick) {
  const scale = quick ? 0.2 : 1;
  const out = [];
  const emit = s => { out.push(s); console.log(s); };

  emit('# TeaVM WasmGC spike benchmark results');
  emit('');
  emit('Environment:');
  emit(`- Node.js: ${process.version}`);
  emit(`- Platform: ${os.platform()} ${os.release()} ${os.arch()}`);
  emit(`- CPU: ${os.cpus()[0] ? os.cpus()[0].model : 'unknown'}`);
  emit(`- CPU count: ${os.cpus().length}`);
  emit(`- Memory: ${(os.totalmem() / 2 ** 30).toFixed(1)} GiB`);
  emit(`- Date: ${new Date().toISOString()}`);
  emit('');

  emit('## Transfer sizes');
  emit('');
  const jsFile = path.resolve(jsDir, 'sysomat-spike.js');
  const wasmFile = path.resolve(wasmDir, 'sysomat-spike.wasm');
  const runtimeFile = path.resolve(wasmDir, 'sysomat-spike.wasm-runtime.js');
  const sizeRow = (label, file) => {
    const raw = fs.readFileSync(file);
    const gzip = zlib.gzipSync(raw, { level: 9 });
    const brotli = zlib.brotliCompressSync(raw);
    emit(`| ${label} | ${(raw.length / 1024).toFixed(1)} KiB | ${(gzip.length / 1024).toFixed(1)} KiB | ${(brotli.length / 1024).toFixed(1)} KiB |`);
  };
  emit('| Artifact | Raw | Gzip -9 | Brotli |');
  emit('|---|---|---|---|');
  sizeRow('JS target (`sysomat-spike.js`)', jsFile);
  sizeRow('WasmGC target (`sysomat-spike.wasm`)', wasmFile);
  sizeRow('WasmGC runtime (`sysomat-spike.wasm-runtime.js`)', runtimeFile);
  const wasmTotal = fs.statSync(wasmFile).size + fs.statSync(runtimeFile).size;
  const wasmGzipTotal = zlib.gzipSync(fs.readFileSync(wasmFile), { level: 9 }).length
    + zlib.gzipSync(fs.readFileSync(runtimeFile), { level: 9 }).length;
  emit(`| WasmGC total (wasm + runtime) | ${(wasmTotal / 1024).toFixed(1)} KiB | ${(wasmGzipTotal / 1024).toFixed(1)} KiB | - |`);
  emit('');

  emit('## Startup (cold, fresh process, median of 5)');
  emit('');
  const startupRuns = quick ? 3 : 5;
  const jsStartup = measureStartup('js', jsDir, startupRuns);
  const wasmStartup = measureStartup('wasm', wasmDir, startupRuns);
  emit('| Target | Median | Min | Max |');
  emit('|---|---|---|---|');
  emit(`| JS | ${fmtMs(jsStartup.median)} | ${fmtMs(jsStartup.min)} | ${fmtMs(jsStartup.max)} |`);
  emit(`| WasmGC (compile + instantiate) | ${fmtMs(wasmStartup.median)} | ${fmtMs(wasmStartup.min)} | ${fmtMs(wasmStartup.max)} |`);
  emit('');
  emit('Note: JS time is Node module load/evaluation of the generated file; '
    + 'WasmGC time is `WebAssembly.compile` + `instantiate` plus runtime '
    + 'initialization. Browser numbers differ (streaming compilation, HTTP '
    + 'cache); see the report for interpretation.');
  emit('');

  emit('Loading targets for the remaining benchmarks...');
  const js = loadJs(jsDir);
  const wasm = await loadWasm(wasmDir);
  const targets = [['JS', js], ['WasmGC', wasm]];

  // -------------------------------------------------------------------------
  // Correctness
  // -------------------------------------------------------------------------
  emit('');
  emit('## Correctness comparison');
  emit('');
  const results = {};
  for (const [name, api] of targets) {
    api.init();
    const image = api.assemble(HELLO_PROGRAM);
    if (api.getLastError() !== '') {
      throw new Error(`${name} assemble failed: ${api.getLastError()}`);
    }
    const loaded = api.loadProgram(image);
    if (!loaded) {
      throw new Error(`${name} loadProgram failed: ${api.getLastError()}`);
    }
    let executed = 0;
    let steps;
    do {
      steps = api.run(1000);
      executed += steps;
    } while (steps === 1000 && executed < 100000);
    const snap = api.saveSnapshot();
    const restored = api.restoreSnapshot(snap);
    results[name] = {
      imageLength: image.length,
      executed,
      cpuState: api.getCpuState(),
      consoleText: api.getConsoleText(),
      machineView: api.getMachineView(),
      snapshotLength: snap.length,
      restoreOk: restored,
      viewAfterRestore: api.getMachineView(),
      syscLength: api.compileSysc(SYSC_SOURCE).length,
      syscError: api.getLastError(),
    };
  }
  const a = results.JS;
  const b = results.WasmGC;
  const checks = [
    ['program image length', a.imageLength, b.imageLength],
    ['executed steps', a.executed, b.executed],
    ['final CPU state', a.cpuState, b.cpuState],
    ['console output', JSON.stringify(a.consoleText), JSON.stringify(b.consoleText)],
    ['machine view', a.machineView, b.machineView],
    ['snapshot length', a.snapshotLength, b.snapshotLength],
    ['snapshot restore ok', a.restoreOk, b.restoreOk],
    ['machine view after restore', a.viewAfterRestore, b.viewAfterRestore],
    ['SysC output length', a.syscLength, b.syscLength],
  ];
  emit('| Check | JS | WasmGC | Match |');
  emit('|---|---|---|---|');
  let allMatch = true;
  for (const [label, va, vb] of checks) {
    const match = va === vb;
    if (!match) allMatch = false;
    const fmt = v => String(v).length > 60 ? String(v).slice(0, 57) + '...' : String(v);
    emit(`| ${label} | ${fmt(va)} | ${fmt(vb)} | ${match ? 'yes' : '**NO**'} |`);
  }
  emit('');
  if (!allMatch) {
    emit('**Correctness mismatch detected; aborting benchmark.**');
    process.exit(1);
  }
  emit(`All checks match. Console output on both targets: ${JSON.stringify(a.consoleText)}`);
  emit('');

  // -------------------------------------------------------------------------
  // Call latency benchmarks
  // -------------------------------------------------------------------------
  emit('## JS-to-backend call latency');
  emit('');
  emit('Per-call times measured in batches (median/p95 over batches), after '
    + 'warmup. `getRegister` is the finest-grained call (one int across the '
    + 'boundary); `getMachineView` additionally builds and converts a string.');
  emit('');

  const latBatches = Math.max(20, Math.round(200 * scale));
  const regOps = Math.max(50, Math.round(250 * scale));
  const viewOps = Math.max(10, Math.round(25 * scale));

  emit('### Fine-grained: `getRegister(6)` (eip)');
  emit('');
  emit('| Target | Median | p95 | Min | Max |');
  emit('|---|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    const s = measureCallLatency(() => api.getRegister(6), latBatches, regOps);
    emit(`| ${name} | ${fmtUs(s.median)} | ${fmtUs(s.p95)} | ${fmtUs(s.min)} | ${fmtUs(s.max)} |`);
  }
  emit('');

  emit('### Coarse-grained: `getMachineView()` (13 registers + state + time as string)');
  emit('');
  emit('| Target | Median | p95 | Min | Max |');
  emit('|---|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    const s = measureCallLatency(() => api.getMachineView(), latBatches, viewOps);
    emit(`| ${name} | ${fmtUs(s.median)} | ${fmtUs(s.p95)} | ${fmtUs(s.min)} | ${fmtUs(s.max)} |`);
  }
  emit('');

  emit('### Simulated UI cycle: `run(50)` + `getMachineView()` + `getConsoleText()`');
  emit('');
  emit('This is the backend portion of an end-to-end UI update (instruction '
    + 'batch, state request, console request). DOM rendering is not included; '
    + 'the browser demo measures it separately.');
  emit('');
  emit('| Target | Median | p95 | Min | Max |');
  emit('|---|---|---|---|---|');
  const cycleBatches = Math.max(20, Math.round(300 * scale));
  for (const [name, api] of targets) {
    api.init();
    const image = api.assemble(computeProgram(1000000));
    api.loadProgram(image);
    const s = measureCallLatency(() => {
      api.run(50);
      api.getMachineView();
      api.getConsoleText();
    }, cycleBatches, 1);
    emit(`| ${name} | ${fmtUs(s.median)} | ${fmtUs(s.p95)} | ${fmtUs(s.min)} | ${fmtUs(s.max)} |`);
  }
  emit('');

  // -------------------------------------------------------------------------
  // Throughput benchmarks
  // -------------------------------------------------------------------------
  emit('## Sustained throughput');
  emit('');

  emit('### CPU instruction batches (compute-heavy loop)');
  emit('');
  const computeIters = Math.round(2000000 * scale);
  emit('| Target | Instructions | Wall time | Throughput |');
  emit('|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    const image = api.assemble(computeProgram(computeIters));
    api.loadProgram(image);
    const start = process.hrtime.bigint();
    let executed = 0;
    let steps;
    do {
      steps = api.run(500000);
      executed += steps;
    } while (steps === 500000 && executed < 100000000);
    const elapsed = Number(process.hrtime.bigint() - start);
    emit(`| ${name} | ${executed} | ${fmtMs(elapsed)} | ${(executed / (elapsed / 1e9) / 1e6).toFixed(1)} M instr/s |`);
  }
  emit('');

  emit('### Paging/TLB activity (sweep over 32 data pages, 32 > 16 TLB entries)');
  emit('');
  const pageCount = 32;
  const sweeps = Math.max(200, Math.round(2000 * scale));
  emit('| Target | Instructions | Wall time | Throughput |');
  emit('|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    const image = api.assemble(pagingProgram(pageCount, sweeps));
    if (api.getLastError() !== '') {
      emit(`| ${name} | assemble failed: ${api.getLastError()} | - | - |`);
      continue;
    }
    api.loadProgram(image);
    const start = process.hrtime.bigint();
    let executed = 0;
    let steps;
    do {
      steps = api.run(500000);
      executed += steps;
    } while (steps === 500000 && executed < 100000000);
    const elapsed = Number(process.hrtime.bigint() - start);
    emit(`| ${name} | ${executed} | ${fmtMs(elapsed)} | ${(executed / (elapsed / 1e9) / 1e6).toFixed(1)} M instr/s |`);
  }
  emit('');

  emit('### Assembler (generated source, ~' + (assemblerSource(Math.round(300 * scale)).split('\n').length) + ' lines, repeated)');
  emit('');
  const asmSource = assemblerSource(Math.round(300 * scale));
  const asmIters = Math.max(5, Math.round(50 * scale));
  emit('| Target | Iterations | Wall time | Per iteration |');
  emit('|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    for (let i = 0; i < 3; i++) api.assemble(asmSource);
    const start = process.hrtime.bigint();
    for (let i = 0; i < asmIters; i++) {
      api.assemble(asmSource);
    }
    const elapsed = Number(process.hrtime.bigint() - start);
    if (api.getLastError() !== '') {
      emit(`| ${name} | assemble failed: ${api.getLastError()} | - | - |`);
      continue;
    }
    emit(`| ${name} | ${asmIters} | ${fmtMs(elapsed)} | ${fmtMs(elapsed / asmIters)} |`);
  }
  emit('');

  emit('### SysC compilation (parser + analyzer + code generator, repeated)');
  emit('');
  const syscIters = Math.max(5, Math.round(50 * scale));
  emit('| Target | Iterations | Wall time | Per iteration |');
  emit('|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    for (let i = 0; i < 3; i++) api.compileSysc(SYSC_SOURCE);
    const start = process.hrtime.bigint();
    for (let i = 0; i < syscIters; i++) {
      api.compileSysc(SYSC_SOURCE);
    }
    const elapsed = Number(process.hrtime.bigint() - start);
    if (api.getLastError() !== '') {
      emit(`| ${name} | compile failed: ${api.getLastError()} | - | - |`);
      continue;
    }
    emit(`| ${name} | ${syscIters} | ${fmtMs(elapsed)} | ${fmtMs(elapsed / syscIters)} |`);
  }
  emit('');

  emit('### Snapshot save/restore round trip (byte[] across the boundary)');
  emit('');
  const snapIters = Math.max(3, Math.round(10 * scale));
  emit('| Target | Iterations | Save avg | Restore avg | Snapshot size |');
  emit('|---|---|---|---|---|');
  for (const [name, api] of targets) {
    api.init();
    const image = api.assemble(HELLO_PROGRAM);
    api.loadProgram(image);
    api.run(100);
    let snap = null;
    const saveStart = process.hrtime.bigint();
    for (let i = 0; i < snapIters; i++) {
      snap = api.saveSnapshot();
    }
    const saveElapsed = Number(process.hrtime.bigint() - saveStart);
    const restoreStart = process.hrtime.bigint();
    for (let i = 0; i < snapIters; i++) {
      api.restoreSnapshot(snap);
    }
    const restoreElapsed = Number(process.hrtime.bigint() - restoreStart);
    if (api.getLastError() !== '') {
      emit(`| ${name} | snapshot failed: ${api.getLastError()} | - | - | - |`);
      continue;
    }
    emit(`| ${name} | ${snapIters} | ${fmtMs(saveElapsed / snapIters)} | ${fmtMs(restoreElapsed / snapIters)} | ${(snap.length / 1024 / 1024).toFixed(2)} MiB |`);
  }
  emit('');
  emit('Note: the snapshot contains the complete physical RAM (4 MiB default) '
    + 'plus machine state. Each save/restore copies the byte[] across the '
    + 'JS/Wasm boundary (Int8Array conversion), so these numbers include the '
    + 'interop copy cost, not only serialization.');
  emit('');
}
