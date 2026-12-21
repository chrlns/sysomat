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
package pub.source.sysomat.kernel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the frame pool of task T3.3: FIFO reuse, pool bounds
 * and the rejection of foreign frames.
 */
class FramePoolTest {

    @Test
    void poolStartsFullyFree() {
        FramePool pool = new FramePool(0x7000, 3);
        assertEquals(3, pool.getCapacity());
        assertEquals(3, pool.getFreeCount());
        assertEquals(List.of(0x7000, 0x8000, 0x9000), pool.getFreeFrames());
    }

    @Test
    void framesAreReusedInFifoOrder() {
        FramePool pool = new FramePool(0x7000, 2);
        assertEquals(0x7000, pool.acquire());
        assertEquals(0x8000, pool.acquire());
        assertEquals(-1, pool.acquire(), "the pool is exhausted");
        assertEquals(0, pool.getFreeCount());
        pool.release(0x7000);
        pool.release(0x8000);
        assertEquals(0x7000, pool.acquire(), "the first released frame goes first");
        assertEquals(0x8000, pool.acquire());
    }

    @Test
    void poolFramesAreRecognised() {
        FramePool pool = new FramePool(0x7000, 2);
        assertTrue(pool.isPoolFrame(0x7000));
        assertTrue(pool.isPoolFrame(0x8000));
        assertFalse(pool.isPoolFrame(0x9000));
        assertFalse(pool.isPoolFrame(0x6000));
        assertFalse(pool.isPoolFrame(0x7001), "not page aligned");
        assertFalse(pool.isPoolFrame(-0x1000));
    }

    @Test
    void foreignAndDoubleReleaseAreRejected() {
        FramePool pool = new FramePool(0x7000, 2);
        assertThrows(IllegalArgumentException.class, () -> pool.release(0x1000));
        pool.release(pool.acquire());
        assertThrows(IllegalArgumentException.class, () -> pool.release(0x7000));
    }

    @Test
    void freeFrameSnapshotIsImmutable() {
        FramePool pool = new FramePool(0x7000, 1);
        List<Integer> free = pool.getFreeFrames();
        assertThrows(UnsupportedOperationException.class, () -> free.add(0x8000));
    }

    @Test
    void lowestAcquisitionIgnoresFifoRotation() {
        FramePool pool = new FramePool(0x7000, 3);
        assertEquals(0x7000, pool.acquire());
        pool.release(0x7000);
        assertEquals(List.of(0x8000, 0x9000, 0x7000), pool.getFreeFrames());
        assertEquals(0x7000, pool.acquireLowest());
        assertEquals(0x8000, pool.acquireLowest());
        assertEquals(0x9000, pool.acquireLowest());
        assertEquals(-1, pool.acquireLowest());
    }

    @Test
    void frameIndicesMapToPhysicalAddresses() {
        FramePool pool = new FramePool(0x7000, 3);
        assertEquals(0x7000, pool.getFrameAddress(0));
        assertEquals(0x9000, pool.getFrameAddress(2));
        assertEquals(0, pool.getFrameIndex(0x7000));
        assertEquals(2, pool.getFrameIndex(0x9000));
        assertEquals(-1, pool.getFrameIndex(0xA000));
        assertThrows(IllegalArgumentException.class,
                () -> pool.getFrameAddress(3));
        assertThrows(IllegalArgumentException.class,
                () -> pool.getFrameAddress(-1));
    }

    @Test
    void stateRoundTripPreservesFifoAndAllocation() {
        FramePool original = new FramePool(0x7000, 3);
        assertEquals(0x7000, original.acquire());
        assertEquals(0x8000, original.acquire());
        original.release(0x7000);

        FramePool restored = new FramePool(0x7000, 3);
        restored.restoreState(original.saveState());

        assertEquals(original.getFreeFrames(), restored.getFreeFrames());
        assertEquals(original.getFreeCount(), restored.getFreeCount());
        assertEquals(0x9000, restored.acquire());
        assertEquals(0x7000, restored.acquire());
        assertEquals(-1, restored.acquire());
    }

    @Test
    void invalidStateIsRejectedWithoutChangingThePool() {
        FramePool pool = new FramePool(0x7000, 2);
        assertThrows(IllegalArgumentException.class,
                () -> pool.restoreState(new byte[] {1, 2, 3}));
        assertEquals(List.of(0x7000, 0x8000), pool.getFreeFrames());
    }

    @Test
    void invalidConstructionIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new FramePool(0x7001, 1));
        assertThrows(IllegalArgumentException.class, () -> new FramePool(-0x1000, 1));
        assertThrows(IllegalArgumentException.class, () -> new FramePool(0x7000, 0));
    }
}