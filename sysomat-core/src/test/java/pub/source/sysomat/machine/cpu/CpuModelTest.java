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

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Tests for the processor family and model naming metadata. */
class CpuModelTest {

    @Test
    void currentModelUsesTheTeneonNamingScheme() {
        assertEquals("Teneon", CpuModel.FAMILY);
        assertEquals("T386-SX", CpuModel.MODEL);
        assertEquals("Teneon T386-SX", CpuModel.CPU_MODEL);
    }
}
