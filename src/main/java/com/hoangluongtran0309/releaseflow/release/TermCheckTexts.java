package com.hoangluongtran0309.releaseflow.release;

import java.util.List;
import java.util.UUID;

/**
 * What a term check of one language would send: the texts in the order they are sent, and nothing
 * left out unnoticed (ADR-0049, amended 2027-01-01).
 *
 * @param excludedNotes the audiences whose note a person wrote or edited, so it is no translation
 * @param byTemplateOnly how many of the texts sent the note was not found to hold, though its
 *     template prints them; anything but zero means the first test missed something
 */
record TermCheckTexts(
        String sourceLanguage,
        String targetLanguage,
        List<TermCheckText> texts,
        List<LeftOut> leftOut,
        List<String> excludedNotes,
        int byTemplateOnly
) {

    /** Why a text of a change, or the release's summary, is not sent. */
    public enum Reason {
        /** No included note has the change. */
        NOT_IN_A_NOTE,
        /** The notes that have the change do not print this field for it. */
        NOT_PRINTED,
        /** A note prints it, but no stored translation exists, so the note has it in its own language. */
        NOT_TRANSLATED,
        /** It was written in another language than the texts a check compares. */
        OTHER_SOURCE_LANGUAGE
    }

    /**
     * One text that is not sent, by its change and field; the release's own summary has no change.
     *
     * @param field the summary field, or {@code narrative.<audience code>} or {@code headline.<audience code>}
     */
    public record LeftOut(UUID changeId, String reference, String title, String field, Reason reason) {

        /** The field without its audience, which names its label on the page. */
        public String fieldName() {
            int dot = field.indexOf('.');
            return dot < 0 ? field : field.substring(0, dot);
        }

        /** The code of the audience the text was written for, or an empty string. */
        public String audience() {
            int dot = field.indexOf('.');
            return dot < 0 ? "" : field.substring(dot + 1);
        }
    }
}
