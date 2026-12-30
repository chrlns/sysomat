// Interop boundary probe for the spike report (issue #115).
// Usage: node interop-probe.mjs <jsDir> <wasmDir>
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const [jsDir, wasmDir] = process.argv.slice(2);

async function loadWasm(dir) {
  await import(path.resolve(dir, 'sysomat-spike.wasm-runtime.js'));
  const bytes = fs.readFileSync(path.resolve(dir, 'sysomat-spike.wasm'));
  return (await globalThis.TeaVM.wasmGC.load(bytes)).exports;
}

const targets = [
  ['JS', require(path.resolve(jsDir, 'sysomat-spike.js'))],
  ['WasmGC', await loadWasm(wasmDir)],
];

for (const [name, api] of targets) {
  console.log(`=== ${name} ===`);
  api.init();

  // 1. byte[] returned to JS: concrete type
  const img = api.assemble('section .text\nstart:\n    nop');
  console.log('1. assemble return type:', img.constructor.name,
    'length:', img.length, 'bytes 0..3:', Array.from(img.slice(0, 4)));

  // 2. mutate the returned array, does the Java side see it? (copy or view?)
  const before = img[0];
  img[0] = (before + 1) & 0xff;
  const img2 = api.assemble('section .text\nstart:\n    nop');
  console.log('2. mutation visible in later call?', img2[0] !== (before + 1) & 0xff
    ? 'no (independent copies)' : 'unexpected');

  // 3. pass a plain JS array instead of Int8Array
  try {
    const ok = api.loadProgram(Array.from(img2));
    console.log('3. plain JS array accepted:', ok, 'error:', JSON.stringify(api.getLastError()));
  } catch (e) {
    console.log('3. plain JS array threw:', e.constructor.name, String(e.message).slice(0, 120));
  }

  // 4. pass null
  try {
    const ok = api.loadProgram(null);
    console.log('4. null accepted:', ok, 'error:', JSON.stringify(api.getLastError()).slice(0, 120));
  } catch (e) {
    console.log('4. null threw:', e.constructor.name, String(e.message).slice(0, 120));
  }

  // 5. wrong argument type for int parameter
  try {
    const v = api.getRegister('not-a-number');
    console.log('5. string arg for int accepted, value:', v);
  } catch (e) {
    console.log('5. string arg for int threw:', e.constructor.name, String(e.message).slice(0, 120));
  }

  // 6. unicode string round trip
  api.init();
  const unicodeSrc = 'section .text\nstart:\n    nop ; comentário \u00e4\u00f6\u00fc \u4e2d\u6587 \u{1F600}';
  const uimg = api.assemble(unicodeSrc);
  console.log('6. unicode assemble error:', JSON.stringify(api.getLastError()).slice(0, 160),
    'image length:', uimg.length);

  // 7. long string argument (1 MB source comment)
  const bigSrc = 'section .text\nstart:\n    nop ;' + 'x'.repeat(1024 * 1024);
  const t0 = process.hrtime.bigint();
  api.assemble(bigSrc);
  const t1 = process.hrtime.bigint();
  console.log('7. 1 MB string arg assemble:', (Number(t1 - t0) / 1e6).toFixed(1), 'ms, error:',
    JSON.stringify(api.getLastError()).slice(0, 100));

  // 8. exception behavior: call exported method that throws internally
  //    (facade catches everything, so probe getLastError instead) and
  //    calling a non-existent export
  try {
    api.nonExistentMethod();
    console.log('8. non-existent export: no error (unexpected)');
  } catch (e) {
    console.log('8. non-existent export threw:', e.constructor.name, String(e.message).slice(0, 100));
  }

  // 9. byte[] identity: does saveSnapshot return a fresh copy each time?
  api.init();
  const s1 = api.saveSnapshot();
  const s2 = api.saveSnapshot();
  console.log('9. snapshot arrays identical reference?', s1 === s2,
    'same content length?', s1.length === s2.length);

  console.log('');
}
