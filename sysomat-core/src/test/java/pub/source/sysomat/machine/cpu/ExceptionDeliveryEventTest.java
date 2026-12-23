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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Unit tests for {@link ExceptionDeliveryEvent}. */
class ExceptionDeliveryEventTest {

    @Test
    void describesErrorCodeAndReturnEip() {
        ExceptionDeliveryEvent event = new ExceptionDeliveryEvent(13, 0,
                0x00001000);
        assertEquals(CpuEvent.Kind.EXCEPTION_DELIVERY, event.getKind());
        assertEquals(13, event.getVector());
        assertTrue(event.hasErrorCode());
        assertEquals(0, event.getErrorCode());
        assertEquals(0x00001000, event.getReturnEip());
        assertEquals("exception vector=13 error=00000000 returnEIP=00001000",
                event.describe());
    }

    @Test
    void describesVectorWithoutErrorCode() {
        ExceptionDeliveryEvent event = new ExceptionDeliveryEvent(6, -1,
                0x00001000);
        assertFalse(event.hasErrorCode());
        assertEquals(-1, event.getErrorCode());
        assertEquals("exception vector=6 error=none returnEIP=00001000",
                event.describe());
    }
}
