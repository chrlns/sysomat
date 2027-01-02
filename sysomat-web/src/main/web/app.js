/*
 * Sys-O-Mat browser UI controller (issue #101, staged slices).
 * Vanilla JavaScript owns the DOM; WebFacade owns the simulated machine.
 */
'use strict';

const REGISTER_NAMES = [
  'eax', 'ebx', 'ecx', 'edx', 'ebp', 'esp', 'eip',
  'eflags', 'cr0', 'cr2', 'cr3', 'idtr', 'ksp', 'cpl',
];
const UNSIGNED_REGISTERS = new Set([4, 5, 6, 7, 8, 9, 10, 11, 12, 13]);
const TEMPO_STEPS = 1000;
const MIN_TEMPO = 1;
const MAX_TEMPO = 10000;
const TEMPO_LOG_RANGE = Math.log(MAX_TEMPO / MIN_TEMPO);
const MEMORY_ROWS = 512;
const DEFAULT_MEMORY_ADDRESS = 0x00400000;
const DEFAULT_SOURCE = `section .text
start:
    mov eax, 2
    mov ebx, message
    mov ecx, 12
    int 0x80
    mov ecx, 5
loop:
    nop
    dec ecx
    cmp ecx, 0
    jg loop
    mov eax, 1
    xor ebx, ebx
    int 0x80
section .data
message:
    db 72, 101, 108, 108, 111, 32, 87, 111, 114, 108, 100, 10`;

const state = {
  api: null,
  lang: 'de',
  messages: {},
  running: false,
  runTimer: null,
  runGeneration: 0,
  tempo: 100,
  cpuState: 0,
  loaded: false,
  dirty: true,
  lastImage: null,
  sourceLanguage: 'assembler',
  operationError: '',
  activeTab: 'editor',
  memoryAddress: DEFAULT_MEMORY_ADDRESS,
  memorySpace: 'virtual',
  memoryFollow: false,
  memoryErrorKey: null,
  memoryErrorDetail: '',
  notices: {
    backend: {key: 'app.backend.loading', args: [], error: false},
    editor: null,
    footer: {key: 'status.ready', args: [], error: false},
  },
};

function $(id) {
  return document.getElementById(id);
}

function initialLanguage() {
  try {
    const saved = localStorage.getItem('sysomat.web.lang');
    if (saved === 'de' || saved === 'en') {
      return saved;
    }
  } catch (error) {
    // Storage can be unavailable for local files; the browser language
    // remains a deterministic fallback.
  }
  return navigator.language && navigator.language.toLowerCase().startsWith('de')
    ? 'de' : 'en';
}

function decodePropertyEscapes(value) {
  // Single-pass decoder matching java.util.Properties semantics.
  // Handles \\uXXXX, \\n, \\t, \\r, \\f, \\=, \\:, \\  (space), and \\\\ in one pass.
  let result = '';
  for (let i = 0; i < value.length; i++) {
    const ch = value[i];
    if (ch !== '\\') {
      result += ch;
      continue;
    }
    if (i + 1 >= value.length) {
      // Trailing backslash: Properties drops it.
      break;
    }
    const next = value[i + 1];
    i++; // consume the escape character
    switch (next) {
      case 'n': result += '\n'; break;
      case 't': result += '\t'; break;
      case 'r': result += '\r'; break;
      case 'f': result += '\f'; break;
      case 'u': {
        const hex = value.slice(i + 1, i + 5);
        if (/^[0-9a-fA-F]{4}$/.test(hex)) {
          result += String.fromCharCode(parseInt(hex, 16));
          i += 4;
        } else {
          result += 'u';
        }
        break;
      }
      default:
        // \\, \\=, \\:, \\  (space), and any other escaped char decode to itself.
        result += next;
    }
  }
  return result;
}

function parseProperties(text) {
  const result = {};
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#') || line.startsWith('!')) {
      continue;
    }
    const separator = line.search(/[=:]/);
    if (separator < 0) {
      continue;
    }
    const key = line.slice(0, separator).trim();
    const value = line.slice(separator + 1).trim();
    result[key] = decodePropertyEscapes(value);
  }
  return result;
}

async function loadMessages(language) {
  const response = await fetch(`i18n/web_messages_${language}.properties`);
  if (!response.ok) {
    throw new Error(`HTTP ${response.status}`);
  }
  state.messages = parseProperties(await response.text());
}

function t(key, args = []) {
  let value = state.messages[key] || key;
  args.forEach((argument, index) => {
    value = value.split(`{${index}}`).join(String(argument));
  });
  return value;
}

function noticeText(notice) {
  if (!notice) {
    return '';
  }
  const text = t(notice.key, notice.args || []);
  return notice.detail ? `${text}: ${notice.detail}` : text;
}

function showNotice(area, key, args = [], error = false, detail = '') {
  state.notices[area] = {key, args, error, detail};
  renderNotices();
}

function clearNotice(area) {
  state.notices[area] = null;
  renderNotices();
}

function renderNotices() {
  const backend = state.notices.backend;
  $('backendStatus').textContent = noticeText(backend);
  $('backendStatus').classList.toggle('error', Boolean(backend && backend.error));

  const editor = state.notices.editor;
  $('editorMessage').hidden = !editor;
  $('editorMessage').textContent = noticeText(editor);
  $('editorMessage').classList.toggle('error', Boolean(editor && editor.error));

  const footer = state.notices.footer;
  $('footerStatus').textContent = noticeText(footer);
  $('footerStatus').classList.toggle('error', Boolean(footer && footer.error));
}

function applyStaticTranslations() {
  document.documentElement.lang = state.lang;
  document.querySelectorAll('[data-i18n]').forEach((element) => {
    element.textContent = t(element.dataset.i18n);
  });
  document.querySelectorAll('[data-i18n-title]').forEach((element) => {
    element.title = t(element.dataset.i18nTitle);
  });
  document.querySelectorAll('[data-i18n-aria]').forEach((element) => {
    element.setAttribute('aria-label', t(element.dataset.i18nAria));
  });
  $('language').value = state.lang;
  $('sourceLanguage').value = state.sourceLanguage;
  $('memorySpace').value = state.memorySpace;
  $('memoryFollow').checked = state.memoryFollow;
}

function sliderValue(instructionsPerSecond) {
  const value = Math.max(MIN_TEMPO, Math.min(MAX_TEMPO, instructionsPerSecond));
  const fraction = Math.log(value / MIN_TEMPO) / TEMPO_LOG_RANGE;
  return Math.round(fraction * TEMPO_STEPS);
}

function instructionsPerSecond(position) {
  const bounded = Math.max(0, Math.min(TEMPO_STEPS, position));
  if (bounded === 0) {
    return MIN_TEMPO;
  }
  if (bounded === TEMPO_STEPS) {
    return MAX_TEMPO;
  }
  const logarithm = Math.log(MIN_TEMPO)
    + bounded / TEMPO_STEPS * TEMPO_LOG_RANGE;
  return Math.max(MIN_TEMPO, Math.min(MAX_TEMPO, Math.round(Math.exp(logarithm))));
}

function stateLabelKey() {
  if (state.running) {
    return 'control.state.running';
  }
  if (state.cpuState === 2) {
    return 'control.state.stopped';
  }
  if (state.cpuState === 3) {
    return 'control.state.crashed';
  }
  if (state.operationError) {
    return 'control.state.error';
  }
  return 'control.state.paused';
}

function cpuStateKey() {
  return [
    'cpu.state.running', 'cpu.state.waiting',
    'cpu.state.stopped', 'cpu.state.crashed',
  ][state.cpuState] || 'cpu.state.unknown';
}

function renderDynamicText() {
  $('tempoValue').textContent = t('control.tempo.value', [state.tempo]);
  $('stateLabel').textContent = t(stateLabelKey());
  $('cpuState').textContent = t(cpuStateKey());
  const language = t(state.sourceLanguage === 'sysc' ? 'editor.sysc' : 'editor.assembler');
  const buildState = t(state.dirty ? 'editor.dirty' : 'editor.built');
  $('sourceStatus').textContent = `${t('editor.status', [language, $('source').value.length])} · ${buildState}`;
  $('consoleStatus').textContent = t('console.stats', [$('console').textContent.length]);
}

function renderControls() {
  const hasApi = Boolean(state.api);
  $('step').disabled = !hasApi || state.running;
  $('run').disabled = !hasApi || state.running;
  $('pause').disabled = !state.running;
  $('reset').disabled = !hasApi;
  $('check').disabled = !hasApi;
  $('tempo').disabled = !hasApi;
  $('memoryGo').disabled = !hasApi;
  $('memoryAddress').disabled = !hasApi;
  $('memorySpace').disabled = !hasApi;
  $('memoryFollow').disabled = !hasApi;
  renderDynamicText();
}

function formatHex(value) {
  return `0x${(Number(value) >>> 0).toString(16).toUpperCase().padStart(8, '0')}`;
}

function formatDecimal(index, value) {
  const number = Number(value);
  return UNSIGNED_REGISTERS.has(index) ? String(number >>> 0) : String(number | 0);
}

function setFlag(id, value) {
  $(id).checked = value;
}

function renderRegisters(parts) {
  const body = document.querySelector('#registers tbody');
  body.replaceChildren();
  for (let index = 0; index < REGISTER_NAMES.length; index++) {
    const row = document.createElement('tr');
    const name = document.createElement('td');
    const hex = document.createElement('td');
    const decimal = document.createElement('td');
    name.textContent = REGISTER_NAMES[index];
    hex.textContent = formatHex(parts[index]);
    decimal.textContent = formatDecimal(index, parts[index]);
    row.append(name, hex, decimal);
    body.appendChild(row);
  }

  const flags = Number(parts[7]) >>> 0;
  setFlag('flag-cf', (flags & 0x01) !== 0);
  setFlag('flag-zf', (flags & 0x40) !== 0);
  setFlag('flag-sf', (flags & 0x80) !== 0);
  setFlag('flag-if', (flags & 0x200) !== 0);
  setFlag('flag-of', (flags & 0x800) !== 0);
  const cr0 = Number(parts[8]) >>> 0;
  setFlag('flag-pg', (cr0 & 0x80000000) !== 0);
}

function formatAddress(value) {
  return formatHex(value);
}

function parseAddress(text) {
  let value = String(text).trim();
  if (/^0x/i.test(value)) {
    value = value.slice(2);
  }
  if (!/^[0-9a-fA-F]{1,8}$/.test(value)) {
    return null;
  }
  return parseInt(value, 16) >>> 0;
}

function renderMemoryError() {
  const element = $('memoryError');
  const key = state.memoryErrorKey;
  element.hidden = !key;
  element.textContent = key
    ? `${t(key)}${state.memoryErrorDetail ? `: ${state.memoryErrorDetail}` : ''}`
    : '';
}

function setMemoryError(key, detail = '') {
  state.memoryErrorKey = key;
  state.memoryErrorDetail = detail;
  renderMemoryError();
}

function renderMemory(parts) {
  if (state.api && parts && state.memoryFollow && parts.length > 6) {
    state.memoryAddress = parseInt(parts[6], 16) >>> 0;
    state.memorySpace = 'virtual';
    $('memorySpace').value = 'virtual';
    $('memoryAddress').value = formatAddress(state.memoryAddress);
  }
  if (!state.api || !parts) {
    $('memoryRows').textContent = '';
    setMemoryError(null);
    return;
  }
  if (state.activeTab !== 'memory') {
    return;
  }
  try {
    const rows = state.api.getMemoryRows(state.memoryAddress, MEMORY_ROWS,
      state.memorySpace === 'physical' ? 1 : 0);
    const error = state.api.getLastError();
    if (error) {
      $('memoryRows').textContent = '';
      setMemoryError('memory.readError', error);
    } else {
      $('memoryRows').textContent = rows;
      setMemoryError(null);
    }
  } catch (error) {
    $('memoryRows').textContent = '';
    setMemoryError('memory.readError', errorDetail(error));
  }
}

function navigateMemory() {
  if (!state.api) {
    return;
  }
  const value = parseAddress($('memoryAddress').value);
  if (value === null) {
    setMemoryError('memory.invalidAddress');
    return;
  }
  state.memoryAddress = value;
  state.memorySpace = $('memorySpace').value;
  state.memoryFollow = false;
  $('memoryFollow').checked = false;
  setMemoryError(null);
  refreshView();
}

function refreshView() {
  let parts = null;
  if (!state.api) {
    renderMemory(null);
    renderControls();
    renderNotices();
    return;
  }
  try {
    const view = state.api.getMachineView();
    if (view) {
      parts = view.split(',');
      state.cpuState = Number(parts[14]);
      renderRegisters(parts);
      $('logicalTime').textContent = parts[15] || '0';
    }
    $('console').textContent = state.api.getConsoleText() || '';
  } catch (error) {
    state.api = null;
    showNotice('backend', 'app.backend.failed', [], true, error.message || String(error));
  }
  renderMemory(parts);
  renderControls();
  renderNotices();
}

function getApi() {
  if (state.api) {
    return state.api;
  }
  const candidates = [window.SysOMatWeb, window.WebFacade, window];
  for (const candidate of candidates) {
    if (candidate && typeof candidate.init === 'function') {
      return candidate;
    }
  }
  throw new Error(t('app.backend.exportsMissing'));
}

function errorDetail(error) {
  return error && error.message ? error.message : String(error);
}

function buildSource(load) {
  try {
    const api = getApi();
    const source = $('source').value;
    let image;
    if (state.sourceLanguage === 'sysc') {
      const generated = api.compileSysc(source);
      const compileError = api.getLastError();
      if (compileError) {
        state.operationError = compileError;
        showNotice('editor', 'editor.error', [], true, compileError);
        showNotice('footer', 'status.error', [], true, compileError);
        refreshView();
        return false;
      }
      image = api.assemble(generated);
    } else {
      image = api.assemble(source);
    }
    const assembleError = api.getLastError();
    if (assembleError || !image || image.length === 0) {
      const detail = assembleError || t('editor.emptyImage');
      state.operationError = detail;
      showNotice('editor', 'editor.error', [], true, detail);
      showNotice('footer', 'status.error', [], true, detail);
      refreshView();
      return false;
    }

    if (load) {
      const loaded = api.loadProgram(image);
      const loadError = api.getLastError();
      if (!loaded || loadError) {
        const detail = loadError || t('editor.loadFailed');
        state.operationError = detail;
        showNotice('editor', 'editor.error', [], true, detail);
        showNotice('footer', 'status.error', [], true, detail);
        refreshView();
        return false;
      }
      state.lastImage = image;
      state.loaded = true;
      state.dirty = false;
      state.operationError = '';
      state.memoryAddress = DEFAULT_MEMORY_ADDRESS;
      state.memorySpace = 'virtual';
      state.memoryFollow = false;
      $('memorySpace').value = 'virtual';
      $('memoryFollow').checked = false;
      $('memoryAddress').value = formatAddress(state.memoryAddress);
      showNotice('editor', 'editor.loaded', [image.length], false);
      showNotice('footer', 'status.loaded', [image.length], false);
    } else {
      state.operationError = '';
      showNotice('editor', 'editor.check.success', [], false);
      showNotice('footer', 'status.checked', [], false);
    }
    refreshView();
    return true;
  } catch (error) {
    state.operationError = errorDetail(error);
    showNotice('editor', 'editor.error', [], true, state.operationError);
    showNotice('footer', 'status.error', [], true, state.operationError);
    refreshView();
    return false;
  }
}

function ensureReady() {
  return (state.loaded && !state.dirty) || buildSource(true);
}

function pause() {
  state.running = false;
  state.runGeneration++;
  if (state.runTimer !== null) {
    clearTimeout(state.runTimer);
    state.runTimer = null;
  }
  renderControls();
  renderNotices();
}

function scheduleRun(generation) {
  if (!state.running || generation !== state.runGeneration) {
    return;
  }
  const delay = Math.max(10, 1000 / state.tempo);
  state.runTimer = setTimeout(() => {
    state.runTimer = null;
    if (!state.running || generation !== state.runGeneration) {
      return;
    }
    const batch = Math.max(1, Math.round(state.tempo * delay / 1000));
    try {
      const executed = state.api.run(batch);
      const error = state.api.getLastError();
      if (error) {
        state.operationError = error;
        showNotice('footer', 'status.error', [], true, error);
        pause();
        refreshView();
        return;
      }
      state.operationError = '';
      refreshView();
      const cpuState = state.api.getCpuState();
      if (executed < batch || cpuState === 2 || cpuState === 3) {
        pause();
        showNotice('footer', cpuState === 2 ? 'status.stopped' : 'status.paused', [], false);
        refreshView();
      } else {
        scheduleRun(generation);
      }
    } catch (error) {
      state.operationError = errorDetail(error);
      showNotice('footer', 'status.error', [], true, state.operationError);
      pause();
      refreshView();
    }
  }, delay);
}

function onStep() {
  pause();
  if (!ensureReady()) {
    return;
  }
  try {
    const api = getApi();
    api.step();
    const error = api.getLastError();
    state.operationError = error;
    showNotice('footer', error ? 'status.error' : 'status.stepped', [], Boolean(error), error);
    refreshView();
  } catch (error) {
    state.operationError = errorDetail(error);
    showNotice('footer', 'status.error', [], true, state.operationError);
    refreshView();
  }
}

function onRun() {
  if (state.running) {
    return;
  }
  if (!ensureReady()) {
    return;
  }
  state.running = true;
  state.operationError = '';
  state.runGeneration++;
  const generation = state.runGeneration;
  showNotice('footer', 'status.running', [], false);
  refreshView();
  scheduleRun(generation);
}

function onPause() {
  pause();
  showNotice('footer', 'status.paused', [], false);
  refreshView();
}

function onReset() {
  pause();
  try {
    const api = getApi();
    api.init();
    state.loaded = false;
    state.cpuState = 0;
    state.operationError = '';
    if (state.lastImage) {
      const restored = api.loadProgram(state.lastImage);
      const error = api.getLastError();
      if (!restored || error) {
        state.operationError = error || t('editor.loadFailed');
        state.loaded = false;
        showNotice('footer', 'status.error', [], true, state.operationError);
        refreshView();
        return;
      }
      state.loaded = true;
    }
    showNotice('footer', 'status.reset', [], false);
    refreshView();
  } catch (error) {
    state.operationError = errorDetail(error);
    showNotice('footer', 'status.error', [], true, state.operationError);
    refreshView();
  }
}

function saveSession() {
  pause();
  if (!ensureReady()) {
    return;
  }
  try {
    const api = getApi();
    const snapshot = api.saveSnapshot();
    const error = api.getLastError();
    if (error || !snapshot || snapshot.length === 0) {
      state.operationError = error || t('session.saveFailed');
      showNotice('footer', 'status.error', [], true, state.operationError);
      refreshView();
      return;
    }
    // Convert the byte array to a Blob and trigger a download.
    const blob = new Blob([new Uint8Array(snapshot)], { type: 'application/octet-stream' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `sysomat-session-${Date.now()}.bin`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
    showNotice('footer', 'session.saved', [snapshot.length], false);
    refreshView();
  } catch (error) {
    state.operationError = errorDetail(error);
    showNotice('footer', 'status.error', [], true, state.operationError);
    refreshView();
  }
}

function loadSession() {
  pause();
  if (!ensureReady()) {
    return;
  }
  $('sessionFileInput').click();
}

function handleSessionFileSelect(event) {
  const file = event.target.files[0];
  event.target.value = ''; // Reset so the same file can be selected again
  if (!file) {
    return;
  }
  const reader = new FileReader();
  reader.onload = function(e) {
    try {
      const api = getApi();
      const bytes = new Uint8Array(e.target.result);
      const restored = api.restoreSnapshot(bytes);
      const error = api.getLastError();
      if (!restored || error) {
        state.operationError = error || t('session.loadFailed');
        showNotice('footer', 'status.error', [], true, state.operationError);
        refreshView();
        return;
      }
      state.loaded = true;
      state.dirty = false;
      showNotice('footer', 'session.loaded', [], false);
      refreshView();
    } catch (error) {
      state.operationError = errorDetail(error);
      showNotice('footer', 'status.error', [], true, state.operationError);
      refreshView();
    }
  };
  reader.onerror = function() {
    state.operationError = t('session.loadFailed');
    showNotice('footer', 'status.error', [], true, state.operationError);
    refreshView();
  };
  reader.readAsArrayBuffer(file);
}

function switchTab(tabName) {
  state.activeTab = tabName;
  document.querySelectorAll('[data-tab]').forEach((tab) => {
    const selected = tab.dataset.tab === tabName;
    tab.classList.toggle('active', selected);
    tab.setAttribute('aria-selected', String(selected));
  });
  document.querySelectorAll('.tab-panel').forEach((panel) => {
    const selected = panel.id === `panel-${tabName}`;
    panel.classList.toggle('active', selected);
    panel.hidden = !selected;
  });
  refreshView();
}

async function changeLanguage() {
  const language = $('language').value;
  state.lang = language;
  try {
    localStorage.setItem('sysomat.web.lang', language);
  } catch (error) {
    // The selected language still applies for this page view.
  }
  try {
    await loadMessages(language);
    applyStaticTranslations();
    refreshView();
  } catch (error) {
    showNotice('backend', 'app.i18n.failed', [], true, errorDetail(error));
  }
}

function bindEvents() {
  $('step').addEventListener('click', onStep);
  $('run').addEventListener('click', onRun);
  $('pause').addEventListener('click', onPause);
  $('reset').addEventListener('click', onReset);
  $('saveSession').addEventListener('click', saveSession);
  $('loadSession').addEventListener('click', loadSession);
  $('sessionFileInput').addEventListener('change', handleSessionFileSelect);
  $('check').addEventListener('click', () => buildSource(false));
  $('language').addEventListener('change', changeLanguage);
  $('sourceLanguage').addEventListener('change', () => {
    state.sourceLanguage = $('sourceLanguage').value;
    state.dirty = true;
    clearNotice('editor');
    renderControls();
  });
  $('source').addEventListener('input', () => {
    state.dirty = true;
    state.operationError = '';
    clearNotice('editor');
    renderControls();
  });
  $('tempo').addEventListener('input', () => {
    state.tempo = instructionsPerSecond(Number($('tempo').value));
    renderDynamicText();
  });
  $('memoryGo').addEventListener('click', navigateMemory);
  $('memoryAddress').addEventListener('keydown', (event) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      navigateMemory();
    }
  });
  $('memoryAddress').addEventListener('input', () => setMemoryError(null));
  $('memorySpace').addEventListener('change', () => {
    state.memorySpace = $('memorySpace').value;
    if (state.memorySpace === 'physical') {
      state.memoryFollow = false;
      $('memoryFollow').checked = false;
    }
    setMemoryError(null);
    refreshView();
  });
  $('memoryFollow').addEventListener('change', () => {
    state.memoryFollow = $('memoryFollow').checked;
    if (state.memoryFollow) {
      state.memorySpace = 'virtual';
      $('memorySpace').value = 'virtual';
    }
    setMemoryError(null);
    refreshView();
  });
  document.querySelectorAll('[data-tab]').forEach((tab) => {
    tab.addEventListener('click', () => switchTab(tab.dataset.tab));
  });
  document.addEventListener('keydown', (event) => {
    if (event.key === 'F7') {
      event.preventDefault();
      onStep();
    } else if (event.key === 'F5') {
      event.preventDefault();
      if (event.shiftKey) {
        onPause();
      } else {
        onRun();
      }
    }
  });
}

function initializeBackend() {
  try {
    const api = getApi();
    api.init();
    state.api = api;
    showNotice('backend', 'app.backend.ready', [], false);
    buildSource(true);
    refreshView();
  } catch (error) {
    state.api = null;
    showNotice('backend', 'app.backend.failed', [], true, errorDetail(error));
    renderControls();
    renderNotices();
  }
}

function initialize() {
  bindEvents();
  $('source').value = DEFAULT_SOURCE;
  $('tempo').value = sliderValue(state.tempo);
  $('memoryAddress').value = formatAddress(state.memoryAddress);
  $('memorySpace').value = state.memorySpace;
  $('memoryFollow').checked = state.memoryFollow;
  state.lang = initialLanguage();
  renderControls();
  loadMessages(state.lang)
    .then(() => {
      applyStaticTranslations();
      initializeBackend();
    })
    .catch((error) => {
      showNotice('backend', 'app.i18n.failed', [], true, errorDetail(error));
      renderControls();
      renderNotices();
    });
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', initialize);
} else {
  initialize();
}
