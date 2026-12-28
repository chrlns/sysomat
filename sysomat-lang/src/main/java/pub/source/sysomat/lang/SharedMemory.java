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
package pub.source.sysomat.lang;

import pub.source.sysomat.machine.mmu.Mmu;

/** The fixed user-shared page used by synchronization programs. */
public final class SharedMemory {

    /** Virtual address of the shared page in every participating process. */
    public static final int VIRTUAL_ADDRESS = 0xD0000000;
    /** Maximum size of the initial shared segment. */
    public static final int MAX_BYTES = Mmu.PAGE_SIZE;

    private SharedMemory() {
    }
}
