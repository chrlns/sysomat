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
package pub.source.sysomat.ui;

import java.util.Set;

import pub.source.sysomat.kernel.FramePool;
import pub.source.sysomat.lang.Loader;
import pub.source.sysomat.machine.mmu.Mmu;

/** Shared physical-frame geometry and allocator queries for RAM views. */
final class RamFrameAccounting {

    private RamFrameAccounting() {
    }

    /** @return the number of frame slots, including a trailing partial frame */
    static int frameCount(int ramSize) {
        return (ramSize + Mmu.PAGE_SIZE - 1) / Mmu.PAGE_SIZE;
    }

    /** @return whether the frame contains only the trailing partial RAM area */
    static boolean isPartialFrame(int frame, int ramSize) {
        return frame >= ramSize / Mmu.PAGE_SIZE;
    }

    /** @return whether a full frame belongs to the managed frame pool */
    static boolean isPoolFrame(int frame, int ramSize, FramePool pool) {
        return !isPartialFrame(frame, ramSize) && pool != null
                && pool.isPoolFrame(frame * Mmu.PAGE_SIZE);
    }

    /**
     * Queries allocator state without changing it. A trailing partial
     * frame is reserved because the loader cannot allocate a whole frame
     * from it, even if its bump allocator would report the address free.
     */
    static boolean isFrameFree(Loader loader, FramePool pool,
            Set<Integer> freePoolFrames, int frame, int ramSize) {
        if (isPartialFrame(frame, ramSize)) {
            return false;
        }
        int address = frame * Mmu.PAGE_SIZE;
        if (isPoolFrame(frame, ramSize, pool)) {
            return freePoolFrames.contains(address);
        }
        return loader.isFrameFree(address);
    }
}
