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
 * TeaVM WasmGC spike (issue #115): a coarse-grained facade around
 * sysomat-core and sysomat-lang that compiles to both the JAVASCRIPT and
 * the WEBASSEMBLY_GC target with TeaVM 0.17.1, plus a minimal browser
 * demo and a Node benchmark harness. Prototype code, deliberately not
 * part of the parent reactor; see docs/teavm-wasm-spike.md.
 */
package pub.source.sysomat.spike;
