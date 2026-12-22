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
/**
 * IDT, exceptions and interrupts of the Teneon T386-SX profile
 * (AGENTS.md section 4.3).
 *
 * <p>The IDT holds 256 entries of 8 bytes each: a 4-byte handler address
 * and 4 flag bytes (bit 0 = present, bits 1-2 = DPL). Vectors 0-31 are
 * exceptions, 32-47 are device interrupts (vector 32 is the timer) and
 * 0x80 is the syscall gate with DPL 3. Every delivery builds a trap
 * frame and clears IF; {@code iret} restores {@code eflags}.
 *
 * <p>The CPU-side delivery, trap frames and Java-side handler
 * registration currently live in the {@code cpu} subpackage.
 */
package pub.source.sysomat.machine.interrupts;
