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
package pub.source.sysomat.kernel;

/**
 * The page-replacement strategy of the Java page-fault handler. FIFO is
 * deliberately the only Java strategy: LRU and Clock are exercises for a
 * guest {@code page_victim} implementation in SysC, not selectable Java
 * alternatives (AGENTS.md section 3.3).
 *
 * <p>The type remains in the public API and snapshot format for
 * compatibility. Snapshot readers accept the legacy names {@code LRU} and
 * {@code CLOCK} and migrate them to {@link #FIFO}.</p>
 */
public enum ReplacementStrategy {

    /**
     * First in, first out: evicts the page that has been loaded longest.
     * A hit does not change the eviction order. A failed or invalid guest
     * victim choice also uses this order.
     */
    FIFO
}
