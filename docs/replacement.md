# Page replacement and live statistics (T8.2/T8.3)

## Strategy

`pub.source.sysomat.kernel.ReplacementStrategy` remains as the public API
and snapshot type, but **FIFO is the only Java strategy**. FIFO evicts the
longest-loaded page; hits do not change the order. The memory laboratory
and page-fault tab show this fixed value as a read-only label, not a
selector. `LoaderReplacementTest` verifies FIFO through the real CPU, MMU
and TLB.

LRU and Clock are deliberately exercises for guest SysC `page_victim`
modules, not Java alternatives. The handler still supplies `loaded_at`,
`last_access`, and `accessed` so students can implement those policies.
A registered guest `VictimSelector` takes precedence over Java FIFO. Every
invalid result, exception, budget overrun, or other failed guest choice
falls back to FIFO and reports the reason. Candidates from multiple
address spaces carry their own page-table A bits and logical times, but
the array has no `cr3` element.

Legacy session snapshots naming `LRU` or `CLOCK` remain readable and
migrate to FIFO; the old Clock-hand field is ignored. This is deliberately
not an algorithm-preserving restore: execution after the restore follows
FIFO. Unknown strategy names are still rejected.

Source migration is intentionally breaking: callers using
`ReplacementStrategy.LRU` or `ReplacementStrategy.CLOCK` must remove the
Java strategy selection and recompile. New machines default to FIFO; to
retain LRU or Clock behavior, install a SysC `page_victim` module instead.

## Address spaces and statistics

The handler registers pages by `(cr3, virtual page number)`. The frame
pool and eviction order are global, so two processes can safely use the
same virtual page number without sharing its bookkeeping. Eviction
always walks the victim's own page directory.

`getPageFaultCount()` reports all vector-14 faults delivered to this
Java handler, including unserved faults; a guest `__interrupt(14)`
handler bypasses these counters. `getPageFaultCount(cr3)` reports one
address space; `getServedFaultCount()` and its `cr3` overload count only
successful loads. The memory laboratory maps each process context's
`cr3` to its PID and displays global and per-process Java-handler totals.
TLB listeners record access times only for an exact current-`cr3`
registration (apart from the documented legacy single-space key); wild
accesses never get attributed to another process or throw into the CPU.

`loaded_at` and `last_access` remain simulator knowledge, not hardware
knowledge (see `upcalls.md` section 6).

## Live page-fault statistics (T8.3)

The **Page faults** tab samples the running machine in logical time; it
does not replay a separate reference string. `PageFaultHandler` notifies
its registered `StatisticsListener`s of every TLB hit/miss access and
every vector-14 fault delivered to the Java handler. A guest
`__interrupt(14)` handler bypasses these events, just as it bypasses the
Java handler's fault counters. Listener registration survives a handler
reset; binding the UI model to another loader detaches from the old
handler, attaches to the new one and clears the displayed history.

For a sample at logical time `T` with configured window `W`, the
interval is `[max(0, T-W), T]` inclusive and its duration is
`min(W, max(1, T))`. The working set is the number of distinct virtual
pages accessed per `cr3` in that interval. The fault rate is
`faultsInWindow * 1000.0 / duration`. Global faults include every
reported address space, even one no longer present in the process table;
per-process rows map events through the process contexts' `cr3` values
at sample time. The Java strategy remains fixed at FIFO; process selection
and the sampling window can be changed live.

The selectable window ranges from 1 through 1,000,000 logical ticks.
The UI retains at most 100,000 raw events and 10,000 samples. Events
dropped at the raw-event bound are counted and shown; ordinary pruning
outside the maximum selectable window and sample-bound eviction are not
counted as drops. Increasing the window therefore does not lose history
that was merely outside a smaller window. CSV export contains every
retained sample, one global row (`pid=0`, with zero as the `cr3`
sentinel) and one row per known process, with header
`logical_time,pid,cr3,working_set,faults_in_window,faults_per_1000_ticks,window_ticks,dropped_events`.
PNG rendering uses `BufferedImage`/`ImageIO` in the UI module. The chart
reserves space for its legend, unit-bearing axis titles, scale labels and
logical-time labels; narrow layouts wrap the legend and time labels instead
of painting over them. Empty histories retain a labelled plot and an explicit
no-data message. Dense contiguous histories use clipped polylines; isolated
markers are spacing-limited and deterministically downsampled to prevent bands
in null-gap series. All chart colours follow the active Workbench or Phosphor
palette. Live values and PNG images use the same retained samples, while CSV
remains the authoritative representation of every sample.

## Changing the frame count

`Loader.rebuildWithFramePool(frameCount, ReplacementStrategy.FIFO)` starts
a fresh machine with the retained programs in their original process order.
The strategy argument remains for API compatibility and is fixed at FIFO.
It is deliberately not an in-place resize: logical time, process state
and page contents start over. The UI's **Apply/reset** action pauses the
controller, preserves breakpoints, language and theme, and then fires
the normal session-rebind event. This explicit rebuild does **not** retain
guest kernel modules, guest IDT registrations, custom scheduler/victim
selectors or timer settings; reinstall them after the rebuild.

Central **Reset** is different: it restores the last saved, loaded, or created
session snapshot, including the frame-pool geometry, Java page-fault
bookkeeping, timer state, and installed module configuration. Current editor
texts and the user's breakpoints remain unchanged. **New** resets both the
project and the machine to the default session. The Apply/reset and Reset
tooltips describe these rules in both UI languages.

The original single-argument registration API is a compatibility path
for one address space. On its first fault, a legacy registration is
adopted into that faulting `cr3`; a second address space must use the
explicit-`cr3` registration overloads rather than relying on adoption.

Current machine-only snapshots use version 7 and current GUI sessions use
version 8. Both add the kernel-module registry, original relocation-aware
module images, load deltas, page/frame ownership, the loader-frame free list,
the STI interrupt-shadow state, and the optional user-shared frame and initial
segment declaration. Session versions 2, 4, 6, and 8 additionally retain user
program images, pool geometry and handler state, and guest scheduler/victim
addresses. Machine-only formats do not retain user `Program` objects and
therefore reject an explicit pool rebuild after restore. Versions 1 through 6
remain readable; legacy LRU/Clock names migrate to FIFO as described above. `BinaryFormat` version 2 preserves
symbols, linear and unsupported address-symbol kinds, and non-overlapping
relocation metadata, while version 1 images remain readable. Current snapshot
restore rejects duplicate page-directory keys and aliased ownership between
module frames, page tables, and process directories before returning a loader.

Legacy machine snapshots do not contain module ownership or free-list
metadata. Their raw mappings and absolute guest addresses are restored, and
new installations check the real shared and process-private page tables before
reusing an address. However, frames already leaked by the old fixed-base
installer cannot be reconstructed safely: legacy component reset detaches the
Java fallback but cannot reclaim those frames. Current snapshots restore the
full handles, so replacement, reset, and subsequent installation reclaim them
normally. Component reset is distinct from central Reset: it unloads one active
component, whereas central Reset restores the exact baseline.
