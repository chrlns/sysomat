# Findings from the 80386 cross-check

While preparing this manual, the T386-SX specification (`AGENTS.md` section 4,
`docs/ISA.md`) and the implementation (`sysomat-core`) were cross-checked
against the original Intel 80386 Programmer's Reference Manual (1986, in
`../references/`). The deliberate simplifications are collected in
Appendix D of the manual. The following points were found to be
**undocumented** differences; they are filed as GitHub issues (the full
texts remain below for reference):

1. `sti` interrupt shadow — [#64](https://github.com/chrlns/sysomat/issues/64)
2. `ISA.md` section 2 flag table gaps — [#65](https://github.com/chrlns/sysomat/issues/65)
3. PDE accessed bit never set — [#66](https://github.com/chrlns/sysomat/issues/66)

## 1. `sti` does not delay interrupt recognition by one instruction (80386 interrupt shadow) — issue #64

**Finding.** On the Intel 80386, after `sti` (and after `mov ss, ...` /
`pop ss`) maskable interrupts are inhibited until after the *next*
instruction ("interrupt shadow"; 80386 PRM 1986, p. 400: STI enables
interrupts "at the end of the next instruction"; section 9.2.4). The
T386-SX delivers a pending interrupt immediately after `sti`, before the
next instruction executes: in `T386SxCpu.step()` the check
`if (registers.getFlag(Registers.FLAG_IF) && !pendingInterrupts.isEmpty()) deliverWithCascade(...)`
runs at the top of every step. Neither `AGENTS.md` section 4.3 nor
`docs/ISA.md` mentions this difference.

**Impact.** Guest kernel code that relies on the 80386 shadow
(`sti` + one critical instruction) is interrupted before the critical
instruction on the T386-SX.

**Proposal.** Either implement the 80386 behavior (inhibit maskable
interrupt recognition until after the instruction following `sti`), or
document the difference as a binding deviation in `AGENTS.md` section 4.3
and `docs/ISA.md`. The PRM (chapter 3, Appendix D) already lists it as a
deviation.

**Verification.** 80386 PRM 1986 p. 400 and section 9.2.4;
`sysomat-core/.../cpu/T386SxCpu.java`, `step()` (~lines 140-141) and
`executeCliSti()`. A golden test can pin the chosen behavior (timer enabled,
`cli`, `sti` with a pending vector, then assert whether the instruction
after `sti` or the interrupt runs first).

## 2. `docs/ISA.md` section 2 flag table is incomplete against the implementation and the 80386 — issue #65

**Finding.** The flag table in `docs/ISA.md` section 2 omits `imul`.
The implementation (`T386SxCpu.executeImul`) sets CF=OF=1 on truncation
(like the 80386) and additionally defines SF/ZF from the result (the
80386 leaves SF/ZF/AF/PF undefined after `imul`). Related, the table does
not mark the defined-instead-of-undefined points: shift count 0 updates
SF/ZF from the unchanged value (80386: all flags unchanged), OF=0 for
shift counts > 1 (80386: undefined), `div`/`idiv`/`cdq` leave flags
unchanged (80386: undefined), and the raw 32-bit `eflags` is stored
(80386: bit 1 always reads 1, reserved bits read 0; `iret` can set
arbitrary bits on the T386-SX).

**Proposal.** Extend the `docs/ISA.md` section 2 table with an `imul`
row and mark each "defined where the 80386 is undefined" case as a
T386-SX definition (the PRM Appendix B does this).

**Verification.** `T386SxCpu.executeImul` (calls `setFlags(result, overflow,
overflow)`), `executeShift` (n==0 branch), 80386 PRM 1986 Appendices B/C
(p. 417-420).

## 3. The page-directory A bit is never set (80386 sets A in both levels) — issue #66

**Finding.** The 80386 sets the accessed bit in *both* the page directory
entry and the page table entry before an access (80386 PRM 1986,
section 5.2.4.3). The T386-SX `Mmu.translateAddress` sets A only in the
leaf entry (`leafEntry |= ENTRY_ACCESSED`); the directory entry's A bit
is never touched. `docs/ISA.md` section 7.5 documents the leaf-only
U/S and R/W decision but not the A-bit difference.

**Impact.** Visible in the memory lab (a walked directory entry keeps
A=0) and for guest code that inspects PDEs; harmless for the leaf-only
protection model, but it is an undocumented deviation from the 80386.

**Proposal.** Document the deviation in `docs/ISA.md` section 7 (PRM
Appendix D, item 20, already lists it), or set the PDE A bit in the walk.

**Verification.** `sysomat-core/.../mmu/Mmu.java`, `translateAddress`
(only `leafEntry` gets `ENTRY_ACCESSED`); 80386 PRM 1986 section 5.2.4.3.
