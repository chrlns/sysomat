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

import java.text.MessageFormat;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/**
 * Access to the interface texts of task T7.1 (AGENTS.md section 2.2:
 * every visible string comes from a resource bundle, no hardcoded
 * text). The class is a thin, immutable wrapper around the
 * {@code i18n/messages} bundle of one locale.
 *
 * <p>The supported interface languages are German and English. Any
 * other locale is normalised: a German language tag selects German,
 * everything else selects English, so the interface never falls back
 * to a missing bundle.</p>
 *
 * <p>The class is headless and uses no forbidden API (AGENTS.md
 * section 3.2): it only reads resource bundles and formats strings.</p>
 */
public final class Messages {

    /** Base name of the bundle under {@code src/main/resources}. */
    static final String BUNDLE_NAME = "i18n.messages";

    private final Locale locale;
    private final ResourceBundle bundle;

    private Messages(Locale locale, ResourceBundle bundle) {
        this.locale = locale;
        this.bundle = bundle;
    }

    /**
     * Maps any locale onto the two supported interface languages: a
     * German language tag ({@code de}) selects {@link Locale#GERMAN},
     * every other locale selects {@link Locale#ENGLISH}.
     *
     * @param requested the locale the user or the system prefers
     * @return {@link Locale#GERMAN} or {@link Locale#ENGLISH}, never
     *         {@code null}
     */
    public static Locale normalize(Locale requested) {
        if (requested == null) {
            return Locale.ENGLISH;
        }
        return "de".equals(requested.getLanguage())
                ? Locale.GERMAN : Locale.ENGLISH;
    }

    /**
     * Loads the interface texts of one locale.
     *
     * @param requested the preferred locale, normalised as in
     *        {@link #normalize(Locale)}
     * @return the messages, never {@code null}
     */
    public static Messages forLocale(Locale requested) {
        Locale locale = normalize(requested);
        return new Messages(locale,
                ResourceBundle.getBundle(BUNDLE_NAME, locale));
    }

    /**
     * Loads the interface texts of the JVM default locale
     * (normalised).
     *
     * @return the messages, never {@code null}
     */
    public static Messages forDefaultLocale() {
        return forLocale(Locale.getDefault());
    }

    /**
     * Returns the normalised locale of these messages.
     *
     * @return the normalised locale these messages belong to
     */
    public Locale getLocale() {
        return locale;
    }

    /**
     * Checks whether a key exists in this bundle.
     *
     * @param key the bundle key
     * @return {@code true} if the key exists in this bundle
     */
    public boolean hasKey(String key) {
        return bundle.containsKey(key);
    }

    /**
     * Returns the text of one key without argument substitution.
     *
     * @param key the bundle key
     * @return the text
     * @throws MissingResourceException if the key is absent
     */
    public String get(String key) {
        return bundle.getString(key);
    }

    /**
     * Returns the text of one key with {@link MessageFormat} argument
     * substitution ({@code {0}}, {@code {1}}, ...). Numeric arguments use
     * this instance's interface locale, not the JVM default locale.
     *
     * @param key  the bundle key
     * @param args the substitution arguments
     * @return the formatted text
     * @throws MissingResourceException if the key is absent
     */
    public String get(String key, Object... args) {
        MessageFormat format = new MessageFormat(bundle.getString(key), locale);
        return format.format(args);
    }

    /**
     * Formats a visible decimal with exactly {@code fractionDigits} digits,
     * using the interface locale rather than the JVM default locale.
     *
     * @param value the value to format
     * @param fractionDigits the exact number of fraction digits, non-negative
     * @return the localized decimal without grouping separators
     */
    String formatDecimal(double value, int fractionDigits) {
        if (fractionDigits < 0) {
            throw new IllegalArgumentException(
                    "fractionDigits must not be negative");
        }
        return String.format(locale, "%." + fractionDigits + "f", value);
    }
}
