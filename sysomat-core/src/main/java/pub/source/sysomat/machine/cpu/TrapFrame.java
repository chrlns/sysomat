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

/**
 * A view onto the trap frame the machine builds on the stack when it
 * delivers an exception or interrupt (AGENTS.md section 4.3,
 * {@code docs/ISA.md} section 5). The layout follows the 80386 (its
 * Programmer's Reference Manual, figure 9-5); from low to high
 * addresses:
 *
 * <pre>
 * ring switch:  [errorCode], eip, cs, eflags, savedEsp, savedSs
 * same level:   [errorCode], eip, cs, eflags
 * </pre>
 *
 * The frame base is the stack pointer after the pushes, so it points at
 * the error code when the vector carries one (vectors 8, 13, 14) and at
 * {@code eip} otherwise. Like on the 80386, {@code iret} does not know
 * about the error code: a guest handler for such a vector discards it
 * with {@code add esp, 4} before {@code iret}, and the Java delivery
 * restores {@code esp} behind the whole frame. Handlers may edit the
 * frame; after a Java handler returns the machine restores the
 * interrupted context from it, exactly like an {@code iret} would.
 */
public class TrapFrame {

    private final MemoryBus bus;
    private final int base;
    private final int vector;
    private final boolean ringSwitch;
    private final boolean hasErrorCode;

    /**
     * Creates a view of a trap frame stored in memory.
     *
     * @param bus the memory bus the frame lives in
     * @param base the frame base, the {@code esp} after the pushes
     * @param vector the delivered vector
     * @param ringSwitch whether the delivery switched from ring 3 to 0
     * @param errorCode the error code, or {@code -1} when the vector has
     *            none
     */
    public TrapFrame(MemoryBus bus, int base, int vector, boolean ringSwitch,
            int errorCode) {
        this.bus = bus;
        this.base = base;
        this.vector = vector;
        this.ringSwitch = ringSwitch;
        this.hasErrorCode = errorCode >= 0;
    }

    /**
     * Returns the exception or interrupt vector that caused this frame.
     *
     * @return the delivered vector
     */
    public int getVector() {
        return vector;
    }

    /**
     * Whether delivering this vector changed privilege from ring 3 to
     * ring 0.
     *
     * @return true when the delivery switched from ring 3 to ring 0
     */
    public boolean isRingSwitch() {
        return ringSwitch;
    }

    /**
     * Whether this vector has an error code in the frame.
     *
     * @return true when this vector carries an error code (8, 13, 14)
     */
    public boolean hasErrorCode() {
        return hasErrorCode;
    }

    /**
     * Returns the error code stored in the frame.
     *
     * @return the error code
     * @throws IllegalStateException when the vector has no error code
     */
    public int getErrorCode() {
        requireErrorCode();
        return bus.readWord(errorCodeOffset());
    }

    /**
     * Replaces the error code stored in the frame.
     *
     * @param errorCode the new error code value
     * @throws IllegalStateException when the vector has no error code
     */
    public void setErrorCode(int errorCode) {
        requireErrorCode();
        bus.writeWord(errorCodeOffset(), errorCode);
    }

    /**
     * Reads the saved instruction pointer from the frame.
     *
     * @return the saved {@code eip}
     */
    public int getEip() {
        return bus.readWord(eipOffset());
    }

    /**
     * Replaces the saved instruction pointer in the frame.
     *
     * @param eip the new {@code eip} the machine resumes with
     */
    public void setEip(int eip) {
        bus.writeWord(eipOffset(), eip);
    }

    /**
     * Reads the saved pseudo code selector from the frame.
     *
     * @return the saved pseudo code selector
     */
    public int getCs() {
        return bus.readWord(eipOffset() + 4);
    }

    /**
     * Replaces the saved pseudo code selector in the frame.
     *
     * @param cs the new pseudo code selector; its CPL becomes the current
     *            one after the implicit or explicit {@code iret}
     */
    public void setCs(int cs) {
        bus.writeWord(eipOffset() + 4, cs);
    }

    /**
     * Reads the saved flags value from the frame.
     *
     * @return the saved {@code eflags}
     */
    public int getEflags() {
        return bus.readWord(eipOffset() + 8);
    }

    /**
     * Replaces the saved flags value restored by {@code iret}.
     *
     * @param eflags the new flags value restored by the {@code iret}
     */
    public void setEflags(int eflags) {
        bus.writeWord(eipOffset() + 8, eflags);
    }

    /**
     * Reads the user stack pointer saved for a ring switch.
     *
     * @return the user stack pointer saved on a ring switch
     * @throws IllegalStateException without a ring switch
     */
    public int getSavedEsp() {
        requireRingSwitch();
        return bus.readWord(eipOffset() + 12);
    }

    /**
     * Replaces the user stack pointer saved for a ring switch.
     *
     * @param esp the new user stack pointer
     * @throws IllegalStateException without a ring switch
     */
    public void setSavedEsp(int esp) {
        requireRingSwitch();
        bus.writeWord(eipOffset() + 12, esp);
    }

    /**
     * Reads the user stack segment saved for a ring switch. Teneon T386-SX has
     * no {@code ss} register, so the value is always the user
     * pseudo-selector.
     *
     * @return the user stack segment saved on a ring switch
     * @throws IllegalStateException without a ring switch
     */
    public int getSavedSs() {
        requireRingSwitch();
        return bus.readWord(eipOffset() + 16);
    }

    /**
     * Replaces the user stack segment saved for a ring switch.
     *
     * @param ss the new user stack segment value
     * @throws IllegalStateException without a ring switch
     */
    public void setSavedSs(int ss) {
        requireRingSwitch();
        bus.writeWord(eipOffset() + 16, ss);
    }

    /**
     * Returns the {@code esp} a same-ring delivery resumes with: the
     * frame base plus the whole frame, including the error code when
     * the vector carries one. This is the Java-delivery equivalent of
     * a guest handler that discarded the error code and executed
     * {@code iret}.
     *
     * @return the stack pointer behind the frame
     * @throws IllegalStateException on a ring switch, where the user
     *            stack pointer comes from {@link #getSavedEsp()}
     */
    public int getEspAfterSameRingFrame() {
        requireSameRing();
        return eipOffset() + 12;
    }

    /**
     * Stores the target user stack pointer for a same-ring frame that
     * is being redirected to a ring-3 process by the kernel's context
     * switch (issue #197). The value is written directly after the
     * eflags field, where a ring-switch frame would store savedEsp.
     * {@link #getTargetEsp()} reads it back during restore.
     *
     * @param esp the target process's user stack pointer
     * @throws IllegalStateException on a ring switch frame, where
     *            {@link #setSavedEsp(int)} applies instead
     */
    public void setTargetEsp(int esp) {
        requireSameRing();
        bus.writeWord(eipOffset() + 12, esp);
    }

    /**
     * Returns the target user stack pointer for a frame whose code
     * selector has been normalized to USER_CS by the kernel's context
     * switch. On a ring-switch frame this is {@link #getSavedEsp()};
     * on a same-ring frame it is the value written by
     * {@link #setTargetEsp(int)}.
     *
     * @return the user stack pointer to resume with
     */
    public int getTargetEsp() {
        if (ringSwitch) {
            return getSavedEsp();
        }
        return bus.readWord(eipOffset() + 12);
    }

    private int eipOffset() {
        return base + (hasErrorCode() ? 4 : 0);
    }

    private int errorCodeOffset() {
        return base;
    }

    private void requireSameRing() {
        if (ringSwitch) {
            throw new IllegalStateException("ring switch, vector " + vector);
        }
    }

    private void requireErrorCode() {
        if (!hasErrorCode()) {
            throw new IllegalStateException("vector " + vector
                    + " has no error code");
        }
    }

    private void requireRingSwitch() {
        if (!ringSwitch) {
            throw new IllegalStateException("no ring switch, vector " + vector);
        }
    }
}