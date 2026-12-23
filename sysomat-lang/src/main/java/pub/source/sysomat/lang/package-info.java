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
 * Assembler, disassembler, loader and binary program format of
 * Sys-O-Mat (AGENTS.md sections 4 and 5): the two-pass {@link Assembler}
 * for the Teneon T386-SX assembly language, the {@link Disassembler} for the
 * reverse direction, the {@link BinaryFormat} for portable program
 * images and the {@link Loader} that boots a {@link Program} on the
 * simulated machine.
 */
package pub.source.sysomat.lang;
