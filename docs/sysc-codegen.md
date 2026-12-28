# SysC Code Generation (Teneon T386-SX)

Status: binding for tasks T6.3/T6.4 and following (AGENTS.md sections 5
and 6). The code generator (`lang.sysc.SyscCodeGenerator`) turns an
analyzed SysC unit into Teneon T386-SX assembler source, which the assembler of
T4.1 encodes and the loader of T4.2/T5.1 maps into a process.

## 1. Program entry

A user program gets a `_start` entry as the first label of `.text`
(the loader entry point): it calls `main` and then performs the
`exit` syscall (number 1, AGENTS.md section 4.6) with the return value
of `main` as the exit code. `main` must exist, must take no parameters.
Kernel modules (T6.5) are generated without `_start`.

## 2. Calling convention

Following AGENTS.md section 5:

- Arguments are pushed **right to left**; the first argument ends up
  closest to the return address, at `[ebp+8]`, the second at `[ebp+12]`
  and so on.
- The **caller removes** the arguments after the call
  (`add esp, 4*n`).
- The result arrives in **`eax`**.
- The callee preserves **`ebx` and `ebp`**. The generated code never
  uses `ebx` at all; it uses `eax`, `ecx` and `edx` as scratch
  registers, which are caller-saved.

## 3. Frame layout

Every function starts with `push ebp; mov ebp, esp` and allocates its
locals with `sub esp, 4*n`. Scalar declarations and arrays of scalar
elements retain the original slot layout: one slot per scalar, the element
count per array, and `a[k]` at `base + 4*k`. A struct declaration reserves
`ceil(struct_size / 4)` slots; its base is the first reserved slot and each
field is addressed at `base + field_offset`. Struct arrays reserve
`ceil(array_count * struct_size / 4)` slots and use the complete struct size,
including tail padding, for element scaling. The epilogue is
`mov esp, ebp; pop ebp; ret`; it is emitted at every `return` and once more
for the fall-through.

Locals are **not** zero-initialized (C semantics): reading an
uninitialized local yields leftover stack contents.

## 4. Characters

A `char` value occupies a 4-byte slot but only its low byte matters.
Loads of `char` variables use `movzx eax, byte ...` (values 0..255),
stores use `mov ..., al` / `mov ..., cl`. `char` and `int`
interconvert in arithmetic and assignment; constants assigned to a
`char` must fit into 0..255 (checked by the analyzer).

## 5. Pointers and arrays

- Pointers are 32-bit addresses. `p + n` and `p - n` scale `n` by the
  element size. Sizes 1, 2 and 4 use the original no-op/shift sequences;
  other struct sizes use a multiply, and pointer subtraction uses a signed
  division by the element size. `p - q` divides the difference by that size.
- Pointer comparisons (`<`, `<=`, `>`, `>=`) are **unsigned**
  (`jb`/`jbe`/`ja`/`jae` patterns), as required by AGENTS.md section 5;
  `==` and `!=` are plain equality.
- An array used as a value decays to the address of its first element
  (`lea` for locals, the data label for globals).
- Indexing computes `base + index * element_size`. The analyzer rejects
  `u32` indices and constant indices outside the array; **non-constant
  `int` indices are not checked at runtime** in this stage — an
  out-of-range index faults on the machine like on real hardware without
  a guard.
- `&var` produces the frame or data address; `&array` is rejected
  (use the array name or `&a[0]`).

## 6. Strings

A string literal becomes a NUL-terminated byte sequence in `.data`
(`db` bytes, one label per literal) and has type `char*`. A global
`char*` initialized with a string stores that label's address
(`dd`).

## 7. Control flow and expressions

- Binary operations evaluate the left operand into `eax`, push it,
  evaluate the right operand, copy it to `ecx`, pop the left operand
  back and combine.
- Comparisons produce 0/1 with a `cmp` plus a conditional-jump
  pattern (the Teneon T386-SX has no `setcc`).
- `&&` and `||` short-circuit with labels.
- Signed division and remainder use `cdq` + `idiv`; `u32` division and
  remainder use `xor edx, edx` + `div`. Division by zero raises #DE and ends
  the process like on the machine (section 4.2).
- `if`/`while`/`for`/`return` map to the usual label patterns; a `for`
  declaration initializer gets its own slot like any local.

## 8. `asm` blocks

The lines of an `asm { ... }` block are passed to the assembler
verbatim. Global variables are reachable by name; **local variables
are not** (AGENTS.md section 5). The name denotes the storage
location of the global, so its value needs a memory operand:
`mov eax, [counter]` and `mov [counter], eax`. A global `char*`
initialized with a string literal holds the address of the string;
passing that address to a syscall means dereferencing the global:
`mov ebx, [msg]`. The block gives access to the syscalls and devices
(`int 0x80`, `in`/`out`, MMIO). Raw frame operands such as `[ebp+8]` for a
parameter or `[ebp-4]` for the first local slot remain available; the
synchronization example uses them to return the old value of an `xchg`.

## 9. Source mapping

Every generated instruction line carries a `; sysc <line>` comment
with the one-based SysC source line, so the symbolic listing of the
assembler (T4.1) shows the origin of each instruction.

## 10. Kernel modules (T6.5)

`generate(unit, false)` produces a kernel module: no `_start`, no
`main` check, and `__kernel`/`__interrupt` functions are allowed
(they are rejected in user-program mode).

**Layout.** `.text` starts at the canonical link-time address
`KERNEL_MODULE_VA` (0xE0000000) via an `org` directive, and `.data` follows
at the next page boundary. This is the relocatable image layout, not a fixed
runtime assignment. The loader reserves a first-fit, page-aligned range in
`0xE0000000..0xEFFFFFFF`, above the largest kernel direct map and below the
MMIO pages. It applies one load delta to the segment addresses, absolute
32-bit relocation fields, and address-valued symbols. Relative branches with
address-valued targets and numeric constants remain unchanged. Numeric or
otherwise unsupported direct branch targets, unsupported address algebra,
narrow address fields, and duplicate or overlapping relocations are rejected
before the machine is mutated. Unsupported `equ` address algebra retains its
own symbol kind in the binary image, so a binary or snapshot round trip cannot
reclassify it as a numeric constant.

**`__kernel` functions** are ordinary functions (`ret` epilogue).

**`__interrupt(n)` functions** are handlers. On delivery the machine
pushes the trap frame (on a ring switch: `ss`, user stack, `eflags`,
`cs`, `eip`; otherwise `eflags`, `cs`, `eip`; exceptions 8, 13 and 14
push an error code innermost) and jumps to the handler in ring 0 with
IF cleared. The frame does not save general-purpose registers, so the
handler saves the scratch registers itself: the prologue is
`push eax; push ecx; push edx` before the usual frame, the epilogue
`mov esp, ebp; pop ebp; pop edx; pop ecx; pop eax; iret`. `iret`
restores `eflags`, `eip` and, on a ring switch, the user stack; its
stack adjustment past the frame discards an error code as well, so the
handler never removes it by hand.

**Installation.** Three steps after `Loader.load(program)`:

1. `Loader.loadKernelModule(program)` preflights the complete image and
   capacity, relocates it into an isolated range, and transactionally copies
   the segments into zeroed frames with kernel permissions in the shared
   tables. New page tables are linked into every existing and future process
   directory. The method flushes the TLB and returns a
   `LoadedKernelModule` handle containing the original image, load delta,
   reserved range, virtual pages, and owned data frames.
2. `SyscKernelModules.installInterruptHandlers(loader, unit, handle)`
   resolves every `__interrupt(n)` function through the handle and marks the
   IDT entry (8 bytes: handler address; flags with bit 0 present and bits 1
   to 2 DPL) through `Loader.setIdtHandler(vector, address, dpl)`. All labels
   are resolved and previous gates captured before the first write; a failure
   restores the previous gates. Vector `0x80` uses DPL 3 so ring-3 `int 0x80`
   can reach the handler; all other vectors use DPL 0.
3. The machine dispatches: a present IDT entry wins over a Java
   handler, a Java handler wins over #GP (AGENTS.md section 3.3).

`Loader.loadKernelModule(program)` commits the mapping before returning.
GUI component installers instead use
`Loader.loadKernelModuleForActivation(program)`: they activate their
scheduler, victim selector, or IDT gates and then commit, or restore the
previous component state and abort with the complete page-table, registry,
and allocator undo state. Another module load, any unload, and process creation
are rejected while such an activation is pending, so independent undo states
can never overwrite one another. Abort repeats the EIP and mapping safety
checks and leaves the pending installation intact if they fail.

GUI-6b also accepts Assembler kernel modules. An Assembler label named
`interrupt_<vector>:` in `.text` marks the handler entry for that vector,
for example `interrupt_32:` for the timer. Decimal and `0x` hexadecimal
vectors are accepted, and the prefix is case-insensitive; `.data` labels
and `equ` constants are not handlers. The module uses the same kernel
module layout and DPL rule as above. The GUI installer tracks the
vectors and installation handle so reset can clear those entries, restore
the Java handlers, and reclaim the module.

**Replacement and reset.** Modules of different component kinds coexist.
When one kind is replaced, its successor is fully loaded and activated before
the predecessor is unmapped and its data frames and empty page tables are
released. Component reset detaches the Java fallback and unloads the active
module. Unload is refused if translating a live or saved EIP would release
its instruction frame (including a direct-map alias), if mapping permissions
or a process link changed (apart from hardware A/D bits), if frame ownership
is aliased, or if a frame is already free. Breakpoints are raw virtual
addresses and are not migrated when a module moves. Central
machine Reset remains different: it restores the exact session baseline,
including the module registry and allocator free ranges.

A SysC timer handler that replaces the Java handler also takes over
the duties the Java handler had: sleep wakeups and preemption. Unless
the module implements those duties itself, it must not run programs
that rely on `sleep` or on round-robin preemption.

## 11. Structs and unsigned values

A struct declaration has a deterministic natural layout: fields are aligned
to their own size (1 for `char`, 4 for `int`, `u32` and pointers), and the
complete struct is aligned to its largest field alignment, including tail
padding. Fields may be scalar or pointer values only. Arrays and pointers of
structs use the same layout; `(*p).field` first loads the pointer and then
adds the field offset. Global structs and struct arrays are zero-filled with
exact `db`/`dd` data, including padding. Local structs are not initialized.

Field loads use `movzx` for `char` fields and a 32-bit load for other scalar
or pointer fields. Field stores use the corresponding low-byte or full-word
store. Whole-struct assignment, initialization, expressions, return values,
and parameters are rejected; struct methods and nested struct fields are not
part of this stage. Struct array byte sizes are checked against the
generator's signed 32-bit storage calculation and rejected when they would
overflow it.

`u32` is a strict 32-bit unsigned type, not a C-like mixed signed/unsigned
type. `u32` variables do not mix with `int` or `char` variables in
arithmetic or comparisons. An integer literal next to a `u32` operand is
treated as `u32` in arithmetic and comparisons; direct literals remain
valid for assignment, function arguments, and return values. `u32` indices
and pointer offsets are rejected. Unsigned division/remainder and
relational comparisons use the `div` and unsigned jump sequences described
above. `u32` arrays, pointers, parameters, and return values use the
ordinary 4-byte representation. Array initializers are not supported.

## 12. Shared memory and synchronization

A global declaration prefixed with `__shared` is emitted into `.shared` instead
of `.data`. The assembler places this data segment at `0xD0000000` and marks it
with `Segment.FLAG_WRITABLE | Segment.FLAG_SHARED`; the flag, rather than the
segment name, survives `BinaryFormat` and snapshot round trips. A user program
has at most one shared segment of at most one page. Kernel-module generation
rejects every `__shared` declaration.

The initial program defines the shared layout and initial bytes. Its loader
allocates one physical frame and a machine-wide page table, then links that
table into every process directory. Later programs may repeat a byte-identical
shared declaration or omit it. A different declaration, a private segment in
the shared table's directory, or introducing shared memory after boot is
rejected before shared-frame allocation. Process creation never copies the
initial bytes again. The page is neither swapped nor managed by the frame pool.
Snapshot versions 7 and 8 preserve the current frame contents and the initial
declaration; legacy snapshot versions remain readable without shared state.

`xchg` with a memory operand executes as one atomic instruction. Its read and
write events have the same logical timestamp, and a timer interrupt can be
delivered only before or after that complete step. `atomicTestAndSet` in
`examples/14-synchronisation.sysc` uses this instruction directly.
`atomicCompareAndSwap` acquires the structure's guard with test-and-set,
compares and possibly replaces its value, and releases the guard. This is a
cooperative emulation, not a hardware `cmpxchg`: it is atomic only between
participants that honor the same guard.

`semWait` and `semSignal` use the same visible guard protocol. A waiter that
cannot acquire the semaphore releases the guard and invokes `yield`; it does
not enter the kernel's `BLOCKED` state and never waits on wall-clock time.
Contended interleavings therefore remain deterministic and visible in the CPU
event stream and console. A deadlock remains visible as non-termination.
Shared objects are initialized before participating processes run; the
canonical example uses zero-initialized guards and semaphore counts and loads
the same program twice. Its compare-and-swap assigns the first role and the
two semaphores produce the deterministic console sequence `ABC`.

Examples 15–18 add the read-only observation convention
`syncProcessCount=N` and `syncWaitFor[N]`. The canonical role-claim protocol
yields once after assigning each role, so `role == PID - 1`. A zero wait-for
entry means no edge; any other value is the target PID. Owner-based locks use
these PID edges, while semaphore waits remain visible through their guard and
count words. Example 19 exposes its
Available/Work vectors, Maximum/Allocation/Need matrices, Finish vector, safe
sequence, and counts through the corresponding `bank…` shared symbols.
`SynchronizationModel` resolves these symbols through the retained `Program`
metadata and reads the physical shared frame without guest execution, logical
time changes, or TLB lookups. The Swing tab only renders the resulting
immutable snapshot.
