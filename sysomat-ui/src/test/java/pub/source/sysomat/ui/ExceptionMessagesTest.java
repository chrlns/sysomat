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
package pub.source.sysomat.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import pub.source.sysomat.lang.AssemblerException;

/** Tests localized summaries without losing compiler diagnostics. */
class ExceptionMessagesTest {

    @Test
    void compilerDetailIsRetainedVerbatim() {
        AssemblerException cause = new AssemblerException(7,
                AssemblerException.Reason.UNKNOWN_MNEMONIC,
                "unknown mnemonic");
        ProgramBuildException error = new ProgramBuildException(7, 1,
                cause.getMessage(), cause);

        String german = ExceptionMessages.buildDetail(error,
                Messages.forLocale(Locale.GERMAN));
        assertTrue(german.startsWith(
                "Quelltextkompilierung oder Assemblierung fehlgeschlagen."));
        assertTrue(german.endsWith(cause.getMessage()));

        String english = ExceptionMessages.buildDetail(error,
                Messages.forLocale(Locale.ENGLISH));
        assertTrue(english.startsWith("Source compilation or assembly failed."));
        assertTrue(english.endsWith(cause.getMessage()));
    }

    @Test
    void localizedValidationDetailIsNotPrefixedAgain() {
        ProgramBuildException error = new ProgramBuildException(0, 0,
                "bereits lokalisierte Validierung", null);
        assertEquals("bereits lokalisierte Validierung",
                ExceptionMessages.buildDetail(error,
                        Messages.forLocale(Locale.GERMAN)));
    }

    @Test
    void runtimeSummaryKeepsTechnicalDetail() {
        String detail = ExceptionMessages.describe(
                new IOException("disk failure"),
                Messages.forLocale(Locale.GERMAN));
        assertTrue(detail.startsWith("Der Vorgang ist fehlgeschlagen."));
        assertTrue(detail.endsWith("disk failure"));
    }
}
