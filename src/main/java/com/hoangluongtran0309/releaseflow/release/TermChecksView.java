package com.hoangluongtran0309.releaseflow.release;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;
import java.util.Locale;

/**
 * A release's term checks: what asking would send, and the latest check of each language its notes
 * are translated into, and the newest result (ADR-0049). {@code aiProvider} and {@code aiModel} are null when no provider
 * is configured, and then nothing can be asked. A release that is not approved or published has no
 * language here.
 */
public record TermChecksView(
        String aiProvider,
        String aiModel,
        @JsonIgnore String providerLabel,
        int maxInputTokens,
        int maxOutputTokens,
        List<Language> languages
) {

    /** What asking in one language would send now, the latest check, and the newest result. */
    public record Language(
            String language,
            // Whether every note in the language is ready; until then nothing is estimated.
            boolean ready,
            int textCount,
            int estimatedTokens,
            // Texts sent though the note was not found to hold them; zero unless something was missed.
            int textsByTemplateOnly,
            List<TermCheckTexts.LeftOut> textsNotSent,
            // The audiences whose note a person wrote or edited, so it is no translation.
            List<String> notesNotIncluded,
            TermCheckView latest,
            // The newest check that succeeded: the latest one, or an earlier one while that runs or once it failed.
            TermCheckView result
    ) {

        /** The language's name as a sentence in the reader's language writes it: Vietnamese, or tiếng Việt. */
        public String languageName(Locale reader) {
            String name = Locale.forLanguageTag(language).getDisplayName(reader);
            return "vi".equals(reader.getLanguage()) && !name.isEmpty()
                    ? name.substring(0, 1).toLowerCase(reader) + name.substring(1)
                    : name;
        }

        /** The texts a check should have compared and could not. */
        @JsonIgnore
        public List<TermCheckTexts.LeftOut> untranslated() {
            return textsNotSent.stream().filter(Language::needsALook).toList();
        }

        /** The texts left out because no note prints them. */
        @JsonIgnore
        public List<TermCheckTexts.LeftOut> unprinted() {
            return textsNotSent.stream().filter(text -> !needsALook(text)).toList();
        }

        private static boolean needsALook(TermCheckTexts.LeftOut text) {
            return text.reason() == TermCheckTexts.Reason.NOT_TRANSLATED
                    || text.reason() == TermCheckTexts.Reason.OTHER_SOURCE_LANGUAGE;
        }
    }

    @JsonIgnore
    public boolean available() {
        return aiProvider != null;
    }

    /** Whether the page has anything to say: a check to offer, or one to show. */
    @JsonIgnore
    public boolean shown() {
        return languages.stream().anyMatch(language -> available() || language.latest() != null);
    }

    /** DeepSeek does not say whether its output limit includes reasoning. */
    @JsonIgnore
    public boolean reasoningMayExceedLimit() {
        return "deepseek".equals(aiProvider);
    }
}
