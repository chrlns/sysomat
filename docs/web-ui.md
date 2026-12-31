# Sys-O-Mat browser UI

Issue #101 is implemented in stages. The staged slices add a production
`sysomat-web` module with a TeaVM JavaScript adapter and a static
HTML/CSS/JavaScript frontend. They do not depend on the Swing UI, on the
`sysomat-teavm-bench` prototype, or on external JavaScript libraries.

## Scope and Swing parity

The Swing UI remains the reference for every web change. The current
slices cover the editor/check/build workflow, basic execution controls,
tempo and state display, registers/flags, console output, and a read-only
hexdump memory view. They deliberately keep the Swing control order and
the logarithmic tempo range of 1–10,000 instructions per second (default
100). The memory view supports virtual/physical navigation, EIP following,
translated physical addresses, 16 bytes and ASCII per row, and dashed
unmapped or invalid MMIO bytes.

The following are explicit later-phase exceptions, not silent omissions:

- full Swing feature parity, including Microstep, the event log, page
  tables/memory laboratory, disassembly, stack, devices, statistics, and
  synchronization views;
- debugging and breakpoint editing;
- keyboard input and console encoding controls;
- session download/upload and browser project persistence;
- PNG/CSV export and kernel-module installation.

Each later Swing change must be accompanied by the corresponding web UI
change unless the requester explicitly defines an exception.

## Architecture

```text
sysomat-core -> sysomat-lang -> sysomat-web
                              ├── WebFacade (@JSExport)
                              └── static HTML/CSS/JS + properties bundles

sysomat-ui -> sysomat-dist (unchanged Swing distribution)
```

`WebFacade` owns the machine lifecycle. JavaScript owns DOM updates and
execution scheduling. The adapter exposes only primitives, strings, and
byte arrays. A load builds a fresh `Loader` and replaces the current machine
only after success, so a failed build/load leaves the old machine intact.
The JavaScript backend is the initial production target, following the
recommendation in `teavm-wasm-spike.md`; WasmGC remains a later option.

### JavaScript API

All methods are static exports of `pub.source.sysomat.web.WebFacade`:

| Method | Result |
|---|---|
| `init()` | Create a fresh machine |
| `assemble(String)` | Binary program image or empty array |
| `compileSysc(String)` | Generated assembler source or empty string |
| `loadProgram(byte[])` | Atomic load into a fresh machine |
| `step()` / `run(int)` | Execute one step or a bounded batch |
| `getCpuState()` | `RUNNING=0`, `WAITING=1`, `STOPPED=2`, `CRASHED=3` |
| `getRegister(int)` | Register value by exported index, including CPL |
| `getMachineView()` | Coarse-grained register/state/time snapshot |
| `getConsoleText()` | Simulated console output |
| `getMemoryRows(int, int, int)` | Read-only hexdump rows for virtual or physical addresses |
| `saveSnapshot()` / `restoreSnapshot(byte[])` | Machine snapshot API |
| `getLastError()` | Error text, empty after success |

`getMachineView()` returns 16 comma-separated fields: 14 hexadecimal
register values (`eax` through `cpl`), the CPU state ordinal, and logical
time. Logical time is transported as text rather than a JavaScript bigint.
The frontend formats hexadecimal values as uppercase `0x%08X`; general
arithmetic registers use signed decimal display, while pointers, flags,
control registers, and CPL use unsigned decimal display, matching Swing.

`getMemoryRows(baseAddress, rowCount, addressSpace)` returns up to 4096
newline-separated rows. Address space `0` selects virtual addresses and `1`
selects physical addresses. Each row has the same layout as the Swing
hexdump: selected address, translated physical address, sixteen hexadecimal
bytes, and ASCII. The web view requests 512 rows only while its tab is
active; observation does not update paging A/D bits or execute guest I/O.

## Build and run

The normal reactor build compiles and tests the Java adapter without
requiring a browser:

```sh
mvn -q verify
mvn -q -pl sysomat-web -am -Dtest=WebFacadeTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Build the JavaScript backend and package the static application with the
web-specific profile (TeaVM 0.17.1, Java 25 bytecode):

```sh
mvn -q -pl sysomat-web -am -DskipTests package -Pweb-js
```

Artifacts are written to:

- `sysomat-web/target/teavm-js/sysomat-web.js`
- `sysomat-web/target/classes/web/` (HTML, CSS, JS, properties, and `js/`)
- `sysomat-web/target/sysomat-web-0.1.0-SNAPSHOT.jar`

For a ready-to-serve demo, run:

```sh
sysomat-web/scripts/run-demo.sh
python3 -m http.server 8080 \
  --directory sysomat-web/target/demo
```

Then open `http://localhost:8080/`. The Python command is only a static
file server for local testing; the application has no server component.

## Internationalization and persistence

Visible UI texts are loaded from the bilingual properties bundles
`sysomat-web/src/main/resources/i18n/web_messages_de.properties` and
`web_messages_en.properties`. They are packaged below `web/i18n/` and
loaded by the static frontend. Technical register and assembler names stay
unchanged.

Snapshot save/restore is already available at the adapter boundary for the
next phase. Browser session download/upload will use Blob URLs and a file
input; source files and language/settings can use `localStorage` or
IndexedDB. No persistence UI is enabled in the current slices.
