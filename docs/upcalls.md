# Guest Upcalls and Replaceable Kernel Parts (Teneon T386-SX)

Status: binding for the SysC upcall contract (AGENTS.md section 3.3). The
kernel of `sysomat-core` is Java code that runs outside the simulated CPU
but only touches the machine through the same structures guest code uses.
A SysC kernel module can replace three decision points — the scheduler,
the page-victim choice and the trap handlers — and the kernel calls back
into the guest through an *upcall*.

This document fixes the upcall contract: how the kernel calls a guest
function, what a guest function may read and return, and what happens
when the guest fails. It is the reference for `GuestScheduler`,
`GuestVictimSelector`, `Kernel.runUpcall` and the SysC integration tests.

## 1. The three replaceable points

| Part | Guest function | Mechanism |
|---|---|---|
| Scheduler | `int sched_pick(int current, int* ready, int n)` | upcall |
| Page victim | `int page_victim(int n, int* page, int* loaded_at, int* last_access, int* accessed)` | upcall |
| Trap handlers (page fault, timer, syscall) | `__interrupt(vector)` function | IDT entry |

The first two are *upcalls*: the kernel runs the guest function in ring 0
and reads its result. The third is a *replacement*: the guest installs an
IDT entry and the machine delivers the vector to it instead of the Java
handler (AGENTS.md section 3.3, "Dispatch").

## 2. Upcall calling convention

The kernel calls the guest function like a normal call on the Teneon T386-SX,
with the
additions below. The guest function is ordinary SysC code marked
`__kernel`.

- **Ring and interrupts:** the upcall runs in ring 0 with `IF=0`, on the
  interrupted kernel stack. The arguments and a sentinel are pushed
  *below* the live `esp`, so the trap frame of the interrupted delivery
  stays intact above them.
- **Arguments:** pushed **right to left** like any SysC call (AGENTS.md
  section 5). The first argument is at `[ebp+8]`, the second at `[ebp+12]`
  and so on. Scalar arguments are passed by value.
- **Array arguments:** an array parameter is passed as a **pointer** to
  the array's first word. The array itself lives on a kernel *scratch
  page* (section 4), one array after another; the pointers the kernel
  passes address those words. The guest reads and writes them through
  ordinary pointer indexing (`ready[i]`); SysC scales the index by the
  element size (4 bytes for `int`).
- **Result:** the function's `eax` when it returns is the upcall result
  (the chosen PID, the chosen candidate index). `ebx` and `ebp` are
  preserved by the callee as usual.
- **Return:** the guest function returns to a **sentinel**. The kernel
  pushes the sentinel value `0` as the return address; when `eip` reaches
  `0` the kernel treats the function as returned and reads `eax`. A
  guest function must therefore `ret` normally — falling off the end is
  not a contract.

The register file of the interrupted context is saved and restored on
every upcall path, so a successful or failed upcall is invisible to the
interrupted code.

Before the arguments and sentinel are written, the kernel preflights the
complete stack range and translates every virtual page independently.
The writes use the saved physical frames, including words that straddle
a page boundary; the stack is not assumed to be physically contiguous.
A missing setup page is served directly by the Java `PageFaultHandler`
without IDT/guest dispatch, because the guest function has not been
entered yet. Translation is then retried with a bounded retry count.
Faults during the guest function itself retain the masked-vector fallback
of section 5.

## 3. Validity of the result

The kernel validates a guest decision and applies the Java default when
the guest does not decide (AGENTS.md section 3.3, "Upcall"): the scheduler
fallback for `sched_pick`, or FIFO page replacement for `page_victim`.
A fallback is reported as a kernel event (`reportUpcallFallback`), and the
Java decision stands.

**`sched_pick`** returns a PID. The result is valid when it:

- names a process in the `ready` array, **or**
- keeps the running process (`pid == current`), **or**
- reports that no process is ready (`-1`).

Anything else is an invalid result and falls back. Keeping the running
process and `-1` are **conservative additions** beyond the bare
"the PID is ready" of AGENTS.md section 3.3: the timer and yield paths
read `-1` as "keep the CPU", and a guest that legitimately answers
"continue what is running" must not be punished with a fallback. This
conservative interpretation is confirmed by the requester and documented
here.

**`page_victim`** returns a candidate index in `0 .. n-1`. An index
outside that range is invalid and falls back to the handler's FIFO order.
Every exception, budget overrun, or other failed guest choice uses the same
FIFO fallback; Java LRU and Clock strategies do not exist.

## 4. The scratch page

Array arguments cannot live on the kernel stack: the guest function's own
frame grows towards them. The kernel therefore keeps a dedicated
**scratch page** (kernel-only, in the direct map) and copies each array
onto it, one after another, before the call. The loader allocates the
page when it builds the machine and registers it with
`Kernel.setUpcallScratchPage(virtualAddress, physicalAddress)` once per
load.

- The page is mapped kernel-only; the guest reaches the arrays only
  through the pointers passed as arguments.
- The total array size must fit in one page; a larger call fails with
  `STACK_SPACE` before the guest runs.
- The scratch page is scratch: its content is overwritten by every
  upcall and carries no meaning between calls.

## 5. Failure modes and the budget

An upcall fails — and the Java default decision applies (scheduler
fallback or FIFO for `page_victim`) — when any of these happens
(`UpcallFailedException.Reason`):

| Reason | Cause |
|---|---|
| `NO_SCRATCH` | no scratch page registered |
| `KERNEL_STACK` | the kernel stack range cannot be translated or served, or the bounded setup retry count is exhausted |
| `STACK_SPACE` | the arrays do not fit in one page |
| `GUEST_EXCEPTION` | a masked fault fired inside the guest (vector in the exception) |
| `MACHINE_STOPPED` | the machine stopped or crashed mid-upcall |
| `BUDGET_EXCEEDED` | the guest ran more than the instruction budget |

- **Instruction budget:** the guest function gets
  `Kernel.UPCALL_BUDGET` = **100 000** instructions. An endless loop
  therefore ends in a `BUDGET_EXCEEDED` fallback instead of hanging the
  machine.
- **Masked vectors:** during an upcall the exception vectors
  `{0, 6, 13, 14}` (#DE, #UD, #GP, #PF) are **masked**: their IDT entries
  are made non-present and any Java handler is replaced by a recorder. A
  fault inside the guest can never reach a guest handler (that would
  recurse); it is recorded and turned into a `GUEST_EXCEPTION` fallback.
  The mask is lifted on every path, including failure.
- **Setup retries:** serving a missing stack page directly through the
  Java handler is limited to 64 retries per stack range. This prevents a
  pathological eviction policy from keeping setup in an endless loop;
  exhaustion becomes `KERNEL_STACK`.
- **Protection scope:** the kernel checks the *decision* (section 3), not
  the guest's memory safety. Ring-0 guest code that corrupts memory
  beyond its frame makes the machine behave visibly wrong or crash; the
  Java application itself never crashes (AGENTS.md section 3.3).

## 6. The page-fault handler's knowledge: `loaded_at` and `last_access`

`page_victim` receives four parallel arrays for the eviction candidates
(loaded, non-pinned pages, in load order):

| Array | Meaning |
|---|---|
| `page` | the candidate's virtual page number |
| `loaded_at` | logical time the page was loaded into its frame |
| `last_access` | logical time the page was last accessed |
| `accessed` | the page's `A` bit, read from the page table |

**`last_access` and `loaded_at` are knowledge of the simulator that real
hardware does not provide.** A real MMU exposes only the `A` (accessed)
and `D` (dirty) bits; it does not timestamp loads or accesses. The
simulator tracks these logical times so a guest can implement exact LRU,
FIFO, or Clock policies for teaching; on real hardware only the `accessed`
array (the `A` bit) and the order of the candidates would be available. The
guest page-fault handler of section 7 must therefore not assume the times
are meaningful outside this simulator.

The Java handler keeps candidates per `(cr3, virtual page)` while sharing
the physical pool. Each candidate's A bit and times come
from its own address space. The upcall array format itself is unchanged
and has no `cr3` array; a guest that needs address-space identity must
keep that knowledge in its own module state.

## 7. Replacing the page-fault handler with `__interrupt(14)`

A SysC module can replace the Java `PageFaultHandler` completely by
installing an IDT entry for vector 14 (`__interrupt(14)` function;
`SyscKernelModules.installInterruptHandlers(loader, unit, handle)`). The
handle returned by `Loader.loadKernelModule` supplies the relocated handler
address; handler activation resolves all labels and restores previous gates
on failure. When the IDT entry is present, the machine delivers #PF to the
guest handler instead of the Java handler (AGENTS.md section 3.3, "Dispatch");
Java FIFO never runs. Module replacement and reset use the same handle to
unmap the retired installation and reclaim its frames after activation has
moved away from it.

A guest handler that manages the frame pool itself must:

- read the pool geometry (start, size) from the **boot-info page**
  (`0xC0001000`), not hard-code it;
- walk the page tables through the **direct map** (`0xC0000000` +
  physical) — the handler runs in ring 0 with the current process's
  `cr3`, and the direct map is mapped in every process;
- load and evict pages through the **swap device** ports
  (`0x70` slot, `0x71` frame, `0x72` command, `0x73` status; AGENTS.md
  section 4.5), which act synchronously with the register write;
- **flush the TLB** after changing a mapping by writing `cr3` (there is
  no `invlpg` on Teneon T386-SX; AGENTS.md section 4.4). Any write to `cr3`
  flushes the TLB under the Teneon T386-SX TLB contract.

A guest handler is guest code: it trusts its own bookkeeping. The machine
does not repair a handler that evicts the wrong page or forgets a TLB
flush — that is the documented protection scope of section 5.

## 8. Deviations from the 80386

- The 80386 has no upcall mechanism; the kernel/guest split here is a
  teaching device (AGENTS.md section 3.3). The calling convention
  otherwise follows the SysC convention of section 5.
- `loaded_at` and `last_access` (section 6) have no 80386 counterpart.
- The scratch page and the masked-vector upcall guard are simulator
  constructs with no 80386 equivalent.