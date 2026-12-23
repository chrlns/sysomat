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
 * Simulated physical memory, CPU, MMU and devices of the Teneon T386-SX profile
 * (AGENTS.md section 4).
 *
 * <p>The memory access path between CPU and RAM is defined by {@link
 * pub.source.sysomat.machine.MemoryBus} and implemented by {@link
 * pub.source.sysomat.machine.PhysicalMemory}; accesses are observed through
 * {@link pub.source.sysomat.machine.MemoryAccessListener} and reported as
 * {@link pub.source.sysomat.machine.MemoryAccessEvent}s. {@link
 * pub.source.sysomat.machine.EventLog} records the run protocol of
 * every state-relevant step. Processor, MMU, interrupt and device
 * implementations live in the subpackages {@code cpu}, {@code mmu},
 * {@code interrupts} and {@code devices}.
 */
package pub.source.sysomat.machine;
