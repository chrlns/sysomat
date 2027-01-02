/*
 * This file is part of Sys-O-Mat.
 *
 * Sys-O-Mat is free software: you can redistribute it and/or modify it
 * under the terms of the European Union Public Licence (EUPL) v1.2.
 * You may obtain a copy of the Licence at
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package pub.source.sysomat.machine.cpu;

import pub.source.sysomat.machine.MemoryBus;
import pub.source.sysomat.machine.MemoryRangeException;
import pub.source.sysomat.machine.devices.Device;
import pub.source.sysomat.machine.devices.DeviceSpace;
import pub.source.sysomat.machine.mmu.Tlb;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The Teneon T386-SX CPU: an 80386-inspired profile with fixed-length
 * instructions and no segmenting (AGENTS.md section 4). This version implements the
 * instruction set of tasks T1.3 and T1.4, the exception, interrupt and
 * IDT machinery of task T2.1 (trap frames, ring switches, Java and guest
 * handlers), the timer with port I/O of task T2.2 and the #PF fault of
 * task T3.1 (the translation itself lives in the MMU bus chain); the TLB
 * and the swap device follow.
 *
 * <p>The CPU is an interpreter, no JIT. It fetches the 16-byte
 * instruction at {@code eip} through the {@link MemoryBus}, decodes it
 * and executes it. Every state change is reported to the registered
 * {@link CpuListener}s with old and new values. Faults are precise:
 * they are raised before partial changes and leave {@code eip} pointing
 * at the faulting instruction; the machine then delivers the exception
 * through the IDT (guest handler, Java handler or double fault).</p>
 */
public class T386SxCpu implements Cpu {

    /** The double-fault vector, delivered when exception delivery fails. */
    private static final int DF_VECTOR = 8;

    /** The highest exception vector; 32-47 are device interrupts. */
    private static final int LAST_EXCEPTION_VECTOR = 31;

    /** The present bit of an IDT entry's flags word. */
    private static final int IDT_PRESENT = 1;

    private final Registers registers;
    private final MemoryBus bus;
    private final DeviceSpace deviceSpace;
    private final List<CpuListener> listeners = new ArrayList<>();
    private final Set<Integer> breakpoints = new HashSet<>();
    private final TreeSet<Integer> pendingInterrupts = new TreeSet<>();
    private final Map<Integer, HandlerRegistration> javaHandlers = new HashMap<>();
    private CpuState state = CpuState.RUNNING;
    private long logicalTime;
    private boolean pendingCrashAfterIret;
    private boolean interruptShadow;
    private Tlb tlb;

    /**
     * Creates a CPU without devices: {@code in}/{@code out} read as zero
     * and write nowhere, and no device clock runs.
     *
     * @param bus the memory bus this CPU fetches and accesses data
     *            through; never {@code null}
     */
    public T386SxCpu(MemoryBus bus) {
        this(bus, new DeviceSpace());
    }

    /**
     * Creates a CPU with the supplied device registry and a new register
     * file.
     *
     * @param bus         the memory bus this CPU fetches and accesses
     *                    data through; never {@code null}
     * @param deviceSpace the device registry whose ports answer
     *                    {@code in}/{@code out} and whose devices tick
     *                    once per executed instruction; never
     *                    {@code null}
     */
    public T386SxCpu(MemoryBus bus, DeviceSpace deviceSpace) {
        this(bus, deviceSpace, new Registers());
    }

    /**
     * Wiring constructor: the machine builds the bus chain around the
     * register file before the CPU exists, for example an
     * {@code MmuBus} that translates through the live {@code cr0},
     * {@code cr3} and CPL.
     *
     * @param bus         the memory bus this CPU fetches and accesses
     *                    data through; never {@code null}
     * @param deviceSpace the device registry; never {@code null}
     * @param registers   the register file the CPU and the bus chain
     *                    share; never {@code null}
     */
    public T386SxCpu(MemoryBus bus, DeviceSpace deviceSpace, Registers registers) {
        if (bus == null) {
            throw new IllegalArgumentException("memory bus must not be null");
        }
        if (deviceSpace == null) {
            throw new IllegalArgumentException("device space must not be null");
        }
        if (registers == null) {
            throw new IllegalArgumentException("registers must not be null");
        }
        this.bus = bus;
        this.deviceSpace = deviceSpace;
        this.registers = registers;
    }

    @Override
    public Registers getRegisters() {
        return registers;
    }

    @Override
    public CpuState getState() {
        return state;
    }

    @Override
    public void pause() {
        if (state == CpuState.RUNNING || state == CpuState.WAITING) {
            setState(CpuState.PAUSED);
        }
    }

    @Override
    public void resume() {
        if (state == CpuState.PAUSED) {
            setState(CpuState.RUNNING);
        }
    }

    @Override
    public void step() {
        if (state == CpuState.CRASHED || state == CpuState.PAUSED) {
            return;
        }
        if (state == CpuState.WAITING) {
            if (pendingInterrupts.isEmpty()) {
                return;
            }
            setState(CpuState.RUNNING);
        }
        // STI inhibits maskable interrupts until the following instruction
        // has executed (80386 PRM, p. 400). Consume the shadow before
        // executing that instruction: a following STI can establish a new
        // shadow, while cli, a fault, int and iret all finish this one.
        boolean inInterruptShadow = interruptShadow;
        interruptShadow = false;
        if (!inInterruptShadow
                && registers.getFlag(Registers.FLAG_IF)
                && !pendingInterrupts.isEmpty()) {
            deliverWithCascade(pendingInterrupts.pollFirst(), -1, registers.getEip());
            logicalTime++;
            return;
        }
        try {
            // The fetch is inside the try: with paging on, fetching from
            // an unmapped or protected code page is a #PF like any other
            // fault, and eip still points at the faulting instruction.
            byte[] bytes = fetch(registers.getEip());
            DecodedInstruction instruction = Decoder.decode(bytes);
            int nextEip = execute(instruction);
            writeRegister(RegisterId.EIP, nextEip);
        } catch (CpuFaultException fault) {
            deliverFault(fault);
        } catch (MemoryRangeException fault) {
            // Direct physical accesses (PG=0) and MMIO rule violations
            // are illegal guest accesses. The MMU and MmuBus classify
            // paging-infrastructure failures as DoubleFaultException
            // before they reach this catch, so they are not misreported
            // as #GP here.
            deliverFault(new GeneralProtectionFault(0,
                    "illegal memory access: " + fault.getMessage()));
        }
        tickDevices();
        logicalTime++;
    }

    /**
     * Delivers a CPU fault, recording the fault address first for #PF.
     * Keeping this in one place ensures that translated bus errors and
     * native CPU faults follow the same precise delivery path.
     *
     * @param fault the fault to deliver
     */
    private void deliverFault(CpuFaultException fault) {
        if (fault instanceof PageFaultException) {
            writeRegister(RegisterId.CR2,
                    ((PageFaultException) fault).getFaultAddress());
        }
        deliverWithCascade(fault.getVector(), fault.getErrorCode(),
                registers.getEip());
    }

    /**
     * Advances every device by one instruction tick and requests the
     * interrupts the devices fire. The timer counts instruction ticks,
     * never wall-clock time (AGENTS.md section 4.7).
     */
    private void tickDevices() {
        for (Device device : deviceSpace.getDevices()) {
            int vector = device.tick();
            if (vector >= 0) {
                requestInterrupt(vector);
            }
        }
    }

    @Override
    public int run(int maxInstructions) {
        if (maxInstructions < 0) {
            throw new IllegalArgumentException(
                    "maxInstructions must not be negative: " + maxInstructions);
        }
        int executed = 0;
        while (executed < maxInstructions) {
            if (state == CpuState.CRASHED || state == CpuState.STOPPED
                    || state == CpuState.PAUSED) {
                break;
            }
            if (state == CpuState.WAITING && pendingInterrupts.isEmpty()) {
                break;
            }
            if (breakpoints.contains(registers.getEip())) {
                break;
            }
            step();
            executed++;
        }
        return executed;
    }

    @Override
    public long getLogicalTime() {
        return logicalTime;
    }

    @Override
    public void idle() {
        // An idle cycle advances the devices too: a waiting CPU must
        // not stall the timer, or a sleeping process (AGENTS.md section
        // 4.6) could never wake.
        tickDevices();
        logicalTime++;
    }

    /**
     * Stops the machine (AGENTS.md section 4.6: all processes
     * terminated). {@link #run(int)} then makes no progress;
     * {@link #step()} still executes a single instruction, because the
     * state-aware control lives in {@code run}.
     */
    public void stop() {
        setState(CpuState.STOPPED);
    }

    /**
     * Puts the CPU into the waiting state, the dispatch-level
     * equivalent of {@code hlt} with interrupts enabled (AGENTS.md
     * section 4.6: no process is ready). The CPU wakes for the next
     * pending interrupt; idle cycles keep the devices running.
     */
    public void waitForInterrupt() {
        setState(CpuState.WAITING);
    }

    @Override
    public void addBreakpoint(int address) {
        breakpoints.add(address);
    }

    @Override
    public void removeBreakpoint(int address) {
        if (!breakpoints.remove(address)) {
            throw new IllegalArgumentException("no breakpoint at address " + address);
        }
    }

    @Override
    public void reset() {
        registers.reset();
        state = CpuState.RUNNING;
        logicalTime = 0;
        pendingInterrupts.clear();
        pendingCrashAfterIret = false;
        interruptShadow = false;
    }

    // --- snapshot support (task T5.4) ----------------------------------

    /**
     * Sets the execution state directly, without a state-change event
     * (snapshot restore).
     *
     * @param restored the state to restore
     */
    public void restoreState(CpuState restored) {
        state = restored;
    }

    /**
     * Sets the logical time (snapshot restore).
     *
     * @param time the logical time to restore
     */
    public void setLogicalTime(long time) {
        logicalTime = time;
    }

    /**
     * Whether a double fault is pending after the next {@code iret}.
     *
     * @return whether a double fault is pending after the next iret
     */
    public boolean isPendingCrashAfterIret() {
        return pendingCrashAfterIret;
    }

    /**
     * Sets the pending double-fault flag (snapshot restore).
     *
     * @param pending the value to restore
     */
    public void setPendingCrashAfterIret(boolean pending) {
        pendingCrashAfterIret = pending;
    }

    /**
     * Whether maskable interrupt recognition is inhibited until the next
     * instruction has executed because of {@code sti}.
     *
     * @return whether the STI interrupt shadow is active
     */
    public boolean isInterruptShadowActive() {
        return interruptShadow;
    }

    /**
     * Sets the STI interrupt shadow directly (snapshot restore).
     *
     * @param active whether the shadow is active
     */
    public void setInterruptShadowActive(boolean active) {
        interruptShadow = active;
    }

    /**
     * Returns a snapshot of the interrupt vectors awaiting delivery.
     *
     * @return the pending interrupt vectors, ascending
     */
    public int[] getPendingInterrupts() {
        int[] vectors = new int[pendingInterrupts.size()];
        int i = 0;
        for (int vector : pendingInterrupts) {
            vectors[i++] = vector;
        }
        return vectors;
    }

    /**
     * Replaces the pending interrupt set (snapshot restore).
     *
     * @param vectors the pending vectors, ascending
     */
    public void restorePendingInterrupts(int[] vectors) {
        pendingInterrupts.clear();
        if (vectors != null) {
            for (int vector : vectors) {
                requireVector(vector);
                pendingInterrupts.add(vector);
            }
        }
    }

    /**
     * Returns the instruction addresses at which execution is paused.
     *
     * @return the breakpoint addresses in ascending order
     */
    public List<Integer> getBreakpoints() {
        List<Integer> result = new ArrayList<>(breakpoints);
        result.sort(null);
        return result;
    }

    /**
     * Replaces the breakpoint set (snapshot restore).
     *
     * @param addresses the breakpoint addresses
     */
    public void restoreBreakpoints(List<Integer> addresses) {
        breakpoints.clear();
        if (addresses != null) {
            breakpoints.addAll(addresses);
        }
    }

    @Override
    public void addCpuListener(CpuListener listener) {
        if (listeners.contains(listener)) {
            throw new IllegalArgumentException("listener already registered");
        }
        listeners.add(listener);
    }

    @Override
    public void removeCpuListener(CpuListener listener) {
        if (!listeners.remove(listener)) {
            throw new IllegalArgumentException("listener not registered");
        }
    }

    /**
     * Sets the TLB the machine translates through, for the
     * {@code cr3}-write invalidation of AGENTS.md section 4.4: an
     * 80386 flushes the TLB on any write of {@code cr3}, the same
     * value included, and guest code has no other invalidation path —
     * a guest page-fault handler (AGENTS.md section 3.3) needs it to
     * evict a page safely. Without a TLB the writes behave as before
     * the invalidation is simply missing. The machine wires this after
     * construction; the two-step form keeps the constructors free of
     * {@code this}-escapes.
     *
     * @param tlb the TLB of the MMU behind this CPU's bus, or
     *        {@code null} to keep writes without invalidation
     */
    public void setTlb(Tlb tlb) {
        this.tlb = tlb;
    }

    // ------------------------------------------------------------------
    // fetch and dispatch
    // ------------------------------------------------------------------

    private byte[] fetch(int address) {
        byte[] bytes = new byte[Decoder.LENGTH];
        for (int i = 0; i < 4; i++) {
            int word = bus.readWord(address + i * 4);
            bytes[i * 4] = (byte) word;
            bytes[i * 4 + 1] = (byte) (word >>> 8);
            bytes[i * 4 + 2] = (byte) (word >>> 16);
            bytes[i * 4 + 3] = (byte) (word >>> 24);
        }
        return bytes;
    }

    /**
     * Executes one decoded instruction and returns the next {@code eip}.
     */
    private int execute(DecodedInstruction ins) {
        switch (ins.getOpcode()) {
            case OpCodes.MOV_RM_R:
                return executeMovRmR(ins);
            case OpCodes.MOV_R_RM:
                return executeMovRRm(ins);
            case OpCodes.MOVZX:
                return executeMovExtend(ins, false);
            case OpCodes.MOVSX:
                return executeMovExtend(ins, true);
            case OpCodes.LEA:
                return executeLea(ins);
            case OpCodes.XCHG:
                return executeXchg(ins);
            case OpCodes.ADD:
            case OpCodes.SUB:
            case OpCodes.CMP:
            case OpCodes.AND:
            case OpCodes.OR:
            case OpCodes.XOR:
            case OpCodes.TEST:
                return executeAlu(ins);
            case OpCodes.INC:
                return executeIncDec(ins, true);
            case OpCodes.DEC:
                return executeIncDec(ins, false);
            case OpCodes.NEG:
                return executeNeg(ins);
            case OpCodes.NOT:
                return executeNot(ins);
            case OpCodes.IMUL:
                return executeImul(ins);
            case OpCodes.DIV:
                return executeDiv(ins, false);
            case OpCodes.IDIV:
                return executeDiv(ins, true);
            case OpCodes.CDQ:
                return executeCdq();
            case OpCodes.SHL:
            case OpCodes.SHR:
            case OpCodes.SAR:
                return executeShift(ins);
            case OpCodes.NOP:
                return nextEip();
            case OpCodes.PUSH:
                return executePush(ins);
            case OpCodes.POP:
                return executePop(ins);
            case OpCodes.JMP:
                return executeJump(ins, true);
            case OpCodes.JE:
                return executeJump(ins, registers.getFlag(Registers.FLAG_ZF));
            case OpCodes.JNE:
                return executeJump(ins, !registers.getFlag(Registers.FLAG_ZF));
            case OpCodes.JL:
                return executeJump(ins, signedLess());
            case OpCodes.JG:
                return executeJump(ins, !registers.getFlag(Registers.FLAG_ZF)
                        && !signedLess());
            case OpCodes.JLE:
                return executeJump(ins, registers.getFlag(Registers.FLAG_ZF)
                        || signedLess());
            case OpCodes.JGE:
                return executeJump(ins, !signedLess());
            case OpCodes.JA:
                return executeJump(ins, !registers.getFlag(Registers.FLAG_CF)
                        && !registers.getFlag(Registers.FLAG_ZF));
            case OpCodes.JAE:
                return executeJump(ins, !registers.getFlag(Registers.FLAG_CF));
            case OpCodes.JB:
                return executeJump(ins, registers.getFlag(Registers.FLAG_CF));
            case OpCodes.JBE:
                return executeJump(ins, registers.getFlag(Registers.FLAG_CF)
                        || registers.getFlag(Registers.FLAG_ZF));
            case OpCodes.CALL:
                return executeCall(ins);
            case OpCodes.RET:
                return executeRet();
            case OpCodes.HLT:
                return executeHlt();
            case OpCodes.CLI:
                return executeCliSti(false);
            case OpCodes.STI:
                return executeCliSti(true);
            case OpCodes.INT:
                return executeInt(ins);
            case OpCodes.IRET:
                return executeIret();
            case OpCodes.LIDT:
                return executeLidt(ins);
            case OpCodes.IN:
                return executeIn(ins);
            case OpCodes.OUT:
                return executeOut(ins);
            default:
                throw new InvalidOpcodeFault("opcode not implemented yet: 0x"
                        + Integer.toHexString(ins.getOpcode()));
        }
    }

    // ------------------------------------------------------------------
    // transfer instructions
    // ------------------------------------------------------------------

    private int executeMovRmR(DecodedInstruction ins) {
        int srcCode = ins.getReg();
        if (ins.isImmFlag()) {
            if (isByteCode(srcCode)) {
                throw new InvalidOpcodeFault("8-bit register with immediate operand");
            }
            writeRm(ins, 4, ins.getImm(), true);
        } else if (isByteCode(srcCode)) {
            // mov [mem], al|bl|cl|dl
            if (ins.getMode() == DecodedInstruction.MODE_REG) {
                throw new InvalidOpcodeFault("8-bit register destination not allowed");
            }
            writeMem(effectiveAddress(ins), 1, readReg8(srcCode));
        } else {
            int value = readReg32(srcCode, true);
            writeRm(ins, 4, value, true);
        }
        return nextEip();
    }

    private int executeMovRRm(DecodedInstruction ins) {
        int destCode = ins.getReg();
        if (isByteCode(destCode)) {
            throw new InvalidOpcodeFault("8-bit register destination not allowed");
        }
        int value;
        if (ins.isImmFlag()) {
            value = ins.getImm();
        } else {
            value = readRm(ins, 4, true);
        }
        writeReg32(destCode, value, true);
        return nextEip();
    }

    private int executeMovExtend(DecodedInstruction ins, boolean sign) {
        int destCode = ins.getReg();
        requireFullRegister(destCode);
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int width = ins.getWidth();
        if (width != 8 && width != 16) {
            throw new InvalidOpcodeFault("invalid movzx/movsx width");
        }
        int value;
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            int srcCode = ins.getBase();
            if (isByteCode(srcCode)) {
                if (width != 8) {
                    throw new InvalidOpcodeFault("16-bit source from 8-bit register");
                }
                value = readReg8(srcCode);
            } else {
                requireFullRegister(srcCode);
                if (width == 8) {
                    value = readReg32(srcCode, false) & 0xFF;
                } else {
                    throw new InvalidOpcodeFault("16-bit source from 8-bit-capable register only from memory");
                }
            }
        } else {
            value = readMem(effectiveAddress(ins), width == 8 ? 1 : 2);
        }
        if (sign) {
            value = width == 8 ? (byte) value : (short) value;
        } else {
            value &= (width == 8) ? 0xFF : 0xFFFF;
        }
        writeReg32(destCode, value, false);
        return nextEip();
    }

    private int executeLea(DecodedInstruction ins) {
        requireFullRegister(ins.getReg());
        int mode = ins.getMode();
        if (mode == DecodedInstruction.MODE_REG) {
            throw new InvalidOpcodeFault("lea requires a memory operand");
        }
        writeReg32(ins.getReg(), effectiveAddress(ins), false);
        return nextEip();
    }

    private int executeXchg(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int aCode = ins.getReg();
        requireFullRegister(aCode);
        int aValue = readReg32(aCode, false);
        int bValue;
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            int bCode = ins.getBase();
            requireFullRegister(bCode);
            bValue = readReg32(bCode, false);
            writeReg32(aCode, bValue, false);
            writeReg32(bCode, aValue, false);
        } else {
            int address = effectiveAddress(ins);
            bValue = readMem(address, 4);
            writeMem(address, 4, aValue);
            writeReg32(aCode, bValue, false);
        }
        return nextEip();
    }

    // ------------------------------------------------------------------
    // arithmetic and logic instructions
    // ------------------------------------------------------------------

    private int executeAlu(DecodedInstruction ins) {
        int a;
        int src;
        if (ins.isDirFlag()) {
            // dest = reg field, src = rm operand (or immediate)
            a = readReg32(ins.getReg(), false);
            src = ins.isImmFlag() ? ins.getImm() : readRm(ins, 4, false);
        } else {
            // dest = rm operand, src = reg field (or immediate)
            a = readRm(ins, 4, false);
            src = ins.isImmFlag() ? ins.getImm() : readReg32(ins.getReg(), false);
        }

        int opcode = ins.getOpcode();
        int result;
        boolean cf;
        boolean of;
        switch (opcode) {
            case OpCodes.ADD:
                result = a + src;
                cf = cfAdd(a, src);
                of = ofAdd(a, src, result);
                break;
            case OpCodes.SUB:
            case OpCodes.CMP:
                result = a - src;
                cf = cfSub(a, src);
                of = ofSub(a, src, result);
                break;
            case OpCodes.AND:
                result = a & src;
                cf = false;
                of = false;
                break;
            case OpCodes.OR:
                result = a | src;
                cf = false;
                of = false;
                break;
            case OpCodes.TEST:
                result = a & src;
                cf = false;
                of = false;
                break;
            case OpCodes.XOR:
                result = a ^ src;
                cf = false;
                of = false;
                break;
            default:
                throw new InvalidOpcodeFault("internal: unexpected alu opcode");
        }

        if (opcode != OpCodes.CMP && opcode != OpCodes.TEST) {
            if (ins.isDirFlag()) {
                writeReg32(ins.getReg(), result, false);
            } else {
                writeRm(ins, 4, result, false);
            }
        }
        // Flags commit only after the write-back succeeded: a faulting
        // memory destination delivers the entry flags, not
        // post-instruction ones (precise exceptions, issue #6).
        setFlags(result, cf, of);
        return nextEip();
    }

    private int executeIncDec(DecodedInstruction ins, boolean increment) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int x = readSingleOperand(ins, 4);
        int result = increment ? x + 1 : x - 1;
        int eflags = registers.getEflags();
        eflags &= ~(Registers.FLAG_ZF | Registers.FLAG_SF | Registers.FLAG_OF);
        boolean of = increment ? ofAdd(x, 1, result) : ofSub(x, 1, result);
        if (of) {
            eflags |= Registers.FLAG_OF;
        }
        if (result < 0) {
            eflags |= Registers.FLAG_SF;
        }
        if (result == 0) {
            eflags |= Registers.FLAG_ZF;
        }
        // The operand write precedes the flag commit so that a faulting
        // write-back leaves the entry flags untouched (issue #6).
        writeSingleOperand(ins, 4, result);
        writeRegister(RegisterId.EFLAGS, eflags);
        return nextEip();
    }

    private int executeNeg(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int x = readSingleOperand(ins, 4);
        int result = -x;
        writeSingleOperand(ins, 4, result);
        setFlags(result, x != 0, x == Integer.MIN_VALUE);
        return nextEip();
    }

    private int executeNot(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int x = readSingleOperand(ins, 4);
        writeSingleOperand(ins, 4, ~x);
        return nextEip();
    }

    private int executeImul(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int a = readReg32(ins.getReg(), false);
        int b = readRm(ins, 4, false);
        long product = (long) a * b;
        int result = (int) product;
        int high = (int) (product >>> 32);
        boolean overflow = high != (result >> 31);
        // Write-back precedes the flag commit so that a faulting
        // destination leaves the entry flags untouched (precise
        // exceptions, issue #6), consistent with executeAlu,
        // executeIncDec and executeShift.
        writeReg32(ins.getReg(), result, false);
        setFlags(result, overflow, overflow);
        return nextEip();
    }

    private int executeDiv(DecodedInstruction ins, boolean signed) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int divisor = readSingleOperand(ins, 4);
        int eax = registers.getEax();
        int edx = registers.getEdx();
        if (signed) {
            long dividend = ((long) edx << 32) | (eax & 0xFFFFFFFFL);
            long divisorSigned = divisor;
            if (divisorSigned == 0) {
                throw new DivideErrorFault("idiv", "divide by zero");
            }
            if (divisorSigned == -1 && dividend == Long.MIN_VALUE) {
                // Java wraps this to Long.MIN_VALUE instead of throwing,
                // but the true quotient 2^63 does not fit into 32 bits.
                throw new DivideErrorFault("idiv", "quotient overflow");
            }
            long quotient = dividend / divisorSigned;
            if (quotient < Integer.MIN_VALUE || quotient > Integer.MAX_VALUE) {
                throw new DivideErrorFault("idiv", "quotient overflow");
            }
            int remainder = (int) (dividend % divisorSigned);
            writeRegister(RegisterId.EAX, (int) quotient);
            writeRegister(RegisterId.EDX, remainder);
        } else {
            // Unsigned division: the dividend is an unsigned 64-bit value
            // carried in a signed long, so signed arithmetic would treat
            // 0xFFFFFFFFFFFFFFFF as -1 and miss quotient overflows. The
            // restoring division below works bit by bit and never overflows
            // the intermediate remainder (remainder < divisor <= 2^32-1).
            long dividend = ((edx & 0xFFFFFFFFL) << 32) | (eax & 0xFFFFFFFFL);
            long divisorUnsigned = divisor & 0xFFFFFFFFL;
            if (divisorUnsigned == 0) {
                throw new DivideErrorFault("div", "divide by zero");
            }
            long quotient = 0;
            long remainder = 0;
            for (int bit = 63; bit >= 0; bit--) {
                remainder = (remainder << 1) | ((dividend >>> bit) & 1);
                if (remainder >= divisorUnsigned) {
                    remainder -= divisorUnsigned;
                    if (bit >= 32) {
                        throw new DivideErrorFault("div", "quotient overflow");
                    }
                    quotient |= (1L << bit);
                }
            }
            writeRegister(RegisterId.EAX, (int) quotient);
            writeRegister(RegisterId.EDX, (int) remainder);
        }
        return nextEip();
    }

    private int executeCdq() {
        writeRegister(RegisterId.EDX, registers.getEax() < 0 ? -1 : 0);
        return nextEip();
    }

    private int executeShift(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int count = ins.isCountFromCl() ? registers.getCl() : ins.getImm() & 0xFF;
        int n = count & 31;
        int value = readSingleOperand(ins, 4);
        int result = value;
        int eflags = registers.getEflags();
        if (n == 0) {
            eflags &= ~(Registers.FLAG_ZF | Registers.FLAG_SF);
            if (value == 0) {
                eflags |= Registers.FLAG_ZF;
            }
            if (value < 0) {
                eflags |= Registers.FLAG_SF;
            }
        } else {
            boolean newCf;
            boolean newOf = false;
            switch (ins.getOpcode()) {
                case OpCodes.SHL:
                    newCf = ((value >>> (32 - n)) & 1) != 0;
                    result = value << n;
                    newOf = n == 1 && ((result >>> 31) ^ (newCf ? 1 : 0)) != 0;
                    break;
                case OpCodes.SHR:
                    newCf = ((value >>> (n - 1)) & 1) != 0;
                    result = value >>> n;
                    newOf = n == 1 && ((value >>> 31) ^ (result >>> 31)) != 0;
                    break;
                default: // SAR
                    newCf = ((value >>> (n - 1)) & 1) != 0;
                    result = value >> n;
                    newOf = false;
                    break;
            }
            eflags &= ~(Registers.FLAG_CF | Registers.FLAG_ZF | Registers.FLAG_SF | Registers.FLAG_OF);
            if (newCf) {
                eflags |= Registers.FLAG_CF;
            }
            if (newOf) {
                eflags |= Registers.FLAG_OF;
            }
            if (result < 0) {
                eflags |= Registers.FLAG_SF;
            }
            if (result == 0) {
                eflags |= Registers.FLAG_ZF;
            }
        }
        // The operand write precedes the flag commit so that a faulting
        // write-back leaves the entry flags untouched (issue #6).
        writeSingleOperand(ins, 4, result);
        writeRegister(RegisterId.EFLAGS, eflags);
        return nextEip();
    }

    // ------------------------------------------------------------------
    // control flow and system instructions (task T1.4)
    // ------------------------------------------------------------------

    /**
     * Tests the signed-less condition from the current flags.
     *
     * @return true when the signed comparison reports "less" (SF != OF)
     */
    private boolean signedLess() {
        return registers.getFlag(Registers.FLAG_SF) != registers.getFlag(Registers.FLAG_OF);
    }

    /**
     * Computes the target of a jump or call: with the IMM bit set the
     * displacement from the imm32 field is PC-relative to the next
     * instruction, otherwise the operand value is the absolute target
     * (indirect jump, {@code docs/ISA.md} section 1.4).
     */
    private int jumpTarget(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            return registers.getEip() + Decoder.LENGTH + ins.getImm();
        }
        return readSingleOperand(ins, 4);
    }

    private int executeJump(DecodedInstruction ins, boolean taken) {
        if (!taken) {
            return nextEip();
        }
        return jumpTarget(ins);
    }

    private int executeCall(DecodedInstruction ins) {
        int target = jumpTarget(ins);
        pushValue(registers.getEip() + Decoder.LENGTH);
        return target;
    }

    private int executeRet() {
        int returnAddress = readMem(registers.getEsp(), 4);
        writeRegister(RegisterId.ESP, registers.getEsp() + 4);
        return returnAddress;
    }

    private void pushValue(int value) {
        int newEsp = registers.getEsp() - 4;
        // Write first, commit esp only after the write succeeded: a
        // faulting stack write must leave no partial state, so the
        // instruction can be restarted after iret (precise exceptions,
        // AGENTS.md section 4.3, issue #6).
        writeMem(newEsp, 4, value);
        writeRegister(RegisterId.ESP, newEsp);
    }

    private int executePush(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int value = readSingleOperand(ins, 4);
        pushValue(value);
        return nextEip();
    }

    private int executePop(DecodedInstruction ins) {
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("invalid operand: immediate source");
        }
        int value = readMem(registers.getEsp(), 4);
        writeSingleOperand(ins, 4, value);
        writeRegister(RegisterId.ESP, registers.getEsp() + 4);
        return nextEip();
    }

    private int executeHlt() {
        requireKernelMode("hlt");
        CpuState newState = registers.getFlag(Registers.FLAG_IF)
                ? CpuState.WAITING
                : CpuState.STOPPED;
        setState(newState);
        return nextEip();
    }

    private int executeCliSti(boolean enable) {
        requireKernelMode(enable ? "sti" : "cli");
        int eflags = registers.getEflags();
        int newEflags = enable
                ? eflags | Registers.FLAG_IF
                : eflags & ~Registers.FLAG_IF;
        writeRegister(RegisterId.EFLAGS, newEflags);
        interruptShadow = enable;
        return nextEip();
    }

    /**
     * Raises #GP when the current privilege level is not kernel (ring 3
     * executing a privileged instruction, AGENTS.md section 4.2).
     */
    private void requireKernelMode(String instruction) {
        if (registers.getCpl() != 0) {
            throw new GeneralProtectionFault(0,
                    instruction + " is privileged, CPL is 3");
        }
    }

    // ------------------------------------------------------------------
    // exceptions, interrupts and the IDT (task T2.1)
    // ------------------------------------------------------------------

    @Override
    public void registerInterruptHandler(int vector, int dpl, InterruptHandler handler) {
        requireVector(vector);
        if (dpl != 0 && dpl != 3) {
            throw new IllegalArgumentException("dpl must be 0 or 3, got: " + dpl);
        }
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        if (javaHandlers.putIfAbsent(vector, new HandlerRegistration(dpl, handler)) != null) {
            throw new IllegalArgumentException(
                    "handler already registered for vector " + vector);
        }
    }

    @Override
    public void unregisterInterruptHandler(int vector) {
        if (javaHandlers.remove(vector) == null) {
            throw new IllegalArgumentException(
                    "no handler registered for vector " + vector);
        }
    }

    @Override
    public void requestInterrupt(int vector) {
        requireVector(vector);
        pendingInterrupts.add(vector);
    }

    @Override
    public boolean isInterruptPending(int vector) {
        requireVector(vector);
        return pendingInterrupts.contains(vector);
    }

    private static void requireVector(int vector) {
        if (vector < 0 || vector > 0xFF) {
            throw new IllegalArgumentException("vector out of range: " + vector);
        }
    }

    /**
     * Executes {@code int n}: checks the gate (IDT entry or Java
     * registration) and its DPL, then delivers the software interrupt.
     * On entry {@code eip} points at the following instruction; the
     * trap frame saves that address.
     */
    private int executeInt(DecodedInstruction ins) {
        int n = ins.getImm() & 0xFF;
        int dpl = gateDpl(n);
        if (dpl < 0) {
            throw new GeneralProtectionFault(n * 8 + 2,
                    "int 0x" + Integer.toHexString(n) + " has no gate");
        }
        if (registers.getCpl() == 3 && dpl < 3) {
            throw new GeneralProtectionFault(n * 8 + 2,
                    "int 0x" + Integer.toHexString(n) + " from ring 3 requires"
                            + " DPL 3, gate has DPL " + dpl);
        }
        int returnEip = registers.getEip() + Decoder.LENGTH;
        try {
            if (!deliver(n, -1, returnEip)) {
                // The gate existed, but the delivery itself failed (for
                // example the frame could not be built on an unmapped
                // stack). A failed delivery cascades to #DF like any other
                // (ISA.md section 5.3); #GP would be wrong here because the
                // int itself was allowed (issue #6).
                throw new DoubleFaultException("int 0x"
                        + Integer.toHexString(n) + " delivery failed");
            }
        } catch (SyntheticPageFaultException request) {
            // A Java handler detected a kernel-mediated memory fault. Its
            // interrupted context has already been restored by deliverToJava;
            // deliver #PF as though the int instruction itself had faulted,
            // so a successful handler makes the next step repeat the int.
            PageFaultException fault = request.getFault();
            writeRegister(RegisterId.CR2, fault.getFaultAddress());
            deliverWithCascade(fault.getVector(), fault.getErrorCode(),
                    returnEip - Decoder.LENGTH, request.getHandler());
        }
        // A guest handler entered with eip at the handler; a Java handler
        // already restored eip to the return address. Either way the eip
        // register now holds what the next step must see.
        return registers.getEip();
    }

    /**
     * Executes {@code iret}: restores {@code eflags} and {@code eip} from
     * the trap frame at {@code esp} and, when the frame's code selector
     * names ring 3, the saved user stack pointer. The saved stack segment
     * is discarded (Teneon T386-SX has no {@code ss} register).
     */
    private int executeIret() {
        requireKernelMode("iret");
        int esp = registers.getEsp();
        int eip = readMem(esp, 4);
        int cs = readMem(esp + 4, 4);
        int eflags = readMem(esp + 8, 4);
        int newCpl;
        try {
            newCpl = Registers.cplFromSelector(cs);
        } catch (IllegalArgumentException e) {
            throw new GeneralProtectionFault(0,
                    "invalid code selector in iret frame: 0x"
                            + Integer.toHexString(cs));
        }
        // Read all frame values before mutating any register: a fault
        // during the read must leave the machine in the pre-iret state
        // (precise exception semantics, AGENTS.md section 4.3).
        int savedUserEsp = newCpl == 3 ? readMem(esp + 12, 4) : 0;
        writeRegister(RegisterId.EFLAGS, eflags);
        if (newCpl == 3) {
            // The frame lives on the kernel stack, which ring 3 cannot
            // access (task T6.5 exposed this ordering).
            registers.setCpl(newCpl);
            writeRegister(RegisterId.ESP, savedUserEsp);
        } else {
            registers.setCpl(newCpl);
            writeRegister(RegisterId.ESP, esp + 12);
        }
        if (pendingCrashAfterIret) {
            pendingCrashAfterIret = false;
            setState(CpuState.CRASHED);
        }
        return eip;
    }

    /**
     * Executes {@code lidt}: loads the interrupt descriptor table
     * register from the memory operand. Teneon T386-SX has no 6-byte descriptor
     * ({@code docs/ISA.md} section 5), so the operand is the table base
     * directly.
     */
    private int executeLidt(DecodedInstruction ins) {
        requireKernelMode("lidt");
        if (ins.isImmFlag()) {
            throw new InvalidOpcodeFault("lidt: immediate operand invalid");
        }
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            throw new InvalidOpcodeFault("lidt requires a memory operand");
        }
        writeRegister(RegisterId.IDTR, readSingleOperand(ins, 4));
        return nextEip();
    }

    // ------------------------------------------------------------------
    // port I/O (task T2.2)
    // ------------------------------------------------------------------

    /**
     * Executes {@code in eax, port}: reads a device register and writes
     * it to eax. Unknown ports read as zero.
     */
    private int executeIn(DecodedInstruction ins) {
        requireKernelMode("in");
        writeRegister(RegisterId.EAX, deviceSpace.readPort(portFrom(ins)));
        return nextEip();
    }

    /**
     * Executes {@code out port, eax}: writes eax to a device register.
     * Writes to unknown ports are ignored.
     */
    private int executeOut(DecodedInstruction ins) {
        requireKernelMode("out");
        deviceSpace.writePort(portFrom(ins), registers.getEax());
        return nextEip();
    }

    /**
     * The port of an {@code in}/{@code out} instruction: the immediate
     * value when the IMM bit is set, otherwise {@code edx}; ports are
     * 8-bit ({@code docs/ISA.md} section 3.4).
     */
    private int portFrom(DecodedInstruction ins) {
        return (ins.isImmFlag() ? ins.getImm() : registers.getEdx()) & 0xFF;
    }

    /**
     * Looks up the DPL of the gate for an interrupt or exception vector.
     *
     * @param vector the vector whose gate is inspected
     * @return the DPL of the gate for {@code vector} (IDT entry or Java
     *         registration), or {@code -1} when no gate exists
     */
    private int gateDpl(int vector) {
        int flags = bus.readWord(registers.getIdtr() + vector * 8 + 4);
        if ((flags & IDT_PRESENT) != 0) {
            return (flags >> 1) & 0x3;
        }
        HandlerRegistration registration = javaHandlers.get(vector);
        return registration != null ? registration.dpl : -1;
    }

    /**
     * Delivers one exception or interrupt: a present IDT entry runs the
     * guest handler, otherwise a registered Java handler runs. Delivery
     * failures cascade to the double-fault vector; see
     * {@link #deliverWithCascade(int, int, int)}. Exception vectors
     * (0-31) first emit an {@link ExceptionDeliveryEvent}.
     *
     * @param vector    the delivered vector
     * @param errorCode the error code, or {@code -1} when the vector has
     *            none
     * @param returnEip the address the handler returns to
     * @return true when a handler accepted the delivery
     */
    private boolean deliver(int vector, int errorCode, int returnEip) {
        return deliver(vector, errorCode, returnEip, null);
    }

    private boolean deliver(int vector, int errorCode, int returnEip,
            InterruptHandler syntheticHandler) {
        if (vector >= 0 && vector <= LAST_EXCEPTION_VECTOR) {
            // Reported when the delivery starts, before the trap frame
            // is built, so a failed delivery and the resulting #DF
            // cascade stay distinguishable in the event log.
            emit(new ExceptionDeliveryEvent(vector, errorCode, returnEip));
        }
        try {
            int entryAddress = registers.getIdtr() + vector * 8;
            int flags = bus.readWord(entryAddress + 4);
            if ((flags & IDT_PRESENT) != 0) {
                int handlerAddress = bus.readWord(entryAddress);
                pushTrapFrame(returnEip, errorCode);
                writeRegister(RegisterId.EIP, handlerAddress);
                if (vector == DF_VECTOR) {
                    pendingCrashAfterIret = true;
                }
                return true;
            }
            HandlerRegistration registration = syntheticHandler != null
                    ? new HandlerRegistration(0, syntheticHandler)
                    : javaHandlers.get(vector);
            if (registration != null) {
                deliverToJava(vector, errorCode, returnEip, registration.handler);
                return true;
            }
            return false;
        } catch (CpuFaultException | MemoryRangeException nested) {
            // The trap frame could not be built, for example because the
            // stack is not mapped: the delivery failed and cascades to
            // the double-fault vector, and the Java application itself
            // never crashes (AGENTS.md section 3.3).
            return false;
        }
    }

    /**
     * Delivers with the cascade of AGENTS.md section 4.3: a failed
     * delivery raises the double-fault vector; a failed #DF leaves the
     * machine crashed.
     */
    private void deliverWithCascade(int vector, int errorCode, int returnEip) {
        deliverWithCascade(vector, errorCode, returnEip, null);
    }

    private void deliverWithCascade(int vector, int errorCode, int returnEip,
            InterruptHandler syntheticHandler) {
        if (!deliver(vector, errorCode, returnEip, syntheticHandler)) {
            if (vector == DF_VECTOR) {
                // A failed #DF delivery leaves the machine crashed
                // (AGENTS.md section 4.3); do not retry #DF.
                setState(CpuState.CRASHED);
            } else if (!deliver(DF_VECTOR, 0, registers.getEip())) {
                setState(CpuState.CRASHED);
            }
        }
    }

    /**
     * Builds the trap frame on the (possibly new) stack, clears IF in
     * the live flags and, on a ring switch, switches to the kernel stack
     * and CPL 0.
     *
     * @return the frame base, the {@code esp} after the pushes
     */
    private int pushTrapFrame(int returnEip, int errorCode) {
        boolean ringSwitch = registers.getCpl() == 3;
        int entryEflags = registers.getEflags();
        if (ringSwitch) {
            int userEsp = registers.getEsp();
            writeRegister(RegisterId.ESP, registers.getKsp());
            // 80386 order: the ring switch precedes the frame pushes,
            // so the kernel stack may live in kernel-only pages.
            registers.setCpl(0);
            pushValue(Registers.USER_SS);
            pushValue(userEsp);
            pushValue(entryEflags);
            pushValue(Registers.USER_CS);
            pushValue(returnEip);
        } else {
            pushValue(entryEflags);
            pushValue(Registers.KERNEL_CS);
            pushValue(returnEip);
        }
        // 80386 order (Programmer's Reference Manual, figure 9-5): the
        // error code is pushed last, so it sits below eip and the frame
        // base (esp) points at it. A guest handler discards it with
        // add esp, 4 before iret; iret itself ignores it.
        if (errorCode >= 0) {
            pushValue(errorCode);
        }
        writeRegister(RegisterId.EFLAGS, entryEflags & ~Registers.FLAG_IF);
        return registers.getEsp();
    }

    /**
     * Runs a Java handler on the trap frame and then restores the
     * interrupted context from the (possibly edited) frame, exactly
     * like an implicit {@code iret}.
     */
    private void deliverToJava(int vector, int errorCode, int returnEip,
            InterruptHandler handler) {
        boolean ringSwitch = registers.getCpl() == 3;
        int base = pushTrapFrame(returnEip, errorCode);
        TrapFrame frame = new TrapFrame(bus, base, vector, ringSwitch, errorCode);
        try {
            handler.handle(vector, frame, registers);
        } finally {
            restoreFromFrame(frame, ringSwitch);
        }
        if (vector == DF_VECTOR) {
            setState(CpuState.CRASHED);
        }
    }

    /**
     * Restores {@code eip}, {@code eflags}, the CPL from the frame's code
     * selector and the stack pointer: on a ring switch the saved user
     * stack pointer, on a same-ring delivery the {@code esp} behind the
     * whole frame including the error code (the Java equivalent of a
     * guest handler that discarded the error code before {@code iret}).
     */
    private void restoreFromFrame(TrapFrame frame, boolean ringSwitch) {
        writeRegister(RegisterId.EIP, frame.getEip());
        writeRegister(RegisterId.EFLAGS, frame.getEflags());
        int newCpl;
        try {
            newCpl = Registers.cplFromSelector(frame.getCs());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("handler wrote an invalid code"
                    + " selector 0x" + Integer.toHexString(frame.getCs())
                    + " into the trap frame", e);
        }
        if (newCpl == 3) {
            // Ring-3 target: the kernel's context switch normalized the
            // frame's cs to USER_CS and stored the user esp via
            // setSavedEsp (ring-switch) or setTargetEsp (same-ring).
            // Always use getTargetEsp() which handles both layouts
            // (issue #197).
            writeRegister(RegisterId.ESP, frame.getTargetEsp());
        } else if (ringSwitch) {
            writeRegister(RegisterId.ESP, frame.getSavedEsp());
        } else {
            writeRegister(RegisterId.ESP, frame.getEspAfterSameRingFrame());
        }
        registers.setCpl(newCpl);
    }

    private void setState(CpuState newState) {
        if (state != newState) {
            CpuState old = state;
            state = newState;
            emit(new StateChangeEvent(old, newState));
        }
    }

    // ------------------------------------------------------------------
    // operand helpers
    // ------------------------------------------------------------------

    /**
     * Computes the sequential instruction address after the current one.
     *
     * @return the {@code eip} after the current instruction; control
     *         transfers (task T1.4) overwrite the {@code eip} themselves
     */
    private int nextEip() {
        return registers.getEip() + Decoder.LENGTH;
    }

    /**
     * Reads a 32-bit register by code. Control registers (codes 12-15:
     * cr0, cr2, cr3, ksp) are accessible only when {@code allowControl}
     * is {@code true}, which is reserved for the {@code mov} execution
     * paths. All other instructions must reject these codes with #UD,
     * as the ISA restricts control register access to {@code mov}
     * (docs/ISA.md sections 1.3 and 7.4).
     */
    private int readReg32(int code, boolean allowControl) {
        switch (code) {
            case 0: return registers.getEax();
            case 1: return registers.getEbx();
            case 2: return registers.getEcx();
            case 3: return registers.getEdx();
            case 4: return registers.getEbp();
            case 5: return registers.getEsp();
            case 12:
                if (!allowControl) throw new InvalidOpcodeFault("control register cr0 only accessible via mov");
                requireKernelMode("read of cr0"); return registers.getCr0();
            case 13:
                if (!allowControl) throw new InvalidOpcodeFault("control register cr2 only accessible via mov");
                requireKernelMode("read of cr2"); return registers.getCr2();
            case 14:
                if (!allowControl) throw new InvalidOpcodeFault("control register cr3 only accessible via mov");
                requireKernelMode("read of cr3"); return registers.getCr3();
            case 15:
                if (!allowControl) throw new InvalidOpcodeFault("control register ksp only accessible via mov");
                requireKernelMode("read of ksp"); return registers.getKsp();
            default:
                throw new InvalidOpcodeFault("invalid 32-bit register code: " + code);
        }
    }

    /**
     * Writes a 32-bit register by code. Control registers (codes 12-15:
     * cr0, cr2, cr3, ksp) are accessible only when {@code allowControl}
     * is {@code true}, which is reserved for the {@code mov} execution
     * paths. All other instructions must reject these codes with #UD,
     * as the ISA restricts control register access to {@code mov}
     * (docs/ISA.md sections 1.3 and 7.4).
     */
    private void writeReg32(int code, int value, boolean allowControl) {
        switch (code) {
            case 0: writeRegister(RegisterId.EAX, value); break;
            case 1: writeRegister(RegisterId.EBX, value); break;
            case 2: writeRegister(RegisterId.ECX, value); break;
            case 3: writeRegister(RegisterId.EDX, value); break;
            case 4: writeRegister(RegisterId.EBP, value); break;
            case 5: writeRegister(RegisterId.ESP, value); break;
            case 12:
                if (!allowControl) throw new InvalidOpcodeFault("control register cr0 only accessible via mov");
                requireKernelMode("write to cr0"); writeRegister(RegisterId.CR0, value); break;
            case 13:
                if (!allowControl) throw new InvalidOpcodeFault("control register cr2 only accessible via mov");
                requireKernelMode("write to cr2"); writeRegister(RegisterId.CR2, value); break;
            case 14:
                if (!allowControl) throw new InvalidOpcodeFault("control register cr3 only accessible via mov");
                requireKernelMode("write to cr3"); writeRegister(RegisterId.CR3, value); break;
            case 15:
                if (!allowControl) throw new InvalidOpcodeFault("control register ksp only accessible via mov");
                requireKernelMode("write to ksp"); writeRegister(RegisterId.KSP, value); break;
            default:
                throw new InvalidOpcodeFault("invalid 32-bit register code: " + code);
        }
    }

    private static boolean isByteCode(int code) {
        return code >= 8 && code <= 11;
    }

    private static void requireFullRegister(int code) {
        if (code < 0 || code > 5) {
            throw new InvalidOpcodeFault("invalid register code: " + code);
        }
    }

    private int readReg8(int code) {
        switch (code) {
            case 8: return registers.getAl();
            case 9: return registers.getBl();
            case 10: return registers.getCl();
            case 11: return registers.getDl();
            default:
                throw new InvalidOpcodeFault("invalid 8-bit register code: " + code);
        }
    }

    /**
     * Reads the rm operand (mode REG: base register; memory modes: the
     * operand at the effective address) as a 32-bit value.
     *
     * @param allowControl whether control registers (codes 12-15) may
     *                     be accessed; only {@code mov} passes
     *                     {@code true}
     */
    private int readRm(DecodedInstruction ins, int size, boolean allowControl) {
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            return readReg32(ins.getBase(), allowControl);
        }
        return readMem(effectiveAddress(ins), size);
    }

    /**
     * Writes the rm operand (mode REG: base register; memory modes: the
     * operand at the effective address).
     *
     * @param allowControl whether control registers (codes 12-15) may
     *                     be accessed; only {@code mov} passes
     *                     {@code true}
     */
    private void writeRm(DecodedInstruction ins, int size, int value, boolean allowControl) {
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            writeReg32(ins.getBase(), value, allowControl);
        } else {
            writeMem(effectiveAddress(ins), size, value);
        }
    }

    /**
     * Reads the operand of a single-operand instruction ({@code inc},
     * {@code dec}, {@code neg}, {@code not}, {@code div}, {@code idiv},
     * shifts). In mode {@code REG} the operand is named through the reg
     * field, see {@code docs/ISA.md} section 1.4.
     */
    private int readSingleOperand(DecodedInstruction ins, int size) {
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            return readReg32(ins.getReg(), false);
        }
        return readMem(effectiveAddress(ins), size);
    }

    /**
     * Writes the operand of a single-operand instruction, see
     * {@link #readSingleOperand(DecodedInstruction, int)}.
     */
    private void writeSingleOperand(DecodedInstruction ins, int size, int value) {
        if (ins.getMode() == DecodedInstruction.MODE_REG) {
            writeReg32(ins.getReg(), value, false);
        } else {
            writeMem(effectiveAddress(ins), size, value);
        }
    }

    private int effectiveAddress(DecodedInstruction ins) {
        switch (ins.getMode()) {
            case DecodedInstruction.MODE_ABS:
                return ins.getDisp();
            case DecodedInstruction.MODE_BASE:
                requireAddressBase(ins.getBase());
                return readReg32(ins.getBase(), false);
            case DecodedInstruction.MODE_BASE_DISP:
                requireAddressBase(ins.getBase());
                return readReg32(ins.getBase(), false) + ins.getDisp();
            case DecodedInstruction.MODE_INDEX: {
                requireAddressBase(ins.getBase());
                int indexCode = ins.getIndex();
                if (indexCode < 0 || indexCode > 5) {
                    throw new InvalidOpcodeFault("invalid index register code: " + indexCode);
                }
                if (ins.getScale() < 0) {
                    throw new InvalidOpcodeFault("invalid index scale");
                }
                return readReg32(ins.getBase(), false) + readReg32(indexCode, false) * ins.getScale()
                        + ins.getDisp();
            }
            default:
                throw new InvalidOpcodeFault("invalid addressing mode: " + ins.getMode());
        }
    }

    /**
     * Control register codes (12-15) name registers, never address
     * bases; only general purpose registers may form an effective
     * address.
     */
    private static void requireAddressBase(int code) {
        if (code < 0 || code > 5) {
            throw new InvalidOpcodeFault("invalid base register code: " + code);
        }
    }

    private int readMem(int address, int size) {
        int value;
        if (size == 1) {
            value = bus.readByte(address);
        } else if (size == 2) {
            value = bus.readByte(address) | (bus.readByte(address + 1) << 8);
        } else {
            value = bus.readWord(address);
        }
        emit(new MemoryReadEvent(address, size, value));
        return value;
    }

    private void writeMem(int address, int size, int value) {
        int oldValue = readOldValue(address, size);
        if (size == 1) {
            bus.writeByte(address, value);
        } else if (size == 2) {
            bus.writeByte(address, value);
            bus.writeByte(address + 1, value >>> 8);
        } else {
            bus.writeWord(address, value);
        }
        emit(new MemoryWriteEvent(address, size, oldValue, value));
    }

    /**
     * Reads the old value of a memory operand for the write event. The
     * read is part of the write access: when the page cannot be read,
     * the fault is re-raised as a write fault (#PF with the write bit),
     * because the write itself would fault the same way or stricter.
     */
    private int readOldValue(int address, int size) {
        try {
            if (size == 1) {
                return bus.readByte(address);
            }
            if (size == 2) {
                return bus.readByte(address) | (bus.readByte(address + 1) << 8);
            }
            return bus.readWord(address);
        } catch (PageFaultException fault) {
            throw new PageFaultException(fault.getErrorCode() | 2,
                    fault.getFaultAddress(),
                    "write access: the old-value read faulted, plus the write bit");
        }
    }

    // ------------------------------------------------------------------
    // flags and events
    // ------------------------------------------------------------------

    private void setFlags(int result, boolean cf, boolean of) {
        int eflags = registers.getEflags();
        eflags &= ~(Registers.FLAG_CF | Registers.FLAG_ZF | Registers.FLAG_SF | Registers.FLAG_OF);
        if (cf) {
            eflags |= Registers.FLAG_CF;
        }
        if (of) {
            eflags |= Registers.FLAG_OF;
        }
        if (result < 0) {
            eflags |= Registers.FLAG_SF;
        }
        if (result == 0) {
            eflags |= Registers.FLAG_ZF;
        }
        writeRegister(RegisterId.EFLAGS, eflags);
    }

    private static boolean cfAdd(int a, int b) {
        return (a & 0xFFFFFFFFL) + (b & 0xFFFFFFFFL) > 0xFFFFFFFFL;
    }

    private static boolean cfSub(int a, int b) {
        return (a & 0xFFFFFFFFL) < (b & 0xFFFFFFFFL);
    }

    private static boolean ofAdd(int a, int b, int result) {
        return ((a ^ result) & (b ^ result) & 0x80000000) != 0;
    }

    private static boolean ofSub(int a, int b, int result) {
        return ((a ^ b) & (a ^ result) & 0x80000000) != 0;
    }

    private void writeRegister(RegisterId id, int value) {
        if (id == RegisterId.CR3 && tlb != null) {
            // An 80386 flushes the TLB on any write of cr3, the same
            // value included; guest code has no other invalidation
            // path (AGENTS.md section 4.4, docs/ISA.md section 7.2).
            tlb.reload(value);
        }
        int old = registers.get(id);
        if (old == value) {
            return;
        }
        registers.set(id, value);
        emit(new RegisterWriteEvent(id, old, value));
    }

    private void emit(CpuEvent event) {
        for (CpuListener listener : listeners) {
            listener.onCpuEvent(event);
        }
    }

    /**
     * A Java handler registration: the handler and the DPL a ring-3
     * {@code int} must have to reach it.
     */
    private static final class HandlerRegistration {

        private final int dpl;
        private final InterruptHandler handler;

        private HandlerRegistration(int dpl, InterruptHandler handler) {
            this.dpl = dpl;
            this.handler = handler;
        }
    }
}