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
 * Headless machine and default operating system of Sys-O-Mat.
 *
 * <p>The core is pure Java and has no Swing, file-system, network, or
 * thread dependency. The UI drives it explicitly: instructions are executed
 * on request, machine state is exchanged as {@code byte[]} snapshots, and
 * logical time is measured in executed instructions and idle ticks rather
 * than wall-clock time.</p>
 *
 * <p>The packages form the following layers:</p>
 * <ul>
 * <li>{@code machine}: physical memory, the Teneon T386-SX CPU, paging and TLB,
 * devices, interrupts, and the ordered event log.</li>
 * <li>{@code kernel}: the default Java operating system, process contexts,
 * the frame pool, page-fault handling, and validated guest upcalls.</li>
 * <li>{@code scheduler}: scheduling policy interfaces and the round-robin
 * policy used by the default kernel.</li>
 * <li>{@code stats}: process timing and machine-wide statistics derived
 * from machine events.</li>
 * </ul>
 *
 * <p>{@code sysomat-lang} builds on this module for assembly, loading, and
 * the SysC compiler. Guest code can replace selected kernel policies through
 * the upcall and interrupt mechanisms documented by those packages; the
 * Java application itself remains isolated from guest faults.</p>
 */
package pub.source.sysomat;
