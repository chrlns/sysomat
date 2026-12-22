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

/**
 * Naming metadata for the simulated processor family and its current model.
 * The complete display name has one source of truth so user interfaces and
 * developer documentation can use the same Teneon model identifier.
 */
public final class CpuModel {

    /** The processor family name. */
    public static final String FAMILY = "Teneon";

    /** The currently implemented model number and variant suffix. */
    public static final String MODEL = "T386-SX";

    /** The complete user-visible name of the simulated processor. */
    public static final String CPU_MODEL = FAMILY + " " + MODEL;

    private CpuModel() {
    }
}
