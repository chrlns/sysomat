# TeaVM web delivery

This document describes the TeaVM (Apache 2.0) translation check for
`sysomat-core` and `sysomat-lang` (issue #25) and the boundaries that
apply to both modules so they stay translatable without modifications
(AGENTS.md section 3.2).

## Running the translation check

The TeaVM compiler runs as an optional Maven profile. The default build
is unaffected:

```sh
mvn -q verify                  # normal build, no TeaVM
mvn -q verify -Pteavm          # build + TeaVM translation check
```

When the `teavm` profile is active, the `teavm-maven-plugin` compiles the
entry point of each headless module to JavaScript:

| Module | Entry point | Output |
|---|---|---|
| `sysomat-core` | `pub.source.sysomat.teavm.CoreTeaVmEntry` | `sysomat-core/target/teavm/sysomat-core.js` |
| `sysomat-lang` | `pub.source.sysomat.lang.teavm.LangTeaVmEntry` | `sysomat-lang/target/teavm/sysomat-lang.js` |

The build fails if TeaVM cannot translate any reachable class or method.
The generated JavaScript files are build artifacts only; they are not
packaged into the fat JAR and not part of the application.

The pinned TeaVM version is defined as `teavm.version` in the parent
`pom.xml` (currently 0.14.1). Version 0.14.1 is the minimum that supports
the JDK 17 APIs used by the codebase, notably
`Integer.toUnsignedLong(int)`, `Integer.compareUnsigned(int, int)`, and
`Long.sum(long, long)`.

## What the entry points exercise

`CoreTeaVmEntry` wires together the central machine components —
physical memory, CPU, MMU with TLB, device space with timer, console,
keyboard and swap device, the boot-info page, the process table, the
frame pool, the timing tracker, the round-robin scheduler, and the
default kernel — and executes a few instruction steps.

`LangTeaVmEntry` assembles a small program, serializes and deserializes
it through the binary format, disassembles the text segment, parses,
analyzes, and compiles a small SysC unit, and boots the machine through
the `Loader`.

Both entry points live in a dedicated `teavm` sub-package and use only
APIs available in the TeaVM class library.

## Boundaries (forbidden APIs)

The following are forbidden in `sysomat-core` and `sysomat-lang` and are
enforced by the ArchUnit rules in
`sysomat-core/src/test/java/pub/source/sysomat/archtest/CoreArchitectureRules.java`
(AGENTS.md section 3.2):

| Forbidden | Reason |
|---|---|
| `java.awt`, `javax.swing`, `javafx.*` | No UI in headless modules; TeaVM has no Swing/AWT |
| `java.io.File`, `java.nio.file`, `java.net` | No file or network access; belongs to the UI module |
| `Thread`, `java.util.concurrent` | No threads; timing belongs to the UI module |
| `Class.forName`, `setAccessible`, `Method.invoke` | No reflection-based runtime magic |
| `org.apache.log4j`, `org.apache.logging.log4j`, `ch.qos.logback` | No logging frameworks with native bindings |
| `sealed` types | Not supported by TeaVM |
| Records in public APIs | Not supported by TeaVM |

Additionally, the layer rules apply: core must not depend on lang or ui,
and lang must not depend on ui.

## APIs used that require TeaVM >= 0.14

The codebase uses the following JDK APIs that are not available in
older TeaVM class libraries:

- `Integer.toUnsignedLong(int)` — used in `Assembler`, `Program`, and
  `Kernel` for unsigned address arithmetic
- `Integer.compareUnsigned(int, int)` — used in `Assembler` and
  `DeviceSpace` for unsigned address comparisons
- `Long.sum(long, long)` — used in address calculations

These are standard JDK 8+ APIs; TeaVM added them to its class library in
version 0.14. They are not forbidden — they are ordinary pure-Java
utilities — but they pin the minimum TeaVM version.

## In-memory streams are allowed

`java.io.ByteArrayInputStream`, `java.io.ByteArrayOutputStream`,
`java.io.DataInputStream`, `java.io.DataOutputStream`,
`java.io.EOFException`, and `java.io.IOException` are used for snapshot
and binary-format serialization. These are in-memory streams without
native bindings and are supported by TeaVM. Only `java.io.File` and
`java.nio.file` are forbidden.

## Production browser adapter (issue #101)

The entries above remain translation smoke tests. The first production
browser slice keeps its JavaScript-facing adapter in `sysomat-web`, rather
than changing the core/lang APIs. `WebFacade` uses TeaVM 0.17.1 and the
`web-js` profile in `sysomat-web/pom.xml`:

```sh
mvn -q -pl sysomat-web -am -DskipTests package -Pweb-js
```

This produces `sysomat-web/target/teavm-js/sysomat-web.js` and copies it
into the static `target/classes/web/js/` directory during packaging. See
[`web-ui.md`](web-ui.md) for the API contract, Swing parity scope, static
demo commands, internationalization, and persistence plan. The existing
core/lang `teavm` profile and its pinned version are unchanged.
