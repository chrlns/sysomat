# Teneon T386-SX Instruction Set Architecture (ISA)

Status: draft, binding for tasks T1.3/T1.4 and following (AGENTS.md).
Deviations from the 80386 are marked as *deviation* and are binding for
this project.

This document describes the Teneon T386-SX profile: a simplified, 80386-oriented
instruction set with fixed-length instructions, no segmenting, no GDT and
no `esi`/`edi`. Names, bit positions and vector numbers follow the 80386
wherever possible; every deviation is listed here (AGENTS.md section 4).

The processor family is **Teneon**. Model numbers follow historical
counterparts; `-SX` denotes a reduced/simplified variant and `-DX` a
full/realistic variant. Teneon T386-SX is a teaching machine, not an original
Intel product.

## 1. Instruction format

Every instruction has a fixed length of **16 bytes** and instructions are
**16-byte aligned** (*deviation*: the 80386 uses variable length). Fixed
length keeps instructions from crossing page boundaries and makes fetch,
breakpoints and disassembly trivial.

```
Byte 0      opcode
Byte 1      bits 0-3: reg field (register code)
            bits 4-7: addressing mode
Byte 2      bits 0-3: base register code
            bits 4-7: index register code
Byte 3      control bits (see 1.1)
Bytes 4-7   disp32 (signed, little endian)
Bytes 8-11  imm32 (little endian)
Bytes 12-15 reserved, ignored (must be zero)
```

All multi-byte fields are little endian.

### 1.1 Control bits (byte 3)

| Bits | Meaning |
|---|---|
| 0-1 | scale code for mode `INDEX`: 0=1, 1=2, 2=4 (3 is invalid, causes #UD) |
| 2-3 | operand width for `movzx`/`movsx`: 0=8 bit, 1=16 bit (2, 3 invalid) |
| 4 | `IMM`: the source operand is the imm32 field; the destination is chosen by `DIR` and mode as usual |
| 5 | `DIR`: arithmetic/logic direction: 0 = `rm OP= reg`, 1 = `reg OP= rm` |
| 6 | count source for shifts: 0 = imm8 (low byte of imm32), 1 = `cl` |
| 7 | reserved, must be zero |

### 1.2 Addressing modes (byte 1, bits 4-7)

| Code | Mode | Operand |
|---|---|---|
| 0 | `REG` | register operand (see 1.4) |
| 1 | `ABS` | `[disp32]` |
| 2 | `BASE` | `[base]` |
| 3 | `BASE_DISP` | `[base+disp32]` |
| 4 | `INDEX` | `[base+index*scale+disp32]` |
| 5-7 | unused, cause #UD | - |

### 1.3 Register codes (byte 1 reg field, byte 2 base/index fields)

| Code | Register | Notes |
|---|---|---|
| 0 | `eax` | |
| 1 | `ebx` | |
| 2 | `ecx` | |
| 3 | `edx` | |
| 4 | `ebp` | |
| 5 | `esp` | |
| 6, 7 | reserved | invalid, cause #UD |
| 8 | `al` | low byte of `eax`, 8-bit operands only |
| 9 | `bl` | low byte of `ebx`, 8-bit operands only |
| 10 | `cl` | low byte of `ecx`, 8-bit operands only |
| 11 | `dl` | low byte of `edx`, 8-bit operands only |
| 12 | `cr0` | control register; privileged, see section 7.4 |
| 13 | `cr2` | control register; privileged, see section 7.4 |
| 14 | `cr3` | control register; privileged, see section 7.4 |
| 15 | `ksp` | control register; privileged, see section 7.4 |

There are no 16-bit register codes; 16-bit `movzx`/`movsx` sources are
memory operands only. Invalid register codes cause #UD. Codes 12-15 name
control registers and are reachable through `mov` (task T3.1): reading
or writing them from ring 3 raises #GP with error code 0. They can never
serve as an address base or index; doing so raises #UD.

### 1.4 Operand rules

- Operand width is 32 bit. 8-bit operands exist only as `movzx`/`movsx`
  sources and as the destination of `mov [mem], al|bl|cl|dl` stores.
- Mode `REG` (0):
  - single-operand instructions (`inc`, `dec`, `neg`, `not`, `push`,
    `pop`, `div`, `idiv`, shifts with register count, ...) name their
    operand through the **reg field**;
  - two-operand instructions with an rm operand (`mov rm, r`,
    `mov r, rm`, `xchg`, the arithmetic/logic family) name the rm-side
    register through the **base field**, the other operand through the
    **reg field**.
- The `IMM` control bit makes the imm32 field the source operand; the
  destination is then the reg field (`DIR=1`) or the rm operand
  (`DIR=0`).
- `lea` requires a memory mode (1-4).
- Jump targets: mode `REG`/memory modes give an indirect target (the
  operand value is the new `eip`); a jump with the `IMM` bit set is a
  PC-relative jump: `eip = next instruction address + imm32`.
- `xchg` with a memory operand is atomic within one instruction step. Its
  read and write events carry the same logical timestamp; interrupts are
  accepted only between instructions. This is the T386-SX foundation for
  test-and-set and spinlocks.

T386-SX deliberately has no `cmpxchg`. The 80386 also lacks it; the 80486
introduced it. Compare-and-swap in the synchronization example is a SysC
emulation guarded by an `xchg` spinlock and is atomic only between participants
that honor that guard.

## 2. Flags (eflags)

Only the flags of AGENTS.md section 4.1 have defined semantics: CF (bit 0),
ZF (6), SF (7), IF (9), OF (11). AF and PF do not exist in Teneon T386-SX
(*deviation*: the 80386 has them). The raw 32-bit `eflags` value is stored.
In contrast to the 80386, bit 1 is not forced to 1 and reserved bits are not
masked to 0; `iret` can restore arbitrary bits. All other bits have no flag
semantics (*deviation*).

| Instruction | CF | OF | SF | ZF |
|---|---|---|---|---|
| add/sub/cmp | unsigned overflow | signed overflow | result sign | result zero |
| inc/dec | unchanged | signed overflow | result sign | result zero |
| neg | `x != 0` | `x == 0x80000000` | result sign | result zero |
| imul | signed 32-bit overflow | same as CF | result sign | result zero |
| and/or/xor/test | 0 | 0 | result sign | result zero |
| shl/shr/sar | last bit shifted out (count > 0) | see 2.1 | result sign | result zero |
| mov and friends, push/pop, jmp/call/ret | unchanged | unchanged | unchanged | unchanged |

`imul` sets CF and OF to 1 when the signed product does not fit in 32 bits,
and to 0 otherwise. SF/ZF describe the result (*T386-SX definition*; the 80386
leaves them undefined).

`div`/`idiv` and `cdq` leave all flags unchanged (*T386-SX definition*; the
80386 leaves flags undefined).

### 2.1 Shift overflow definition (Teneon T386-SX)

For a shift count `n` (masked to 5 bits, `n = count & 31`):

- `n == 0`: SF/ZF update from the unchanged value, CF/OF unchanged
  (*T386-SX definition*; the 80386 leaves all flags unchanged).
- `n > 0`: CF = last bit shifted out.
- `n == 1`:
  - `shl`: OF = MSB(result) XOR CF
  - `shr`: OF = MSB(source) XOR MSB(result)
  - `sar`: OF = 0
- `n > 1`: OF = 0 (*T386-SX definition*; the 80386 leaves OF undefined).

## 2.2 Exceptions and vectors

| Vector | Exception | Cause |
|---|---|---|
| 0 | #DE | divide by zero or quotient overflow in `div`/`idiv` |
| 6 | #UD | invalid opcode, invalid register code, invalid addressing mode, invalid operand combination |
| 8 | #DF | failed exception delivery or T386-SX paging-infrastructure failure (unreadable page tables or a present mapping to a missing target) |
| 13 | #GP | privileged instruction in ring 3, invalid gate access, direct illegal physical access with PG=0, or illegal MMIO width/alignment |
| 14 | #PF | readable page-table entry with P=0 or a page-protection violation |

Exceptions are precise: the faulting instruction leaves no partial
changes, `eip` points at it, and after delivery it is repeated (AGENTS.md
section 4.3). Delivery through the IDT is described in section 5; a
fault without any handler cascades to #DF and, when that fails too,
leaves the machine in the `CRASHED` state.

## 3. Opcode table

The authoritative opcode numbers are the constants in
`pub.source.sysomat.machine.cpu.OpCodes`. "T1.3" means implemented by
task T1.3, "T1.4" by task T1.4, and so on.

### 3.1 Transfer and stack

| Opcode | Mnemonic | Operands | Task |
|---|---|---|---|
| 0x00 | `nop` | - | T1.4 |
| 0x01 | `mov` | `rm, r`; with IMM bit: `rm, imm32` | T1.3 |
| 0x02 | `mov` | `r, rm` | T1.3 |
| 0x04 | `movzx` | `r, rm8` or `r, rm16` (width bits) | T1.3 |
| 0x05 | `movsx` | `r, rm8` or `r, rm16` (width bits) | T1.3 |
| 0x06 | `lea` | `r, m` (memory mode required) | T1.3 |
| 0x07 | `xchg` | `r, rm`; memory form is atomic within one instruction | T1.3 |
| 0x08 | `push` | `rm` | T1.4 |
| 0x09 | `pop` | `rm` | T1.4 |

### 3.2 Arithmetic and logic

| Opcode | Mnemonic | Operands | Task |
|---|---|---|---|
| 0x10 | `add` | `rm, r` / `reg, rm` / `rm, imm` / `reg, imm` (DIR, IMM) | T1.3 |
| 0x11 | `sub` | as `add` | T1.3 |
| 0x12 | `cmp` | as `add`, no write-back; DIR selects the operand order | T1.3 |
| 0x13 | `and` | as `add` | T1.3 |
| 0x14 | `or` | as `add` | T1.3 |
| 0x15 | `xor` | as `add` | T1.3 |
| 0x16 | `test` | as `add`, no write-back, DIR ignored | T1.3 |
| 0x17 | `inc` | `rm` | T1.3 |
| 0x18 | `dec` | `rm` | T1.3 |
| 0x19 | `neg` | `rm` | T1.3 |
| 0x1A | `not` | `rm` | T1.3 |
| 0x1B | `imul` | `r, rm` (signed, two operands) | T1.3 |
| 0x1C | `div` | `rm` (unsigned, `edx:eax`) | T1.3 |
| 0x1D | `idiv` | `rm` (signed, `edx:eax`) | T1.3 |
| 0x1E | `cdq` | - | T1.3 |
| 0x20 | `shl` | `rm, count` (count: imm8 or `cl`) | T1.3 |
| 0x21 | `shr` | `rm, count` | T1.3 |
| 0x22 | `sar` | `rm, count` | T1.3 |

### 3.3 Jumps and calls

Jump operand rules per section 1.4. Condition codes use the Teneon T386-SX flags.

| Opcode | Mnemonic | Condition | Task |
|---|---|---|---|
| 0x30 | `jmp` | always | T1.4 |
| 0x31 | `je` / `jz` | ZF = 1 | T1.4 |
| 0x32 | `jne` / `jnz` | ZF = 0 | T1.4 |
| 0x33 | `jl` | SF != OF (signed less) | T1.4 |
| 0x34 | `jg` | ZF = 0 and SF == OF (signed greater) | T1.4 |
| 0x35 | `jle` | ZF = 1 or SF != OF (signed less or equal) | T1.4 |
| 0x36 | `jge` | SF == OF (signed greater or equal) | T1.4 |
| 0x37 | `ja` | CF = 0 and ZF = 0 (unsigned above) | T1.4 |
| 0x38 | `jae` / `jnb` | CF = 0 (unsigned above or equal) | T1.4 |
| 0x39 | `jb` / `jc` | CF = 1 (unsigned below) | T1.4 |
| 0x3A | `jbe` | CF = 1 or ZF = 1 (unsigned below or equal) | T1.4 |
| 0x40 | `call` | pushes return address, jumps | T1.4 |
| 0x41 | `ret` | pops return address into `eip` | T1.4 |

### 3.4 System

| Opcode | Mnemonic | Notes | Task |
|---|---|---|---|
| 0x50 | `int n` | `n` = low byte of imm32; allowed from ring 3 if the gate has DPL 3 | T2.1 |
| 0x51 | `iret` | privileged | T2.1 |
| 0x52 | `hlt` | privileged; IF=1 waits for next interrupt, IF=0 stops | T1.4 |
| 0x53 | `cli` | privileged, IF = 0 | T1.4 |
| 0x54 | `sti` | privileged, IF = 1 | T1.4 |
| 0x55 | `lidt` | privileged, loads `idtr` from memory operand | T2.1 |
| 0x56 | `in` | `in eax, port`; port = imm8 or `edx`; privileged | T2.2 |
| 0x57 | `out` | `out port, eax`; port = imm8 or `edx`; privileged | T2.2 |

## 4. Events

Instructions report state-relevant steps as events with old and new
values (AGENTS.md section 6). The CPU emits:

- `RegisterWriteEvent` when a register changes (writes of the same value
  emit no event),
- `MemoryReadEvent` / `MemoryWriteEvent` for every data memory operand
  (instruction fetch does not emit events),
- `StateChangeEvent` when the CPU execution state changes (`hlt`).

Within one instruction the events appear in execution order: operand
reads first, then flag updates, then result write-back, and last the
`eip` advance. Exception and interrupt delivery (section 5) emits the
events of the frame pushes and the register updates; IDT reads do not
emit events, they are control transfers like instruction fetch. The
CPL change of a ring switch or `iret` is silent, there is no CPL
register event.

Golden tests compare the event sequence as text plus the final machine
state.

## 5. Interrupts, exceptions and the IDT

### 5.1 The IDT

The IDT holds 256 entries of 8 bytes each: handler address (4 bytes) and
flags (4 bytes). Flags bit 0 is the present bit, bits 1-2 are the DPL,
the remaining bits are unused. (Deviation from the 80386: no selector
and no gate types.) `lidt` (privileged) loads the table base from its
memory operand: the operand cell holds the base directly, Teneon T386-SX has no
6-byte pseudo-descriptor.

### 5.2 Trap frames

On delivery the machine builds a trap frame on the stack. From low to
high addresses:

```
ring switch:  [errorCode], eip, cs, eflags, savedEsp, savedSs
same level:   [errorCode], eip, cs, eflags
```

`cs`/`ss` are pseudo-selectors (kernel 0x08/0x10, user 0x1B/0x23);
Teneon T386-SX has no cs/ss registers, so the saved values are constants and
`iret` discards `savedSs`. The layout follows the 80386 (Programmer's
Reference Manual, figure 9-5): the error code is pushed last, so it sits
below `eip` and the frame base points at it. Like the 80386, `iret` does
not know about the error code; a handler for an error-code vector
discards it with `add esp, 4` before `iret` (section 5.4). The frame
base is the `esp` after the pushes.

On a ring switch (CPL 3 to 0) the machine first reloads `esp` with
`ksp` (the TSS replacement of AGENTS.md section 4.1) and switches to
CPL 0 — the ring switch precedes the pushes, like the 80386, so the
kernel stack may live in kernel-only pages — then pushes the frame onto
the kernel stack; `ksp` itself is unchanged. IF is cleared on entry,
the entry eflags live in the frame.

### 5.3 Delivery

1. A present IDT entry runs the guest handler: the frame is built and
   `eip` is set to the handler address.
2. Otherwise a registered Java handler runs on the frame; after it
   returns, the machine restores `eip`, `eflags`, the CPL from the
   frame's code selector and the stack pointer from the (possibly
   edited) frame, exactly like an implicit `iret`: on a ring switch the
   saved user stack pointer, on a same-ring delivery the `esp` behind
   the whole frame including the error code.
3. Otherwise the delivery fails: the exception cascades to #DF (vector
   8, error code 0); when #DF fails too, the machine enters the
   `CRASHED` state and no longer executes.

`int n` checks its gate first: from ring 3 the gate DPL must be 3, and
a vector without any gate raises #GP with error code `n*8+2`. The gate
is the IDT entry when present, otherwise the Java registration.
External interrupts are delivered between instructions, only when IF=1,
and the lowest vector goes first when several are pending (a didactic
simplification — deviation from the 80386 priority/PIC scheme). After `sti`,
maskable interrupts are inhibited until after the next instruction (the
80386 interrupt shadow): that instruction executes first, unless it is
`cli`, which clears IF and prevents delivery. Exceptions and software
interrupts are not masked by the shadow; a following `sti` starts a new
shadow. A pending interrupt also wakes a waiting CPU.

### 5.4 iret

`iret` (privileged) restores `eip`, `eflags` and the CPL from the code
selector at `[esp..]`; an invalid selector raises #GP with error code
0. When the new CPL is 3, `esp` comes from `savedEsp`. Returning from
a guest #DF handler enters `CRASHED` after the restore.

Like the 80386, `iret` does not know about an error code: a guest
handler for vectors 8, 13 and 14 executes `add esp, 4` before `iret`,
so that `esp` points at the saved `eip` (on handler entry it points at
the error code). The SysC compiler emits the `add esp, 4` automatically
for `__interrupt(8)`, `__interrupt(13)` and `__interrupt(14)`
functions; handwritten assembler handlers follow the same convention.

### 5.5 Deviations from the 80386

- IDT entries are 8 bytes (address + flags), not gate descriptors;
  `lidt` loads the base directly from memory.
- No cs/ss registers: pseudo-selectors are constants and a ring switch
  reloads `ksp` instead of a TSS.
- #DF carries error code 0.

## 6. Devices, ports and MMIO

### 6.1 Device model

Devices (timer, console, swap) own 32-bit registers that are reachable
through I/O ports and through memory-mapped addresses with identical
effect (AGENTS.md section 4.5). Register `i` of a device with port base
`P` and MMIO base `M` sits at port `P + i` and at address `M + 4*i`.

The `DeviceBus` serves device registers from the MMIO ranges and
everything else from RAM. Device accesses are 32-bit and aligned: byte
accesses and unaligned word accesses inside a device range raise the
distinct `MmioAccessException` at the bus level. The CPU delivers these
rule violations as #GP (vector 13, error code 0), so no Java runtime
exception escapes `step()`. Device ranges take precedence over RAM: if a
device is registered later at an address that previously had no backing
resource, the same access becomes valid; its width/alignment rules still
apply. Because MMIO works through ordinary loads and stores, ring-3 code
can reach the console and keyboard without `in`/`out`.

### 6.2 in / out

`in eax, port` and `out port, eax` are privileged; ring 3 raises #GP
with error code 0. The port is the imm32 field when the IMM bit is set,
otherwise `edx`; ports are 8-bit (`port & 0xFF`). Reads of unknown ports
return zero, writes to unknown ports are ignored. `in` writes eax and so
emits a register event; `out` emits no device event, the effect is
visible in the device state.

### 6.3 Timer

| Register | Port | MMIO | Effect |
|---|---|---|---|
| Reload | 0x40 | 0xF0000000 | instruction ticks per interrupt; writing also loads the counter |
| Control | 0x41 | 0xF0000004 | bit 0 enables the timer |
| Remaining | 0x42 | 0xF0000008 | read-only remaining counter |

The timer ticks once per executed instruction step and once per idle
cycle; interrupt delivery itself adds no extra tick. When the counter reaches zero the device fires vector
32 and reloads the counter, so interrupts arrive every `reload` ticks;
a reload of zero fires on every tick. The queryable next due time is
the remaining counter (or -1 while disabled). A negative reload value
from a port write is ignored.

### 6.4 Console

| Register | Port | MMIO | Effect |
|---|---|---|---|
| Data | 0x60 | 0xF0001000 | write: append the low byte to the output buffer; read: 0 |
| Status | 0x61 | 0xF0001004 | read: ready (1); write: ignored |

The output buffer is observable (tests and the UI read it); there is no
rendering and no flow control in the simulation. Input belongs to the
separate keyboard device, so reading the console data register returns
zero. Since the console sits behind MMIO, ring-3 code writes it with
ordinary stores; `out` stays privileged.

### 6.5 Keyboard

| Register | Port | MMIO | Effect |
|---|---|---|---|
| Data | 0x64 | 0xF0003000 | read-only current event's character; zero when empty |
| Status | 0x65 | 0xF0003004 | read-only: bit 0 input available, bit 1 IRQ outstanding |
| Control | 0x66 | 0xF0003008 | bit 0 enables keyboard interrupt 33 |
| Key code | 0x67 | 0xF000300C | read-only current event's numeric key code |
| Timestamp low | 0x68 | 0xF0003010 | read-only low 32 bits of the logical input timestamp |
| Timestamp high | 0x69 | 0xF0003014 | read-only high 32 bits of the logical input timestamp |
| Acknowledge | 0x6A | 0xF0003018 | write removes the current event; read returns zero |

External input enters a bounded FIFO (256 entries) with an explicit logical
timestamp, never a wall-clock reading. Events remain visible until
acknowledged; reads are non-destructive. When the FIFO is full, the oldest
event is dropped and an overflow counter increases (matching the console
device overflow policy). When interrupts are enabled, each event causes
one vector-33 request, and acknowledgement rearms the next event. The
keyboard page is user-accessible for polling and acknowledgement. Polling
needs no handler; guests must install an IDT handler for vector 33 before
enabling interrupts. A fresh load clears pending input and disables
interrupts; snapshots preserve the complete queue, timestamps and interrupt
state.

### 6.6 Swap

The swap device stores the pages that do not fit into the frame pool.
It has a configurable number of slots of 4 KiB each.

| Register | Port | MMIO | Effect |
|---|---|---|---|
| Slot | 0x70 | 0xF0002000 | the slot the command acts on |
| Frame | 0x71 | 0xF0002004 | the physical frame, page aligned |
| Command | 0x72 | 0xF0002008 | write 1: load slot into frame; write 2: store frame into slot |
| Status | 0x73 | 0xF000200C | read: result of the last command |

Commands act synchronously with the register write: when the write
completes, the page has moved. The status is 0 (ok), 1 (invalid slot),
2 (invalid frame: not page aligned or outside the RAM) or 3 (invalid
command). Reading the command register returns the status as well.

The Java page-fault handler (task T3.3) uses the device to load
swapped pages in and to store dirty victims out; the machine repeats
the faulting instruction afterwards, which then translates.

## 7. Paging (MMU)

### 7.1 Enabling paging

`cr0` bit 31 (PG) enables two-level paging (AGENTS.md section 4.4).
With PG clear, virtual equals physical and no page protection applies.
With PG set, every access goes through the MMU: `cr3` holds the physical
base of the page directory, 1024 entries of 4 bytes, each pointing at a
page table with 1024 entries of 4 bytes; pages are 4 KiB. Low CR3 bits
are masked consistently with the normalized-CR3 invariant (issue #12);
an unreadable resulting directory or table pointer is an infrastructure
failure, not a new reserved-bit rule.

Entry bits: P (0), R/W (1), U/S (2), A (5), D (6), frame address
(31-12). A successful page walk sets A in both the directory entry and
the leaf entry, as on the 80386; a write sets D only in the leaf entry.
A swapped-out page has P=0, bit 9 set and the swap slot in
bits 31-12; the MMU treats it as not present. The swap device
(section 6.6, task T3.3) moves the content between slot and frame.

Simplifications compared to the 80386 (*deviation*): the leaf entry
alone decides U/S and R/W, directory entries only need P; there is no
PWT/PCD caching control.

### 7.2 Protection and the A/D bits

Ring 3 may access a page only when its leaf entry has U/S set; writing
additionally requires R/W. Ring 0 ignores R/W, like the 80386. A
successful page walk caused by an access, instruction fetch included,
sets A in both levels; a write sets D in the leaf entry. Clearing A bits requires
flushing the TLB; a write of `cr3` flushes it and is the only
invalidation mechanism, there is no `invlpg` (the 80486 introduced it).

### 7.2.1 The TLB

The TLB is fully associative with a configurable number of entries
(default 16) and FIFO replacement. A hit answers the protection check
and the translation without a page walk; the cached leaf entry is the
page table entry as loaded by the walk, so protection is checked from
the cache. Non-present entries are never cached.

The walk that fills an entry sets A in both levels. The TLB caches the
leaf entry, whose cached A bit is therefore always set: software that
clears an A bit in memory keeps seeing the stale entry until the TLB is
flushed. A write that hits an entry whose cached D bit is clear sets D
in the page table (write-back to the cached leaf address) and in the
entry, like the 80386.

Invalidation follows the 80386: any write of `cr3` flushes the TLB,
the same value included, and the lookups additionally drop the entries
when they see a `cr3` the entries were not loaded for. Guest code has
no other invalidation path, no `invlpg`; writing `cr3` (a self-write
suffices) is how a guest page-fault handler drops stale entries after
it evicts a page (AGENTS.md section 3.3). The Java kernel runs outside
the simulated instruction stream and may drop entries explicitly after
it changes a mapping (the equivalent of a real operating system
reloading `cr3`).

The Swing memory laboratory (task T8.1) shows each process's complete
page directory and the leaf tables of its non-zero directory entries.
Its checkboxes edit P, R/W, U/S, A, D and the swapped bit directly in
the physical entry. An edit does **not** implicitly flush the TLB; the
separate "Flush TLB" button calls `Tlb.flush()` as an external protocol
event. This distinction is intentional: after software clears P or A,
a cached translation can remain effective until the explicit flush,
and the next access after the flush performs a new page walk.

Task T8.2 provides FIFO-only Java eviction and per-address-space fault
statistics. LRU and Clock are guest SysC `page_victim` exercises, not Java
strategy choices. Task T8.3 adds live working-set and Java-handler fault-rate
statistics. Their exact semantics are specified in
[`replacement.md`](replacement.md).

For teaching, lookup failures can be injected: at chosen lookup
ordinals or with a seeded probability, a lookup reports a miss even
when a matching entry exists. The page walk still answers, so the
machine stays correct and the miss path becomes observable; the
injection is deterministic for a fixed seed. TLB hits, misses, flushes
and evictions are reported to `TlbListener`s on a separate channel;
they are not part of the deterministic CPU event stream.

Device MMIO ranges are mapped like RAM: the entry's frame field holds
the device address, so U/S and R/W protect devices uniformly. The
console page is mapped user-accessible (ring-3 output through ordinary
stores), the timer and swap pages are kernel-only.

### 7.3 Page faults

A readable page-table entry with P=0 or a protected access raises #PF
(vector 14) with the error code of AGENTS.md section 4.3: bit 0
protection violation (else not present), bit 1 write access, bit 2 from
ring 3. The machine writes the faulting virtual address to `cr2` before
delivery. Faults are precise, including a fault on the instruction fetch
itself: `eip` still points at the faulting instruction and the handler
may skip it by editing the frame.

The T386-SX distinguishes physical-bus failures by cause. Direct
out-of-RAM accesses with PG=0 and invalid MMIO width or alignment raise
#GP with error code 0. With paging enabled, an unreadable PDE/PTE, an
unreadable CR3/table pointer, or a present mapping whose target does not
exist raises #DF with error code 0 as a documented T386-SX
paging-infrastructure failure; this is not a general 80386 out-of-RAM
rule. #DF does not write `cr2` and does not invoke the ordinary #PF
handler. If delivery of any exception fails, the existing #DF cascade
applies and a failed #DF delivery leaves the machine `CRASHED`.
Devices take precedence over the RAM check, so registering a device at a
previously unavailable physical address makes that address valid without
changing the MMIO rule violations to #DF.

A write access faults with the write bit even when the machine's
old-value read for the write event touches the page first: the read is
part of the write access.

Accesses that cross a page boundary (word operands at the end of a
page) are translated byte by byte and all physical targets are checked
before the first byte is read or written, so a translation or physical
bus fault leaves no partial effect. Fixed-length instructions never cross
a page boundary themselves.

Kernel-mediated accesses use the same page-aware rule. The Java
`write` syscall preflights its complete buffer before console output; a
page fault found there is delivered as a synthetic #PF with `eip` at the
`int 0x80`, and the syscall is retried after the handler serves the page.
If no handler can serve it, the syscall keeps its invalid-address result
(exit `0xFF`, vector 14). Upcall setup preflights the complete argument
and sentinel range before stack writes. Missing setup pages are served
directly by the Java page-fault handler without guest IDT dispatch, with
a bounded retry; physical backing failures remain #DF.

### 7.4 Control registers

`cr0` (PG), `cr2` (fault address), `cr3` (page directory base) and
`ksp` are readable and writable through `mov` with the register codes
12-15 (section 1.3). All accesses are privileged: ring 3 raises #GP
with error code 0. A write of `cr3` takes effect for the next access
and flushes the TLB; a write of `cr0.PG` takes effect immediately, so
the code after it must already be mapped.

### 7.5 Deviations from the 80386

- The leaf entry alone decides U/S and R/W; directory entries only need P.
- The IDT is read at the current privilege level: the DPL pre-check of
  `int n` and the delivery both read the gate before any ring switch.
  The kernel must map the IDT page user-accessible when ring-3 code
  delivers through it (the 80386 fetches gates as part of the
  privileged delivery).
- #PF error codes and `cr2` follow the 80386; the trap frame layout
  follows section 5.2.

## 8. Logical time

The logical clock counts executed instructions and idle cycles, never
wall-clock time (AGENTS.md section 4.7). With the same start state,
configuration and external input the event sequence is identical.