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
 * SysC compiler frontend for the stage 1 language (AGENTS.md
 * section 5): lexer, recursive-descent parser, semantic analysis
 * and code generator. Turns SysC source text into an analyzed AST
 * ({@link pub.source.sysomat.lang.sysc.SyscUnit}) and into Teneon T386-SX
 * assembler source text.
 */
package pub.source.sysomat.lang.sysc;
