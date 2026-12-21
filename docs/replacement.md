# Page replacement strategies and live statistics (T8.2/T8.3)

## Strategies

`pub.source.sysomat.kernel.ReplacementStrategy` selects the Java
page-fault handler's eviction policy. FIFO remains the default and
preserves the original load-order behavior.

| Strategy | Eviction rule |
|---|---|
| FIFO | Evict the longest-loaded page. Hits do not change the order. |
| LRU | Evict the page with the oldest logical `last_access`. TLB hits and misses refresh that time. |
| Clock | Scan physical pool frames from index 0. Clear A=1 and advance; evict the first A=0 frame and advance. New loads have A=1. |

Every Clock A-bit clear flushes the TLB immediately. The eviction that
follows flushes it again, so no stale translation can survive either
operation. Changing strategy or resetting the handler returns the Clock
hand to frame 0. Clock also acquires free frames with
`FramePool.acquireLowest()`, so loader staging cannot rotate its
ascending frame-index fill order; FIFO and LRU keep the ordinary FIFO
free-list behavior. `LoaderReplacementTest` verifies all three strategies
through the real CPU, MMU and TLB.

A registered guest `VictimSelector` takes precedence over the Java
strategy. An invalid or failed guest choice still falls back to FIFO.
The candidate arrays retain their T6.6 contract; candidates from
multiple address spaces carry their own page-table A bits and logical
times, but the array has no `cr3` element.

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
at sample time. Changing FIFO/LRU/Clock takes effect without rebuilding
the machine, so the effect on subsequent live samples can be observed.

The selectable window ranges from 1 through 1,000,000 logical ticks.
The UI retains at most 100,000 raw events and 10,000 samples. Events
dropped at the raw-event bound are counted and shown; ordinary pruning
outside the maximum selectable window and sample-bound eviction are not
counted as drops. Increasing the window therefore does not lose history
that was merely outside a smaller window. CSV export contains every
retained sample, one global row (`pid=0`, with zero as the `cr3`
sentinel) and one row per known process, with header
`logical_time,pid,cr3,working_set,faults_in_window,faults_per_1000_ticks,window_ticks,dropped_events`.
PNG rendering uses `BufferedImage`/`ImageIO` in the UI module.

## Changing the frame count

`Loader.rebuildWithFramePool(frameCount, strategy)` starts a fresh
machine with the retained programs in their original process order.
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

The original `MachineSnapshot.save(Loader)` format remains version 1 and
therefore retains its historical limitation: a loader restored from that
format has no retained `Program` objects and rejects this rebuild. GUI-6
sessions use `MachineSnapshot.saveForSession(Loader)` (session snapshot
version 2), which additionally stores the pool geometry, retained program
images, Java page-fault registrations and counters, pool free-list/Clock
state, replacement strategy, and guest scheduler/victim addresses. The
original snapshot API and its tests remain unchanged.
