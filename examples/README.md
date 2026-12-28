# Sys-O-Mat examples / Sys-O-Mat-Beispiele

This directory contains nineteen logical examples in Assembler and SysC.
Some SysC examples need separate user and kernel-module files because the
two translation modes are intentionally distinct. The canonical sources are
this top-level directory; the end-to-end tests read them directly and do not
keep duplicate copies.

Dieses Verzeichnis enthält neunzehn logische Beispiele in Assembler und SysC.
Manche SysC-Beispiele benötigen getrennte Dateien für Nutzerprogramm und
Kernelmodul, weil die beiden Übersetzungsmodi bewusst getrennt sind. Die
kanonischen Quellen liegen in diesem Verzeichnis auf oberster Ebene; die
End-to-End-Tests lesen sie direkt und halten keine Duplikate.

## Reproduce the results / Ergebnisse reproduzieren

Run from the repository root:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Von der Repository-Wurzel aus:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The tests are in the UI test module because core and lang forbid file access
even in tests. Every example runs with a fixed logical-step bound; waiting
CPUs are advanced with `idle()`. Wall-clock time is never used.

Die Tests liegen im UI-Testmodul, weil core und lang Dateizugriffe auch in
Tests verbieten. Jedes Beispiel läuft mit einer festen Grenze logischer
Schritte; wartende CPUs werden mit `idle()` weitergetaktet. Wanduhrzeit wird
nie verwendet.

## Examples and expected end states / Beispiele und erwartete Endzustände

All examples use 4 MiB RAM. Examples 04–06, 10 and 11 use a two-frame pool.
“Stopped” means that all processes have terminated and the CPU is STOPPED.

Alle Beispiele verwenden 4 MiB RAM. Die Beispiele 04–06, 10 und 11 verwenden
einen Pool mit zwei Rahmen. „Stopped“ bedeutet: Alle Prozesse sind beendet
und die CPU ist STOPPED.

| # | Files / Dateien | Expected behavior and end state / Erwartetes Verhalten und Endzustand |
|---|---|---|
| 01 | `01-hello.asm` | Writes `Hello World\n` with syscall 2, then `exit(0)`; stopped. / Gibt `Hello World\n` mit Syscall 2 aus, dann `exit(0)`; stopped. |
| 02 | `02-loops.asm` | A conditional loop sums 1 through 5; `exit(15)`; stopped. / Eine bedingte Schleife summiert 1 bis 5; `exit(15)`; stopped. |
| 03 | `03-function-call.asm` | Passes 21 as a stack argument to `twice`, caller removes the argument; `exit(42)`; stopped. / Übergibt 21 als Stackargument an `twice`, der Aufrufer räumt ab; `exit(42)`; stopped. |
| 04 | `04-page-fault.asm` | The first data read faults, the Java handler loads the page and retries the instruction; one served fault, no eviction, `exit(7)`; stopped. / Der erste Datenzugriff löst einen Fehler aus, der Java-Handler lädt die Seite und wiederholt die Instruktion; ein bedienter Fehler, keine Verdrängung, `exit(7)`; stopped. |
| 05 | `05-working-set.asm` | The data working set is exactly pages `0x401`, `0x402`, `0x403`. Four served faults and two evictions reload `p1` with its original value 11 from the pre-staged swap slot; `exit(0)`; stopped. / Das Daten-Working-Set besteht genau aus den Seiten `0x401`, `0x402`, `0x403`. Vier bediente Fehler und zwei Verdrängungen laden `p1` mit seinem ursprünglichen Wert 11 aus dem vorbereiteten Swap-Slot neu; `exit(0)`; stopped. |
| 06 | `06-tlb.asm` | The second read is one TLB hit. At label `afterSecond`, the harness performs one external TLB flush before the third read. Initial fault/retry and post-flush read produce at least two misses, but still only one served page fault; `exit(7)`; stopped. / Der zweite Lesezugriff ist ein TLB-Hit. Am Label `afterSecond` löst der Test genau einen externen TLB-Flush vor dem dritten Zugriff aus. Initialer Fehler/Wiederholung und Zugriff nach dem Flush erzeugen mindestens zwei Misses, aber weiterhin nur einen bedienten Seitenfehler; `exit(7)`; stopped. |
| 07 | `07-timer.asm` | With timer reload 1, `sleep(2)` blocks for two timer interrupts, then writes `T`; blocked time is positive, `exit(0)`; stopped. / Bei Timer-Reload 1 blockiert `sleep(2)` für zwei Timer-Interrupts und gibt danach `T` aus; die Blockierzeit ist positiv, `exit(0)`; stopped. |
| 08 | `08-context-switch.asm` | The same file is loaded twice. Each process writes `A`, yields, writes `B` and exits. Console: `AABB`; both CR3 values differ; both `exit(0)`; stopped. / Dieselbe Datei wird zweimal geladen. Jeder Prozess schreibt `A`, gibt mit `yield` ab, schreibt `B` und beendet sich. Konsole: `AABB`; beide CR3-Werte unterscheiden sich; beide `exit(0)`; stopped. |
| 09 | `09-round-robin-1.sysc`, `09-round-robin-2.sysc`, `09-round-robin-3.sysc`, `09-round-robin-scheduler.sysc` | The guest `sched_pick` selects the next ready PID cyclically. Console: `123`; six guest calls, no fallback; all processes `exit(0)`; stopped. / Das Gast-`sched_pick` wählt zyklisch die nächste bereite PID. Konsole: `123`; sechs Gast-Aufrufe, kein Fallback; alle Prozesse `exit(0)`; stopped. |
| 10 | `10-replacement-user.sysc`, `10-replacement-victim.sysc` | The guest `page_victim` implements FIFO. Console `O` proves that the value survived eviction and reload; four served faults, two evictions, two guest calls, no fallback; `exit(0)`; stopped. / Das Gast-`page_victim` implementiert FIFO. Konsole `O` belegt, dass der Wert Verdrängung und Neuladen überstanden hat; vier bediente Fehler, zwei Verdrängungen, zwei Gast-Aufrufe, kein Fallback; `exit(0)`; stopped. |
| 11 | `11-page-fault-handler-user.sysc`, `11-page-fault-handler.sysc` | The guest `__interrupt(14)` handler walks page tables and uses the swap device itself. Console `O`; Java served-fault count 0; module counters: 4 faults, 2 evictions, 2 loaded pages; `exit(0)`; stopped. / Der Gast-Handler `__interrupt(14)` geht Seitentabellen selbst durch und nutzt das Swap-Gerät. Konsole `O`; Java-Zähler für bediente Fehler 0; Modulzähler: 4 Fehler, 2 Verdrängungen, 2 geladene Seiten; `exit(0)`; stopped. |
| 12 | `12-ring3-conflict.asm` | `out` is privileged in ring 3. The process aborts with #GP, vector 13 and error code 0, before any console output; stopped after the last process ends. / `out` ist in Ring 3 privilegiert. Der Prozess bricht mit #GP, Vektor 13 und Fehlercode 0 vor jeder Konsolenausgabe ab; stopped nach dem Ende des letzten Prozesses. |
| 13 | `13-structs-u32.sysc` | Struct fields and strict `u32` division produce `exit(0)`; stopped. / Struct-Felder und strikte `u32`-Division führen zu `exit(0)`; stopped. |
| 14 | `14-synchronisation.sysc` | The same file is loaded twice. Shared `XCHG` test-and-set and cooperative compare-and-swap assign the roles; two zero-initialized SysC semaphores use `yield` and produce console `ABC`; shared and private mappings are checked, both processes `exit(0)`, stopped. / Dieselbe Datei wird zweimal geladen. Gemeinsames `XCHG`-Test-and-Set und kooperatives Compare-and-Swap verteilen die Rollen; zwei mit null initialisierte SysC-Semaphore verwenden `yield` und erzeugen Konsole `ABC`; Shared- und private Abbildungen werden geprüft, beide Prozesse `exit(0)`, stopped. |
| 15 | `15-producer-consumer.sysc` | The same file is loaded twice. A one-slot buffer transfers three items; console `ABC`; `produced=consumed=3`, `sharedBuffer=3`, `sum=6`, `emptyCount=1`, `fullCount=0`, `failure=0`; both processes `exit(0)`, stopped. / Dieselbe Datei wird zweimal geladen. Ein Pufferplatz überträgt drei Elemente; Konsole `ABC`; `produced=consumed=3`, `sharedBuffer=3`, `sum=6`, `emptyCount=1`, `fullCount=0`, `failure=0`; beide Prozesse `exit(0)`, stopped. |
| 16 | `16-readers-writers.sysc` | Three copies run two readers and one writer. Both readers read value 5 concurrently (`maxActiveReaders=2`, `readTotal=10`); the writer then increments the value to 6 and writes `W`. Finally `activeReaders=writerActive=0`, `resourceCount=1`, `writeCount=1`, `violation=0`; all processes `exit(0)`, stopped. / Drei Kopien führen zwei Leser und einen Schreiber aus. Beide Leser lesen gleichzeitig Wert 5 (`maxActiveReaders=2`, `readTotal=10`); der Schreiber erhöht ihn danach auf 6 und gibt `W` aus. Am Ende gilt `activeReaders=writerActive=0`, `resourceCount=1`, `writeCount=1`, `violation=0`; alle Prozesse `exit(0)`, stopped. |
| 17 | `17-dining-philosophers.sysc` | Three copies dine once. Ordered fork acquisition prevents a circular wait; console `ABC`; every `meals[role]=1`, all `eating`, wait-for and fork-owner values are 0, `activeEaters=0`, `maxActiveEaters=1`, `violation=0`; all processes `exit(0)`, stopped. / Drei Kopien speisen jeweils einmal. Das geordnete Anfordern der Gabeln verhindert zyklisches Warten; Konsole `ABC`; jedes `meals[role]=1`, alle `eating`-, Wait-for- und Gabel-Besitzerwerte sind 0, `activeEaters=0`, `maxActiveEaters=1`, `violation=0`; alle Prozesse `exit(0)`, stopped. |
| 18 | `18-deadlock.sysc` | Two copies intentionally use opposite lock order. After a fixed 20,000 steps: console `AB`, `lock0.owner=1`, `lock1.owner=2`, `syncWaitFor=[2,1]`, cycle `1 -> 2 -> 1`; the processes do not terminate and the CPU does not stop. This deadlock is the expected end state. / Zwei Kopien verwenden absichtlich entgegengesetzte Sperrreihenfolgen. Nach fest eingestellten 20.000 Schritten: Konsole `AB`, `lock0.owner=1`, `lock1.owner=2`, `syncWaitFor=[2,1]`, Zyklus `1 -> 2 -> 1`; die Prozesse terminieren nicht und die CPU stoppt nicht. Dieser Deadlock ist der erwartete Endzustand. |
| 19 | `19-bankers-algorithm.sysc` | One process initializes a three-process/two-resource state and computes Need and the safety algorithm. Console `S`, `exit(0)`; `bankSafeLength=3`, zero-based safe sequence `P1 -> P0 -> P2`, `bankFinish=[1,1,1]`, `bankWork=[2,2]`. / Ein Prozess initialisiert einen Zustand mit drei Prozessen und zwei Ressourcen und berechnet Bedarf und Sicherheitsalgorithmus. Konsole `S`, `exit(0)`; `bankSafeLength=3`, nullbasierte sichere Sequenz `P1 -> P0 -> P2`, `bankFinish=[1,1,1]`, `bankWork=[2,2]`. |

In examples 10 and 11, `O` is the success character; `X` would report that
the reloaded value was wrong. SysC deliberately has no source comments in
this stage, so the explanation belongs to this document.

In den Beispielen 10 und 11 ist `O` das Erfolgszeichen; `X` würde einen
falschen Wert nach dem Neuladen melden. SysC hat in dieser Stufe absichtlich
keine Quellkommentare; die Erklärung steht deshalb in diesem Dokument.

## Harness configuration / Konfiguration des Testrahmens

- **Pool / Pool:** examples 04–06, 10 and 11 use the four-argument `Loader`
  constructor with two pages as the frame pool. Writable data starts swapped.
  / Die Beispiele 04–06, 10 und 11 verwenden den `Loader`-Konstruktor mit
  vier Argumenten und zwei Seiten als Rahmenpool. Beschreibbare Daten starten
  ausgelagert.
- **TLB flush / TLB-Flush:** example 06 pauses at `afterSecond` and calls
  `Tlb.flush()` once as an external protocol action. In the UI, the equivalent
  action is **Flush TLB / TLB leeren** at that instruction.
  / Beispiel 06 hält bei `afterSecond` an und ruft einmal `Tlb.flush()` als
  externe Protokollaktion auf. In der UI ist die entsprechende Aktion
  **Flush TLB / TLB leeren** bei dieser Instruktion.
- **SysC modules / SysC-Module:** user programs are generated with `_start`;
  kernel modules are generated without `_start`. The harness loads user
  processes first, then the module, and only afterwards installs the guest
  scheduler, victim selector or IDT handlers.
  / Nutzerprogramme werden mit `_start` erzeugt, Kernelmodule ohne `_start`.
  Der Testrahmen lädt zuerst Nutzerprozesse, dann das Modul und installiert
  erst danach Gast-Scheduler, Victim-Selektor oder IDT-Handler.
- **Module state / Modulzustand:** counters are read through the current
  address space mapping, not through a second copy of the module state.
  / Die Zähler werden über die aktuelle Adressraumabbildung gelesen, nicht
  über eine zweite Kopie des Modulzustands.
- **Synchronization / Synchronisation:** example 14 loads the same program
  twice without relying on the timer. The initial program defines the shared
  page; both processes translate it to one physical frame while private data
  remains separate. Two complete runs must produce identical event texts and
  logical timestamps. / Beispiel 14 lädt dasselbe Programm zweimal ohne
  Timer-Abhängigkeit. Das Anfangsprogramm definiert die Shared-Seite; beide
  Prozesse übersetzen sie in denselben physischen Rahmen, während private
  Daten getrennt bleiben. Zwei vollständige Läufe müssen identische
  Ereignistexte und logische Zeitstempel erzeugen.

### Observation metadata / Beobachtungsmetadaten

Examples 15–18 declare `syncProcessCount=N` and `syncWaitFor[N]` in the
shared page. A process claims its role under `syncRoleGuard` and yields once;
with the canonical process-loading order, `role == PID - 1`. A wait-for entry
contains 0 for no edge or the target PID and is reset when the wait ends. PID
edges describe the owner-based locks in examples 17 and 18; semaphore waits in
examples 15 and 16 remain visible through their guard/count words instead of
inventing PID edges. This metadata does not change scheduling or add kernel
blocked states. The **Synchronization / Synchronisation** tab shows the entries
and reports a cycle such as `1 -> 2 -> 1`.

Die Beispiele 15–18 deklarieren `syncProcessCount=N` und `syncWaitFor[N]` in
der Shared Page. Ein Prozess erwirbt seine Rolle unter `syncRoleGuard` und
gibt einmal mit `yield` ab; bei der kanonischen Ladereihenfolge gilt
`role == PID - 1`. Ein Wait-for-Eintrag enthält 0 für keine Kante oder die
Ziel-PID und wird nach dem Warten zurückgesetzt. PID-Kanten beschreiben die
besitzerbezogenen Sperren in den Beispielen 17 und 18; Semaphor-Wartezeiten in
den Beispielen 15 und 16 bleiben über ihre Guard-/Zählwörter sichtbar, ohne
PID-Kanten zu erfinden. Diese Metadaten verändern weder das Scheduling noch
erzeugen sie Kernel-`BLOCKED`-Zustände. Der Tab
**Synchronisation / Synchronization** zeigt die Einträge und meldet einen
Zyklus wie `1 -> 2 -> 1`.

Example 19 exposes `bankAvailable`, `bankWork`, `bankMaximum`,
`bankAllocation`, `bankNeed`, `bankFinish`, `bankSafe`, `bankSafeLength`,
`bankSafeResult`, `bankProcessCount`, and `bankResourceCount`. Matrices are
flattened in row-major order. When these symbols are present, the same tab
shows Available/Work, Maximum/Allocation/Need, Finish, and the safe sequence.
All observation reads use the retained program symbols and the physical
shared frame; they do not advance logical time, fill the TLB, or execute guest
instructions.

Beispiel 19 stellt `bankAvailable`, `bankWork`, `bankMaximum`,
`bankAllocation`, `bankNeed`, `bankFinish`, `bankSafe`, `bankSafeLength`,
`bankSafeResult`, `bankProcessCount` und `bankResourceCount` bereit. Matrizen
sind zeilenweise abgeflacht. Wenn diese Symbole vorhanden sind, zeigt derselbe
Tab Available/Work, Maximum/Allocation/Need, Finish und die sichere Sequenz.
Alle Lesezugriffe der Beobachtung verwenden die retenierten Programmsymbole
und den physischen Shared-Rahmen; sie erhöhen nicht die logische Zeit, füllen
nicht den TLB und führen keine Gastinstruktionen aus.
