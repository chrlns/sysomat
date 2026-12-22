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
locals with `sub esp, 4*n` (n = number of 4-byte slots: one per scalar
declaration, the element count per array declaration; blocks included).
Locals live at `[ebp-4]`, `[ebp-8]`, ... in declaration order; each
local occupies a full 4-byte slot, including `char`s. The array base
address is the first element, so `a[k]` sits at `base + 4*k`. The
epilogue is `mov esp, ebp; pop ebp; ret`; it is
emitted at every `return` and once more for the fall-through.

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
  element size (`shl`/`shr` by 1 or 2); `p - q` divides the difference
  by the element size (`sar`, signed).
- Pointer comparisons (`<`, `<=`, `>`, `>=`) are **unsigned**
  (`jb`/`jbe`/`ja`/`jae` patterns), as required by AGENTS.md section 5;
  `==` and `!=` are plain equality.
- An array used as a value decays to the address of its first element
  (`lea` for locals, the data label for globals).
- Indexing computes `base + index * element_size`. The analyzer rejects
  constant indices outside the array; **non-constant indices are not
  checked at runtime** in this stage — an out-of-range index faults on
  the machine like on real hardware without a guard.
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
- Division and remainder are signed (`cdq` + `idiv`); division by zero
  raises #DE and ends the process like on the machine (section 4.2).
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
(`int 0x80`, `in`/`out`, MMIO).

## 9. Source mapping

Every generated instruction line carries a `; sysc <line>` comment
with the one-based SysC source line, so the symbolic listing of the
assembler (T4.1) shows the origin of each instruction.

## 10. Kernel modules (T6.5)

`generate(unit, false)` produces a kernel module: no `_start`, no
`main` check, and `__kernel`/`__interrupt` functions are allowed
(they are rejected in user-program mode).

**Layout.** `.text` starts at `KERNEL_MODULE_VA` (0xE0000000) via an
`org` directive; the region sits above the largest kernel direct map
(0xC0000000 + 256 MiB = 0xD0000000) and below the MMIO pages
(0xF0000000), so module code and data never alias machine
infrastructure. `.data` follows at the next page boundary, as for user
programs.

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

1. `Loader.loadKernelModule(program)` copies the segments into fresh
   frames and maps them at their virtual addresses with kernel
   permissions in the shared tables; page tables created for the
   module are linked into the directories of the processes that
   already exist, and into every future process.
2. `SyscKernelModules.installInterruptHandlers(loader, unit, program)`
   resolves every `__interrupt(n)` function to its label address and
   marks the IDT entry (8 bytes: handler address; flags with bit 0
   present and bits 1 to 2 DPL) through
   `Loader.setIdtHandler(vector, address, dpl)`. Vector `0x80` uses
   DPL 3 so ring-3 `int 0x80` can reach the handler; all other vectors
   use DPL 0.
3. The machine dispatches: a present IDT entry wins over a Java
   handler, a Java handler wins over #GP (AGENTS.md section 3.3).

GUI-6b also accepts Assembler kernel modules. An Assembler label named
`interrupt_<vector>:` in `.text` marks the handler entry for that vector,
for example `interrupt_32:` for the timer. Decimal and `0x` hexadecimal
vectors are accepted, and the prefix is case-insensitive; `.data` labels
and `equ` constants are not handlers. The module uses the same kernel
module layout and DPL rule as above. The GUI installer tracks the
vectors it installed so reset can clear only those entries and restore
the Java handlers.

A SysC timer handler that replaces the Java handler also takes over
the duties the Java handler had: sleep wakeups and preemption. Unless
the module implements those duties itself, it must not run programs
that rely on `sleep` or on round-robin preemption.