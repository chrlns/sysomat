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

import pub.source.sysomat.lang.AssemblerException;
import pub.source.sysomat.lang.sysc.SyscException;

/** Adds localized summaries while preserving compiler technical details. */
final class ExceptionMessages {

    private ExceptionMessages() {
    }

    /**
     * Returns the detail text used by an editor build dialog. Existing
     * localized validation messages remain unchanged; compiler failures get
     * a localized summary in front of their original technical detail.
     */
    static String buildDetail(ProgramBuildException error, Messages messages) {
        if (error == null || messages == null) {
            throw new IllegalArgumentException(
                    "error and messages must not be null");
        }
        String detail = error.getDetail() == null ? "" : error.getDetail();
        String summaryPrefix = messages.get("error.compiler.summary", "");
        if (hasCompilerCause(error) && !detail.startsWith(summaryPrefix)) {
            return messages.get("error.compiler.summary", detail);
        }
        return detail;
    }

    /** Describes a runtime error without discarding its technical detail. */
    static String describe(Throwable error, Messages messages) {
        if (messages == null) {
            throw new IllegalArgumentException("messages must not be null");
        }
        String detail = "";
        if (error != null) {
            detail = error.getMessage() == null ? error.toString()
                    : error.getMessage();
        }
        String key = hasCompilerCause(error)
                ? "error.compiler.summary" : "error.general.summary";
        return messages.get(key, detail);
    }

    private static boolean hasCompilerCause(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof AssemblerException
                    || current instanceof SyscException) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return false;
    }
}
