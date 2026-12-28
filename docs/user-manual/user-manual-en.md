# Sys-O-Mat – User Manual

This manual describes the current development stage of Sys-O-Mat. Sys-O-Mat
is an interactive simulator for operating-system internals for teaching at
HAW Hamburg. The user interface is a Swing desktop application; it requires
neither an account nor a server component.

The German version is available as [user-manual.md](user-manual.md). Register,
instruction, fault, and page-table technical terms remain unchanged in both
languages.

## Table of contents

- [1. Installation and start](#sec-installation)
- [2. Window, menu, and session](#sec-window)
- [3. Controlling execution](#sec-execution)
- [4. Views](#sec-views)
- [5. Teneon T386-SX machine model](#sec-machine)
- [6. Assembler reference](#sec-assembler)
- [Individual assembler instructions](#sec-instructions)
- [7. SysC reference](#sec-sysc)
- [8. Examples](#sec-examples)
- [9. Limitations of this development stage](#sec-limitations)
- [10. Exporting this manual](#sec-export)

<a id="sec-installation"></a>

## 1. Installation and start

### Requirements

- JDK 21 or newer
- Maven 3.9 or newer
- a graphical desktop environment for the Swing user interface

### Build

Run all following commands from the repository root:

```sh
mvn -q verify
```

The build checks all four modules and runs the tests. The application is
created as a fat JAR in the `sysomat-dist` module.

### Start

```sh
java -jar sysomat-dist/target/sysomat.jar
```

A new window opens with the sample program. The sample computes
`10 + 20 - 5`, stores the result in the global variable `total`, and then
jumps back to the beginning repeatedly. It produces no console output; the
register, memory, and event views show its execution step by step.

### Check the examples and their end states

The twelve logical examples are in [`examples/`](../../examples/). Their expected
behavior and end states are documented in
[`examples/README.md`](../../examples/README.md). Check all examples end to end
with this command:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The tests are in the UI module because the kernel and compiler do not allow
file access, including in tests, in this development stage.

<a id="sec-window"></a>

## 2. Window, menu, and session

### File menu

| Action | Shortcut | Effect |
|---|---|---|
| New | Ctrl+N | Start a new project and machine with the sample program. |
| Load session… | Ctrl+O | Open a saved `.sysomat` session. |
| Save session… | Ctrl+S | Save machine state, project documents, installed OS modules, bounded event history, language, and theme as `.sysomat`. |
| Exit | Ctrl+Q | Close the window and stop the execution executor. |

The `.sysomat` extension is appended automatically when saving if it is
missing. Loading restores the machine state, the complete project tree and
its source texts, the selected document, installed OS modules, the bounded
event history, and view settings. Event records retain their kind, text,
logical timestamp, sequence number, and generation. The session format uses
version 1 and stores stable document IDs and loader-local installation IDs.
The event-history part is mandatory; files without it are rejected as
malformed. The saved colour theme is restored. Invalid or foreign files and
other versions are rejected with an error message.

### View menu

- **Language:** German or English; switching takes effect at runtime without
  a restart. Other system locales fall back to English.
- **Theme:** Workbench (beige 1980s workbench, default) or Phosphor (dark green CRT color scheme); switching also takes effect at runtime without a restart.

Register, flag, assembler, strategy, and fault names are technical terms and
remain unchanged in both languages.

### Help menu

**User manual (F1)** opens the manual in a separate, non-modal Swing window.
The table of contents and links between language versions also work there.
**About** shows the project description.

<a id="sec-execution"></a>

## 3. Controlling execution

The buttons above the views control the simulated machine:

| Control | Meaning |
|---|---|
| Step | Execute one instruction. On a waiting machine with no pending interrupt, execute one idle cycle. |
| Microstep | Only move the event-list selection through the events of the last manual step; no further instruction and no further logical time. |
| Run | Execute the machine at the selected speed. |
| Pause | Pause execution. |
| Reset | Restore the last session baseline, including installed modules. Editor texts, language, theme, and breakpoints are preserved. |
| Tempo | 1 to 10,000 instructions per second, default 100. Tempo affects wall-clock pacing only, not logical time. |

The status shows, among other states, **Running**, **Paused**, **Breakpoint**,
**Stopped**, **Crashed**, and **Error**.

Click a row in the disassembly, or select it with the keyboard and press
**Enter** or **Space**, to enable or disable a breakpoint at that instruction.
Breakpoints are checked before the instruction. After resuming, the instruction
at the breakpoint is executed once.

**Reset semantics:** Reset restores the machine and the installed module
configuration of the last saved, loaded, or created session, including the
frame pool and timer state. Current editor texts, language, theme, and
breakpoints remain unchanged. **New** instead starts a fresh
project with the sample program and no installed modules.

**Program rebuild:** When a program is rebuilt before **Step/Run**, installed
scheduler, page-replacement, and trap-handler modules are rebuilt from the
source captured at installation and installed into the new machine. The new
machine and module configuration become the Reset baseline only after every
module has been installed successfully. If rebuilding a module fails, the
previous machine and module state remain unchanged. Later edits to an editable
module document do not replace the already installed module source.

**Memory configuration:** applying a different frame count is an explicit fresh
rebuild from retained programs. Installed guest modules are reinstalled from
their installation-time sources using the same transactional rule as for program
rebuilds: the new machine and module configuration become the Reset baseline only
after every module succeeds, and a failure leaves the previous state unchanged.
Custom timer settings are not retained. The frame count can only be applied when
retained programs exist.

<a id="sec-views"></a>

## 4. Views

### System overview

The **System overview** tab summarizes the CPU, memory, processes,
operating-system components, and devices. Its detail buttons open the
corresponding views; the execution controls remain centrally available above
the tabs.

### Editor

The **Editor** tab combines the project tree with the source editor. **Open
document…** imports UTF-8 `.asm` and `.sysc` files, while **New document…**
creates a program or operating-system module document. **Check…** validates the
selected document without changing the machine. Step/Run builds a changed
program automatically; module documents use **Install module** and **Reset**
instead.

### Registers and flags

The **Register** tab shows `eax`, `ebx`, `ecx`, `edx`, `ebp`, `esp`, `eip`,
`eflags`, `cr0`, `cr2`, `cr3`, `idtr`, `ksp`, and `cpl` in hexadecimal and
decimal. CF, ZF, SF, IF, OF, and PG are shown below the table as read-only
indicators.

![Registers and flags](images/en-overview.png)

### Hexdump

The **Hexdump** tab shows 512 rows of 16 bytes starting at the text address by
default. Each row contains the selected virtual or physical address, the
physical address, hexadecimal bytes, and ASCII. Use **Address space**
(**Virtual** or **Physical**), the hexadecimal **Address**, and **Go** (or
**Enter**) to navigate. **Follow EIP** restores virtual mode and follows the
current `eip`. Unmapped memory is marked with `--------` or `--`.

Timer, console, and swap MMIO registers are readable too. Complete aligned
32-bit registers are rendered little-endian as bytes; invalid byte or unaligned
accesses and missing registers are shown as `--`. Observation does not change
device state.

### Disassembly

The **Disassembly** tab shows 24 instruction slots starting at the text address
by default and provides the same address navigation and **Follow EIP**
function. `>` marks the current `eip`, `B` a breakpoint, and `*` both; these
markers and breakpoint toggling apply only in virtual mode. Physical mode
decodes the bytes at the physical address. Unmappable bytes are shown as
`<unmapped>` or `???`. Left-click a row, or press **Enter**/**Space** on the
keyboard-selected row, to toggle its breakpoint.

![Disassembly](images/en-disassembly.png)

### Stack

The **Stack** tab shows 16 dwords starting at the current, 4-byte-aligned
`esp`. The first row is marked with `>`; each row contains an address, a hex
value, and a decimal value. The stack grows downwards.

### Memory lab

The **Memory lab** tab contains:

- a process selector with PID and state;
- details for CR3, exit code, fault cause, and Java page faults;
- the **Flush TLB** button;
- the read-only, fixed Java strategy **FIFO**;
- the frame count and **Apply/reset**;
- a tree of page-directory and page-table entries;
- a bit editor for P, R/W, U/S, A, D, and SW;
- a TLB table with capacity, hits, misses, hit rate, flushes, and evictions;
- a **Page frames** subtab next to **TLB** with one rectangle per physical
  4 KiB frame, virtual-mapping and PID details, a swap-page table, and
  logical-time page-in/page-out markers.

Java page replacement is deliberately FIFO only. LRU and Clock can be
implemented as SysC `page_victim` modules. Every invalid or failed guest
choice falls back to FIFO. Legacy sessions that name LRU or Clock remain
readable but continue with FIFO after restoration, not with the old
algorithm.

Changing bits is a manual machine-intervention mechanism. The bit editor does
not flush the TLB automatically; use **Flush TLB** when needed.

In **Page frames**, click a rectangle to inspect its frame number, physical
address, state, and virtual mappings. Hovering shows the same ownership
information as a tooltip. Address spaces are combined in this first version;
PID and CR3 identify the owner of each mapping. Loaded, free, and
reserved/allocated frames use different colors. The kernel direct map is shown as an alias and is not
counted as occupancy, since it aliases every RAM frame by design. Swapped-out
pages have no physical frame and are therefore listed in the separate swap
table with PID, virtual address, CR3, and swap slot. Blue and red outlines
mark recent page-in and page-out transfers; the text above the grid retains
the latest few markers with their logical timestamps. Java-handler transfers
are reported exactly, while guest-handler mapping changes are observed between
locked view refreshes and can be coalesced within one run batch.

![Memory lab](images/en-memory-lab.png)

### Page faults

The **Page faults** tab is intended for machines with a frame pool. It shows:

- global values or values for the selected process;
- the working set in pages and the page-fault rate per 1,000 logical ticks;
- a configurable window from 1 to 1,000,000 ticks (default 1,000);
- the same read-only, fixed Java FIFO strategy;
- dropped events when the bounded event/sample buffer is exceeded;
- **Export CSV…** and **Export PNG…** for the displayed data.

The CSV file contains logical timestamps, PID/CR3, working set, fault count,
rate, window size, and dropped events. PNG export is at least 640×480 pixels.
The chart labels its axes, units and scale values. Empty histories retain a
labelled plot and an explicit no-data message. Dense contiguous histories use
polylines; isolated markers are spacing-limited and deterministically
downsampled instead of forming bands. CSV is the authoritative representation
of every sample. The legend, time labels and
axis titles adapt to the window size and active colour palette. Live values
and PNG use the same retained samples.

![Page faults](images/en-page-fault.png)

### Console

The **Console** tab shows the complete, read-only output of the simulated
console device. The default **Latin-1** encoding maps each output byte
directly to one character. Use **Character encoding** to select **UTF-8**
instead, so multibyte sequences are displayed as one character. The status
line shows the byte and character counts; an empty buffer is reported as
**No output**.

The manual path to a known output is:

1. In the **Editor**, choose **Open document…** and import
   `examples/01-hello.asm`.
2. Choose **Check…**, then **Run**. The program writes `Hello World` followed
   by a newline and terminates with `exit(0)`.
3. Open the **Console** tab. The expected output is visible there; Reset and
   loading a session update the same view with the corresponding machine
   state.

### Event list

Below the tabs is the event list. The **Kind** filter distinguishes All,
Registers, Memory reads, Memory writes, State, and External. The text filter
ignores case. The list is bounded to 100,000 events; the display shows the
count and selected details. New visible events automatically scroll the list
to the tail unless an older event is explicitly selected; that selection stays
visible for micro-stepping.

<a id="sec-machine"></a>

## 5. Teneon T386-SX machine model

Teneon T386-SX is a simplified, 80386-oriented profile. It has no segmentation,
no GDT, and no `esi`/`edi` registers. Instructions are 16 bytes long and
16-byte aligned.

The processor family is **Teneon**. Model numbers follow historical
counterparts; `-SX` denotes a reduced/simplified variant and `-DX` a
full/realistic variant. Teneon T386-SX is a teaching machine, not an original
Intel product.

### Registers

| Register | Meaning |
|---|---|
| `eax`, `ebx`, `ecx`, `edx` | General 32-bit registers; `al`, `bl`, `cl`, `dl` are their low bytes. |
| `ebp`, `esp` | Frame and stack pointers. |
| `eip` | Address of the next instruction. |
| `eflags` | CF (bit 0), ZF (6), SF (7), IF (9), OF (11). |
| `cr0` | PG (bit 31) enables paging. |
| `cr2` | Fault address of a page fault. |
| `cr3` | Page-directory address; every write flushes the TLB. |
| `idtr` | Base of the Interrupt Descriptor Table. |
| `ksp` | Kernel stack pointer for ring transitions. |
| `cpl` | Current privilege level: 0 or 3. |

### Rings and privileges

Ring 0 is kernel mode and ring 3 is user mode. In ring 3, `hlt`, `cli`, `sti`,
`iret`, `lidt`, `in`, `out`, and accesses to `cr0`, `cr2`, `cr3`, and `ksp`
are privileged and raise #GP. `int n` is allowed in ring 3 only when the
corresponding gate has DPL 3.

### Virtual memory layout

| Address | Contents |
|---|---|
| `0x00400000` | `.text`, followed by `.data` on the next page boundary; user access. |
| below `0xBFFFF000` | user stack growing downwards. |
| from `0xC0000000` | direct map of physical RAM for kernel code, kernel stacks, and page tables. |
| `0xC0001000` | Boot-info page with pool, swap, and process information. |
| `0xF0000000` | Timer (MMIO, kernel). |
| `0xF0001000` | Console (MMIO, user). |
| `0xF0002000` | Swap device (MMIO, kernel). |

With paging disabled, virtual equals physical without page protection.
Ring-3 processes always run with paging enabled.

### Paging and TLB

Paging uses two levels with 4-KiB pages and 4-byte entries. Bits: P (0), R/W
(1), U/S (2), A (5), D (6), frame address (31–12). A swapped-out page has P=0,
bit 9 as the swap marker, and bits 31–12 as the swap slot. Ring 0 ignores the
R/W bit. The fully associative TLB has 16 entries by default with FIFO
replacement and is flushed only by writing `cr3` or by the manual flush.

### Devices

Every register is accessible through ports (`in`/`out`, ring 0 only) and MMIO;
ring 3 can reach only the console through MMIO. All accesses are 32 bits.

| Device | Register | Port | MMIO |
|---|---|---|---|
| Timer | Reload | `0x40` | `0xF0000000` |
| Timer | Control, bit 0 enable | `0x41` | `0xF0000004` |
| Timer | Remaining count, read-only | `0x42` | `0xF0000008` |
| Console | Data | `0x60` | `0xF0001000` |
| Console | Status | `0x61` | `0xF0001004` |
| Swap | Slot | `0x70` | `0xF0002000` |
| Swap | physical frame address | `0x71` | `0xF0002004` |
| Swap | command: 1 read in, 2 write out | `0x72` | `0xF0002008` |
| Swap | Status | `0x73` | `0xF000200C` |

Syntax: `in eax, port` and `out port, eax`; `port` is an immediate value or
`edx`.

### Syscalls

`int 0x80` uses the number in `eax`, arguments in `ebx` and `ecx`, and the
result in `eax`:

| No. | Syscall | Effect |
|---|---|---|
| 1 | `exit(code)` | Terminate the process. |
| 2 | `write(addr, len)` | Write to the console. |
| 3 | `yield()` | Give up the processor. |
| 4 | `sleep(ticks)` | Block for `ticks` timer interrupts. |

### Exceptions

| Vector | Exception | Meaning |
|---|---|---|
| 0 | #DE | Division by zero or quotient overflow. |
| 6 | #UD | Invalid instruction or operand combination. |
| 8 | #DF | Failed exception delivery or a T386-SX paging-infrastructure failure. |
| 13 | #GP | Privileged access, invalid gate access, direct illegal physical access with PG=0, or invalid MMIO width/alignment. |
| 14 | #PF | Readable page-table entry with P=0 or a page-protection violation. |

Exceptions are precise: the faulting instruction leaves no partial changes,
`eip` points to it, and it is repeated after `iret`. With paging enabled, an
unreadable PDE/PTE, an unreadable CR3/table pointer, or a present mapping whose
target does not exist raises #DF with error code 0; this T386-SX rule does not
invoke the ordinary #PF handler and does not overwrite `cr2`. Direct out-of-RAM
accesses with PG=0 remain #GP. Device ranges take precedence over RAM, so a
device registered later can make a previously unavailable address valid.

<a id="sec-assembler"></a>

## 6. Assembler reference

### Basic structure

```asm
section .text
start:
    mov eax, 2
    mov ebx, message
    mov ecx, 12
    int 0x80
    mov eax, 1
    xor ebx, ebx
    int 0x80
section .data
message:
    db 72, 101, 108, 108, 111, 32, 87, 111, 114, 108, 100, 10
```

This is the verified example `examples/01-hello.asm`. It writes `Hello World`
with a newline and terminates the process with exit code 0. Comments start
with `;`.

### Directives and operands

| Element | Meaning |
|---|---|
| `section .text` / `section .data` | Code or data segment. |
| `Label:` | Symbolic address. |
| `org` | Set the location counter absolutely. |
| `db` | 8-bit values. |
| `dw` | 16-bit values. |
| `dd` | 32-bit values. |
| `name equ expr` | Symbolic constant. |

Expressions support decimal and `0x` hexadecimal numbers, labels, `equ`
constants, `+`, `-`, `*`, `/`, parentheses, and unary minus; there are no
bitwise operators. The entry point is the base of the first segment, not
automatically the `start` label. Memory operands are `[disp]`, `[base]`,
`[base+disp]`, and `[base+index*1|2|4+disp]`; the base register must be
written first inside the brackets. Immediate values are 32 bits. Operand
width is 32 bits; 8-bit accesses only through `movzx`/`movsx` for loads and
`mov [mem], al|bl|cl|dl` for stores. For `movzx`/`movsx`, 16-bit memory
sources are valid. A `word` register operand is accepted by the assembler but
raises #UD in the CPU, so register sources must use the 8-bit form. Kernel
addresses such as `org 0xE0000000` are supported as a single literal.

### Instruction table

| Group | Instructions and notes |
|---|---|
| Transfer | `mov`, `movzx`, `movsx`, `lea`, `xchg`, `push`, `pop`. |
| Arithmetic | `add`, `sub`, `inc`, `dec`, `neg`, `imul` (two operands), `div`, `idiv`, `cdq`, `cmp`. `div`/`idiv` operate on `edx:eax`; #DE on division by zero or overflow. |
| Logic | `and`, `or`, `xor`, `not`, `test`, `shl`, `shr`, `sar`. |
| Jumps | `jmp`, `je`, `jne`, `jl`, `jg`, `jle`, `jge`, `ja`, `jae`, `jb`, `jbe`, `call`, `ret`. |
| System | `int`, `iret`, `hlt`, `cli`, `sti`, `lidt`, `in`, `out`, `nop`. |

`hlt` with IF=1 waits for the next interrupt; with IF=0 it stops the machine.
User programs terminate with syscall `exit`.

<a id="sec-instructions"></a>

### Individual instructions

The following tables describe every instruction individually. `rm` denotes a
register or memory operand, `r` a register, and `m` a memory operand. Unless
stated otherwise, flags remain unchanged. Invalid register or operand
combinations raise #UD; accesses to control registers remain privileged.

#### Transfer and stack

| Instruction | Operands and exact effect |
|---|---|
| `mov` (0x01/0x02) | `mov rm, r`, `mov r, rm`, `mov rm, imm32`, or `mov r, imm32` copies a 32-bit value. `mov [mem], al` stores the low byte of `eax`; `bl`, `cl`, and `dl` work analogously; there is no 8-bit register-to-register move. Accesses to `cr0`, `cr2`, `cr3`, and `ksp` raise #GP in ring 3. |
| `movzx` (0x04) | `movzx r32, rm8` or `movzx r32, m16` loads the source and zero-extends it to 32 bits. |
| `movsx` (0x05) | `movsx r32, rm8` or `movsx r32, m16` loads the source and sign-extends it to 32 bits. |
| `lea` (0x06) | `lea r32, m` computes only the effective memory address and writes it to the destination register; no memory read takes place. |
| `xchg` (0x07) | `xchg r32, r32` or `xchg r32, m32` exchanges a register with a register or with a memory contents. |
| `push` (0x08) | `push rm32` decreases `esp` by 4 and stores the 32-bit value at the new stack address. |
| `pop` (0x09) | `pop rm32` reads the 32-bit value at `esp`, increases `esp` by 4, and writes the value to the destination. |

#### Arithmetic

For `add`, `sub`, and `cmp`, the forms `rm, r`, `r, rm`, `rm, imm32`, and
`r, imm32` are allowed. `cmp` calculates like `sub` but does not write back.

| Instruction | Operands and exact effect |
|---|---|
| `add` (0x10) | Adds source and destination; CF indicates an unsigned carry, OF a signed overflow, and SF/ZF the result. |
| `sub` (0x11) | Subtracts source from destination; CF indicates an unsigned borrow, OF a signed overflow, and SF/ZF the result. |
| `cmp` (0x12) | Compares like `sub`; CF, OF, SF, and ZF are set, while the destination remains unchanged. |
| `inc` (0x17) | Increments one operand by 1. CF remains unchanged; OF, SF, and ZF are set like `add` with 1. |
| `dec` (0x18) | Decrements one operand by 1. CF remains unchanged; OF, SF, and ZF are set like `sub` with 1. |
| `neg` (0x19) | Forms the two's-complement negation. CF is 1 except for zero, OF only for `0x80000000`; SF/ZF describe the result. |
| `imul` (0x1B) | `imul r, rm` multiplies signed values and writes the low 32 bits to `r`. CF/OF indicate whether the product does not fit signed 32 bits; SF/ZF describe the result. |
| `div` (0x1C) | `div rm` divides the unsigned 64-bit pair `edx:eax` by the operand. The quotient goes to `eax`, the remainder to `edx`; division by zero or quotient overflow raises #DE. Flags remain unchanged. |
| `idiv` (0x1D) | `idiv rm` performs signed division of `edx:eax`; quotient in `eax`, remainder in `edx`. Division by zero or quotient overflow raises #DE. Flags remain unchanged. |
| `cdq` (0x1E) | Sets `edx` to `0xFFFFFFFF` if `eax` is negative, otherwise to 0, forming the signed 64-bit pair `edx:eax`. |

#### Logic and shifts

For `and`, `or`, `xor`, and `test`, the same operand forms as for `add` apply.
`test` sets only flags and does not write back.

| Instruction | Operands and exact effect |
|---|---|
| `and` (0x13) | Bitwise AND; writes the result. CF and OF become 0, SF/ZF describe the result. |
| `or` (0x14) | Bitwise OR; writes the result. CF and OF become 0, SF/ZF describe the result. |
| `xor` (0x15) | Bitwise exclusive OR; writes the result. CF and OF become 0, SF/ZF describe the result. |
| `not` (0x1A) | Bitwise negation of one operand; all flags remain unchanged. |
| `test` (0x16) | Bitwise AND for flags only; CF and OF become 0, SF/ZF describe the result, and the destination remains unchanged. |
| `shl` (0x20) | `shl rm, imm8` or `shl rm, cl` shifts bits left; vacated bits are filled with 0. |
| `shr` (0x21) | `shr rm, imm8` or `shr rm, cl` shifts bits logically right; vacated bits are filled with 0. |
| `sar` (0x22) | `sar rm, imm8` or `sar rm, cl` shifts bits arithmetically right; the sign bit is preserved. |

The shift count is masked to 5 bits (`count & 31`). For count 0, CF/OF remain
unchanged and SF/ZF describe the unchanged value. For a count greater than 0,
CF is the last bit shifted out. OF for `shl` with count 1 is `MSB(result) XOR
CF`, for `shr` with count 1 `MSB(source) XOR MSB(result)`, and for `sar` with
count 1 always 0; for a larger count OF is 0. SF/ZF describe the shift result.

#### Jumps, call, and return

An immediate target is relative to the address of the following instruction;
a register or memory target is indirect. Jumps do not change flags.

| Instruction | Condition and effect |
|---|---|
| `jmp` (0x30) | Always jumps to the target. |
| `je` / `jz` (0x31) | Jumps when ZF = 1. |
| `jne` / `jnz` (0x32) | Jumps when ZF = 0. |
| `jl` (0x33) | Signed less: SF != OF. |
| `jg` (0x34) | Signed greater: ZF = 0 and SF = OF. |
| `jle` (0x35) | Signed less or equal: ZF = 1 or SF != OF. |
| `jge` (0x36) | Signed greater or equal: SF = OF. |
| `ja` (0x37) | Unsigned above: CF = 0 and ZF = 0. |
| `jae` / `jnb` (0x38) | Unsigned above or equal: CF = 0. |
| `jb` / `jc` (0x39) | Unsigned below: CF = 1. |
| `jbe` (0x3A) | Unsigned below or equal: CF = 1 or ZF = 1. |
| `call` (0x40) | Pushes the address of the following instruction and jumps to the target. |
| `ret` (0x41) | Reads the return address at `esp`, increases `esp` by 4, and sets `eip` to it. |

#### System

| Instruction | Operands and exact effect |
|---|---|
| `int` (0x50) | `int n` invokes vector `n` (low byte) through the IDT or a Java registration. In ring 3 the gate must have DPL 3; entry clears IF and builds a trap frame. |
| `iret` (0x51) | Privileged; restores `eip`, `eflags`, and CPL from the trap frame and, on a ring return, also `esp`. An invalid code selector raises #GP. On a same-ring return, an existing error-code word remains on the stack. |
| `hlt` (0x52) | Privileged; with IF = 1 the CPU waits for the next interrupt, with IF = 0 it stops the machine. |
| `cli` (0x53) | Privileged; clears IF and blocks external interrupts. |
| `sti` (0x54) | Privileged; sets IF and allows external interrupts between instructions. |
| `lidt` (0x55) | Privileged; `lidt m` reads the memory operand directly as the IDT base into `idtr`. A register operand raises #UD. |
| `in` (0x56) | `in eax, port` reads a 32-bit device register into `eax`; the port is an immediate value or `edx` and is masked to 8 bits. Unknown ports return 0. Privileged. |
| `out` (0x57) | `out port, eax` writes `eax` to a 32-bit device register; port selection is as for `in`. Unknown ports are ignored. Privileged. |
| `nop` (0x00) | No operation other than advancing `eip` by one instruction length. |

### Calling convention

Arguments are pushed from right to left, the caller removes them, the result
is in `eax`, and the callee preserves `ebx` and `ebp`. The verified example
`examples/03-function-call.asm` demonstrates a stack argument and `exit(42)`.

<a id="sec-sysc"></a>

## 7. SysC reference

SysC is the learning language of the current stage 1. The compiler generates
commented assembler; generated assembler instructions can be traced to their
source line through a `; sysc <line>` comment. Lines from `asm` blocks are
copied unchanged and do not have this mapping.

### Types and declarations

| Type | Meaning |
|---|---|
| `int` | 32 bits with sign. |
| `char` | 8 bits; internally it occupies a 4-byte slot. |
| `u32` | Strictly unsigned, 32 bits. |
| `void` | Return type only. |
| `char*`, `int*`, `u32*`, `struct Name*` | 32-bit pointers. |
| `int a[n]`, `char a[n]`, `u32 a[n]` | One-dimensional arrays. |
| `struct Name` | Named struct with scalar or pointer fields. |

Global and local variables, functions, parameters, and returns are supported.
`float`, nested struct fields, array fields, and struct methods are not
supported. Whole struct values cannot be assigned, initialized, returned, or
passed as parameters; pointers and arrays of structs are supported. Local
variables are not zero-initialized. Global initializers must be constants;
`&global`, `&array`, and array initializers are not allowed.

### Control flow and operators

Supported are `if`/`else`, `while`, `for` (including a declaration in the
initializer), `return`, blocks, function and expression calls, and assignment.
Operator precedence from low to high is:

| Level | Operators |
|---|---|
| Assignment | `=` (right associative) |
| Logic | `||`, `&&` (short-circuit evaluation) |
| Bitwise | `|`, `^`, `&` |
| Comparison | `==`, `!=`, `<`, `>`, `<=`, `>=` |
| Additive | `+`, `-` |
| Multiplicative | `*`, `/`, `%` |
| Unary | `!`, `-`, `~`, `*`, `&` |
| Index/access | `[expr]`, `.field`, function call |

Pointer comparisons `<`, `<=`, `>`, `>=` are unsigned. For `int` and `char`,
division and remainder are signed; for `u32`, they are unsigned. Division by
zero raises #DE. `u32` does not mix with `int` or `char` in arithmetic or
comparisons. An integer literal next to a `u32` operand is treated as `u32`
there; direct literals remain valid for assignment, arguments, and returns.
`u32` indices and pointer offsets are not supported. Literals are decimal;
hexadecimal numbers are intended only inside `asm` blocks.

### Pointers, arrays, and strings

Pointers are 32-bit addresses. `p + n` and `p - n` scale by the element size;
`p - q` returns the difference in elements. An array name refers to its first
element. Constant index bounds are checked; non-constant indices are not
checked at runtime. String literals are NUL-terminated `char*` values in the
data segment. There are no escape sequences and no source comments in SysC.

Struct fields are accessed with `.`, or with `(*p).field` for a pointer. Fields
have natural alignment, and the complete struct includes tail padding. Global
structs and struct arrays are zero-filled; local structs are not. Nested
structs, array fields, struct methods, and `->` are not part of this stage.
Struct array byte sizes must fit the generator's signed 32-bit storage
calculation.

### Functions and kernel attributes

A user application needs `int main()` without parameters. The generator
creates `_start`, calls `main`, and then performs `exit` with the return
value. Arguments are passed from right to left, the caller removes them, the
result returns in `eax`, and `ebx` and `ebp` remain preserved.

Kernel modules provide `__kernel` for ring-0 functions and `__interrupt(n)`
for IDT handlers. Handlers must return `void`, have no parameters, and use a
vector from 0 to 255; each vector may be used only once. Kernel modules are
generated without `_start`. Details are in
[`sysc-codegen.md`](../sysc-codegen.md) and [`upcalls.md`](../upcalls.md).

In the Swing editor, select an editable trap-handler document and use
**Install module**. SysC handlers use `__interrupt(n)`. Assembler handlers
use a `.text` label `interrupt_<vector>:` (for example `interrupt_32:`;
decimal and `0x` hexadecimal vectors are accepted); the new-document stub
contains `interrupt_14:`. Vector `0x80` is installed
with DPL 3 so ring-3 `int 0x80` works; all other vectors use DPL 0.
**Reset** clears the installed guest gates, restores the Java handlers, and
unloads the module.

The same rules apply to every OS module type: the loader assigns each
installation its own page range between `0xE0000000` and `0xEFFFFFFF`. The
assembler records absolute 32-bit address references; relative branches with
address-valued targets and numeric constants remain unchanged when the image
moves. Numeric or otherwise unsafe branch targets, duplicate or overlapping
relocations, and `equ` address expressions that cannot be relocated linearly
are rejected before installation. Modules belonging to different components
can therefore be active at the same time. During replacement, the new module
is fully loaded and activated first; only then is the previous module of that
component unmapped and its frames made reusable. If installation fails, the
previous module remains active. Unloading is refused when a live or saved
`eip` points to a frame being released, including through a direct-kernel-map
alias, or when mappings, their permissions, or process links have changed.
Breakpoints are raw virtual addresses and are not migrated automatically.
Central **Reset** still restores the last session baseline, including its
modules. Frames that cannot be assigned an owner in legacy snapshots remain
reserved for safety.

### `asm` blocks

```c
int table[3072];
int main() {
  table[0] = 11;
  table[1024] = 22;
  table[2048] = 33;
  if (table[0] == 11) {
    asm {
      mov eax, 79
      mov [0xF0001000], eax
    }
  } else {
    asm {
      mov eax, 88
      mov [0xF0001000], eax
    }
  }
  return 0;
}
```

This is the verified example `examples/10-replacement-user.sysc`. The `asm`
lines are passed unchanged to the assembler. Global variables are accessible
by name; local variables are not. The block also permits syscalls, device
accesses, and MMIO.

<a id="sec-examples"></a>

## 8. Examples

The examples cover Hello World, loops, function calls, page faults, working
set, TLB, timer, context switch, round robin, replacement, page-fault handler,
structs/`u32`, and a ring-3 access conflict. The complete bilingual table with files,
configuration, and expected end states is in
[`examples/README.md`](../../examples/README.md).

<a id="sec-limitations"></a>

## 9. Limitations of this development stage

- The stack is a fixed read-only view without address navigation. Hexdump and
  disassembly offer virtual and physical address navigation; manual page-table
  bit edits are available in the memory lab.
- Page-fault statistics describe the Java handler; a guest `__interrupt(14)`
  handler bypasses these counters.
- Applying a different frame count starts a fresh machine and removes
  installed guest modules and custom timer settings. Central Reset instead
  restores the last session baseline, including its modules.

<a id="sec-export"></a>

## 10. Exporting this manual

Standalone HTML documents with embedded images are available in addition to
this Markdown version:

- German: [user-manual.html](user-manual.html)
- English: [user-manual-en.html](user-manual-en.html)

The HTML files can be opened in a browser, printed, and exported as PDF through
the print dialog. To regenerate the HTML files from the Markdown sources:

```sh
python3 docs/user-manual/export-user-manual.py
```
