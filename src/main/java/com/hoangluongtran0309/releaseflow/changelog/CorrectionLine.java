package com.hoangluongtran0309.releaseflow.changelog;

import java.text.MessageFormat;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.ResourceBundle;

/**
 * "Corrected on 15 November 2026: {reason}", in the note's language rather than the
 * reader's (ADR-0046, part 4), and "Corrected: Release 1.4.0", the subject a corrected
 * message starts with (amended 2026-12-13, part 1). Both come from the bundle a note's own
 * labels come from, so a language with no translation of them reads them in English, as it
 * reads those labels. The day is the one in UTC, as a published date is. The reason and the
 * version are returned as written: whoever puts them into a page, a feed, or a message
 * escapes them.
 */
public final class CorrectionLine {

    private static final String BUNDLE = "messages/release-note";

    private CorrectionLine() {
    }

    public static String of(String language, Instant correctedAt, String reason) {
        Locale locale = Locale.forLanguageTag(language);
        ResourceBundle labels = labels(locale);
        String day = DateTimeFormatter.ofPattern(labels.getString("correctedOn.date"), locale)
                .withZone(ZoneOffset.UTC)
                .format(correctedAt);
        return new MessageFormat(labels.getString("correctedOn"), locale).format(new Object[]{day, reason});
    }

    public static String subject(String language, String releaseVersion) {
        Locale locale = Locale.forLanguageTag(language);
        return new MessageFormat(labels(locale).getString("correctedSubject"), locale)
                .format(new Object[]{releaseVersion});
    }

    private static ResourceBundle labels(Locale locale) {
        return ResourceBundle.getBundle(
                BUNDLE,
                locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)
        );
    }
}
