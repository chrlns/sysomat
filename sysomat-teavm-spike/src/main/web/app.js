/*
 * Sys-O-Mat TeaVM WasmGC spike demo logic (issue #115).
 *
 * Vanilla JavaScript only. JavaScript owns DOM updates; the backend
 * (TeaVM-compiled sysomat-core/sysomat-lang behind SpikeFacade) owns the
 * machine. Two interchangeable backends, both compiled with TeaVM 0.17.1:
 *
 *   - wasm: sysomat-spike.wasm + sysomat-spike.wasm-runtime.js (WasmGC)
 *   - js:   sysomat-spike.js (JAVASCRIPT target, exports land on window)
 *
 * Prototype code; not part of the production UI.
 */
'use strict';

const REGISTER_NAMES = [
  'eax', 'ebx', 'ecx', 'edx', 'ebp', 'esp', 'eip',
  'eflags', 'cr0', 'cr2', 'cr3', 'idtr', 'ksp',
];
const CPU_STATES = ['RUNNING', 'WAITING', 'STOPPED', 'CRASHED'];

const state = {
  api: null,
  target: null,
  running: false,
  runTimer: null,
};

function $(id) {
  return document.getElementById(id);
}

function setStatus(id, text, isError) {
  const el = $(id);
  el.textContent = text;
  el.classList.toggle('error', Boolean(isError));
}

// ---------------------------------------------------------------------------
// Backend loading
// ---------------------------------------------------------------------------

function loadScript(src) {
  return new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = src;
    script.onload = resolve;
    script.onerror = () => reject(new Error('failed to load ' + src));
    document.head.appendChild(script);
  });
}

async function loadBackend(target) {
  if (target === 'wasm') {
    await loadScript('wasm/sysomat-spike.wasm-runtime.js');
    const teavm = await window.TeaVM.wasmGC.load('wasm/sysomat-spike.wasm');
    return teavm.exports;
  }
  // JS target: UMD wrapper assigns the exports to window (self) when loaded
  // as a classic script.
  await loadScript('js/sysomat-spike.js');
  return window;
}

async function onLoadBackend() {
  const target = document.querySelector('input[name="target"]:checked').value;
  setStatus('backendStatus', 'loading ' + target + '...', false);
  try {
    const api = await loadBackend(target);
    api.init();
    state.api = api;
    state.target = target;
    setStatus('backendStatus', target + ' ready', false);
    refreshView();
  } catch (e) {
    setStatus('backendStatus', 'load failed: ' + e.message, true);
  }
}

// ---------------------------------------------------------------------------
// Machine controls
// ---------------------------------------------------------------------------

function requireBackend() {
  if (!state.api) {
    setStatus('programStatus', 'load a backend first', true);
    return false;
  }
  return true;
}

function onAssembleLoad() {
  if (!requireBackend()) {
    return;
  }
  const image = state.api.assemble($('source').value);
  const error = state.api.getLastError();
  if (error !== '') {
    setStatus('programStatus', 'assemble failed: ' + error, true);
    return;
  }
  const ok = state.api.loadProgram(image);
  const loadError = state.api.getLastError();
  if (!ok) {
    setStatus('programStatus', 'load failed: ' + loadError, true);
    return;
  }
  setStatus('programStatus',
    'loaded ' + image.length + ' bytes of program image', false);
  refreshView();
}

function onStep() {
  if (!requireBackend()) {
    return;
  }
  const start = performance.now();
  state.api.step();
  refreshView();
  showCycleTime(performance.now() - start);
}

function onRun() {
  if (!requireBackend() || state.running) {
    return;
  }
  state.running = true;
  // Chunked execution keeps the UI responsive: 10000 instructions per tick.
  state.runTimer = setInterval(() => {
    const start = performance.now();
    const executed = state.api.run(10000);
    refreshView();
    showCycleTime(performance.now() - start);
    const cpuState = state.api.getCpuState();
    if (executed < 10000 || cpuState === 2 || cpuState === 3) {
      onPause();
    }
  }, 0);
}

function onPause() {
  state.running = false;
  if (state.runTimer !== null) {
    clearInterval(state.runTimer);
    state.runTimer = null;
  }
}

function onReset() {
  if (!requireBackend()) {
    return;
  }
  onPause();
  state.api.init();
  setStatus('programStatus', 'machine reset', false);
  refreshView();
}

// ---------------------------------------------------------------------------
// View updates (DOM owned by JavaScript)
// ---------------------------------------------------------------------------

function refreshView() {
  if (!state.api) {
    return;
  }
  const view = state.api.getMachineView();
  if (view === '') {
    return;
  }
  const parts = view.split(',');
  const tbody = document.querySelector('#registers tbody');
  tbody.textContent = '';
  for (let i = 0; i < REGISTER_NAMES.length; i += 2) {
    const tr = document.createElement('tr');
    for (const offset of [0, 1]) {
      const index = i + offset;
      const nameTd = document.createElement('td');
      const valueTd = document.createElement('td');
      if (index < REGISTER_NAMES.length) {
        nameTd.textContent = REGISTER_NAMES[index];
        valueTd.textContent = '0x' + parts[index].padStart(8, '0');
      }
      tr.appendChild(nameTd);
      tr.appendChild(valueTd);
    }
    tbody.appendChild(tr);
  }
  const cpuState = Number(parts[13]);
  $('cpuState').textContent = CPU_STATES[cpuState] || String(cpuState);
  $('logicalTime').textContent = parts[14];
  $('console').textContent = state.api.getConsoleText();
}

function showCycleTime(ms) {
  $('cycleTime').textContent = ms.toFixed(2) + ' ms';
}

// ---------------------------------------------------------------------------
// Latency probe
// ---------------------------------------------------------------------------

function onProbe() {
  if (!requireBackend()) {
    return;
  }
  const iterations = 1000;
  const times = new Float64Array(iterations);
  for (let i = 0; i < 5; i++) {
    state.api.getMachineView();
  }
  for (let i = 0; i < iterations; i++) {
    const start = performance.now();
    state.api.getMachineView();
    times[i] = performance.now() - start;
  }
  const sorted = Array.from(times).sort((a, b) => a - b);
  const median = sorted[Math.floor(iterations * 0.5)];
  const p95 = sorted[Math.floor(iterations * 0.95)];
  setStatus('probeResult',
    'median ' + median.toFixed(3) + ' ms, p95 ' + p95.toFixed(3)
    + ' ms over ' + iterations + ' state requests', false);
}

// ---------------------------------------------------------------------------
// Wiring
// ---------------------------------------------------------------------------

window.addEventListener('DOMContentLoaded', () => {
  $('loadBackend').addEventListener('click', onLoadBackend);
  $('assembleLoad').addEventListener('click', onAssembleLoad);
  $('stepBtn').addEventListener('click', onStep);
  $('runBtn').addEventListener('click', onRun);
  $('pauseBtn').addEventListener('click', onPause);
  $('resetBtn').addEventListener('click', onReset);
  $('probeBtn').addEventListener('click', onProbe);
});
