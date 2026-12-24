package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.OutputLanguageService;
import com.hoangluongtran0309.releaseflow.change.AudienceNarrative;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.change.NeutralSummary;
import com.hoangluongtran0309.releaseflow.translation.CurrentTranslation;
import com.hoangluongtran0309.releaseflow.translation.ForeignWords;
import com.hoangluongtran0309.releaseflow.translation.GlossaryUse;
import com.hoangluongtran0309.releaseflow.translation.MissingTranslation;
import com.hoangluongtran0309.releaseflow.translation.PublishedTranslation;
import com.hoangluongtran0309.releaseflow.translation.TranslationService;
import com.hoangluongtran0309.releaseflow.translation.TranslationState;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Puts a release's changes, and its own summary, into one note language. A change whose
 * summary is in another language uses its translation once that is ready, and its own
 * text until then; so does the release's summary, which a person wrote in the
 * Organization's output language. The note is only as ready as the least ready of them,
 * and says what their translations did with the glossary only as all of them did it.
 * Only the database is touched, so this is safe inside the transaction that approves a
 * release.
 */
@Component
class ReleaseNoteWriter {

    static final String WHAT_CHANGED = "whatChanged";
    static final String WHY_CHANGED = "whyChanged";
    static final String TECHNICAL_DETAIL = "technicalDetail";
    static final String MIGRATION_STEP = "migrationStep";
    static final String LIMITATIONS = "limitations";
    static final String NARRATIVE = "narrative.";
    static final String HEADLINE = "headline.";
    static final String RELEASE_SUMMARY = "releaseSummary";

    private final TranslationService translationService;
    private final OutputLanguageService outputLanguageService;

    ReleaseNoteWriter(TranslationService translationService, OutputLanguageService outputLanguageService) {
        this.translationService = translationService;
        this.outputLanguageService = outputLanguageService;
    }

    /**
     * What rendering a release's notes again into this language would send to the translation
     * provider, with {@code summary} as the release's summary (ADR-0047): the characters of its
     * changes' texts and of the summary, each counted as {@link #localize} would ensure them,
     * without writing anything or calling the provider.
     */
    Characters charactersToSend(Release release, String summary, List<ChangeView> changes, String language,
                                Set<String> untranslated) {
        Set<MissingTranslation> missing = new HashSet<>();
        for (ChangeView change : changes) {
            if (change.neutralSummary() == null || change.contentLanguage() == null) {
                continue;
            }
            missing.addAll(translationService.textsToSend(release.getOrganizationId(), release.getProjectId(),
                    change.id(), change.contentLanguage(), language, texts(change, untranslated)));
        }
        boolean retranslatesChanges = !missing.isEmpty();
        if (summary != null && !summary.isBlank()) {
            String sourceLanguage = outputLanguageService.outputLanguage(release.getOrganizationId()).tag();
            missing.addAll(translationService.textsToSendForRelease(release.getOrganizationId(),
                    release.getProjectId(), release.getId(), sourceLanguage, language, Map.of(RELEASE_SUMMARY, summary)));
        }
        return new Characters(MissingTranslation.characters(missing), retranslatesChanges);
    }

    /**
     * What a person's retry of this language's translations would send (ADR-0036, amended
     * 2026-11-30): each distinct text once, counted as {@link #charactersToSend} counts, without
     * writing anything or calling the provider.
     */
    int charactersToRetry(Release release, List<ChangeView> changes, String language, Set<String> untranslated) {
        Set<MissingTranslation> missing = new HashSet<>();
        for (ChangeView change : changes) {
            if (change.neutralSummary() == null || change.contentLanguage() == null) {
                continue;
            }
            missing.addAll(translationService.textsToRetry(release.getOrganizationId(), release.getProjectId(),
                    change.id(), change.contentLanguage(), language, texts(change, untranslated)));
        }
        String summary = release.getSummary();
        if (summary != null && !summary.isBlank()) {
            String sourceLanguage = outputLanguageService.outputLanguage(release.getOrganizationId()).tag();
            missing.addAll(translationService.textsToRetryForRelease(release.getOrganizationId(),
                    release.getProjectId(), release.getId(), sourceLanguage, language, Map.of(RELEASE_SUMMARY, summary)));
        }
        return MissingTranslation.characters(missing);
    }

    record Characters(int total, boolean retranslatesChanges) {
    }

    /**
     * @param retry whether to start failed translations over first
     * @param untranslated the audience codes whose narratives no note of this release needs:
     *                     the retired audiences it has no note for (ADR-0044); empty when none
     *                     is retired, so the texts are what they always were
     */
    Localized localize(Release release, List<ChangeView> changes, String language, boolean retry,
                       Set<String> untranslated) {
        List<ChangeView> localized = new ArrayList<>(changes.size());
        TranslationState.Status status = TranslationState.Status.READY;
        List<GlossaryUse> glossary = new ArrayList<>();
        ForeignWordFinder foreignWords = new ForeignWordFinder(release.getOrganizationId(), language);
        for (ChangeView change : changes) {
            NeutralSummary summary = change.neutralSummary();
            if (summary == null || change.contentLanguage() == null) {
                // Without a summary a change reads as its pull request title, which is not translated.
                localized.add(change);
                continue;
            }
            Map<String, String> texts = texts(change, untranslated);
            TranslationState state = retry
                    ? translationService.retry(release.getOrganizationId(), release.getProjectId(), change.id(),
                    change.contentLanguage(), language, texts)
                    : translationService.ensure(release.getOrganizationId(), release.getProjectId(), change.id(),
                    change.contentLanguage(), language, texts);
            glossary.add(state.glossary());
            // A text still waiting for its translation is shown in its own language, which lists nothing.
            foreignWords.add(change.contentLanguage(), texts, state.ready() ? state.texts() : Map.of());
            if (state.ready()) {
                localized.add(translated(change, state.texts(), language));
            } else {
                localized.add(change);
                status = worse(status, state.status());
            }
        }
        String summary = release.getSummary();
        if (summary != null && !summary.isBlank()) {
            String sourceLanguage = outputLanguageService.outputLanguage(release.getOrganizationId()).tag();
            Map<String, String> texts = Map.of(RELEASE_SUMMARY, summary);
            TranslationState state = retry
                    ? translationService.retryForRelease(release.getOrganizationId(), release.getProjectId(),
                    release.getId(), sourceLanguage, language, texts)
                    : translationService.ensureForRelease(release.getOrganizationId(), release.getProjectId(),
                    release.getId(), sourceLanguage, language, texts);
            glossary.add(state.glossary());
            foreignWords.add(sourceLanguage, texts, state.ready() ? state.texts() : Map.of());
            if (state.ready()) {
                summary = state.texts().get(RELEASE_SUMMARY);
            } else {
                status = worse(status, state.status());
            }
        }
        return new Localized(localized, summary, status, GlossaryUse.combine(glossary), foreignWords.found());
    }

    /**
     * A published release's changes and summary in one note's language, for rendering that note
     * again (ADR-0046, amended 2026-11-20): each text the note uses, its summary fields and its
     * own audience's headline and narrative, as the release was published with it. Nothing is
     * asked of a provider and no job is created; a text with no answer stays in its own
     * language and is counted.
     */
    Published localizePublished(Release release, List<ChangeView> changes, String language, String audienceCode) {
        List<ChangeView> localized = new ArrayList<>(changes.size());
        List<GlossaryUse> glossary = new ArrayList<>();
        int missingTexts = 0;
        Set<MissingTranslation> missing = new HashSet<>();
        ForeignWordFinder foreignWords = new ForeignWordFinder(release.getOrganizationId(), language);
        for (ChangeView change : changes) {
            NeutralSummary summary = change.neutralSummary();
            if (summary == null || change.contentLanguage() == null) {
                localized.add(change);
                continue;
            }
            Map<String, String> texts = textsFor(change, audienceCode);
            PublishedTranslation found = translationService.published(release.getOrganizationId(), change.id(),
                    change.contentLanguage(), language, texts, release.getPublishedAt());
            foreignWords.add(change.contentLanguage(), texts, found.texts());
            glossary.add(found.glossary());
            missingTexts += found.missing().size();
            missing.addAll(found.missingTranslations());
            localized.add(translated(change, found.texts(), language));
        }
        String summary = release.getSummary();
        if (summary != null && !summary.isBlank()) {
            String sourceLanguage = outputLanguageService.outputLanguage(release.getOrganizationId()).tag();
            Map<String, String> texts = Map.of(RELEASE_SUMMARY, summary);
            PublishedTranslation found = translationService.publishedForRelease(release.getOrganizationId(),
                    release.getId(), sourceLanguage, language, texts, release.getPublishedAt());
            foreignWords.add(sourceLanguage, texts, found.texts());
            glossary.add(found.glossary());
            missingTexts += found.missing().size();
            missing.addAll(found.missingTranslations());
            summary = found.texts().get(RELEASE_SUMMARY);
        }
        return new Published(localized, summary, missingTexts, MissingTranslation.characters(missing),
                GlossaryUse.combine(glossary), foreignWords.found());
    }

    /**
     * A published release's changes and summary in one note's language as they translate today,
     * for translating that note again (ADR-0046, amended 2026-12-13): each text the note uses
     * under the Project's context and the pair's glossary version as they are now. Nothing is
     * asked of a provider and no job is created; a text with no answer stays in its own language
     * and is counted, and {@code characters} is what {@link #translateAgain} would send.
     */
    Current localizeCurrent(Release release, List<ChangeView> changes, String language, String audienceCode) {
        List<ChangeView> localized = new ArrayList<>(changes.size());
        List<GlossaryUse> glossary = new ArrayList<>();
        List<CurrentTranslation> found = new ArrayList<>();
        ForeignWordFinder foreignWords = new ForeignWordFinder(release.getOrganizationId(), language);
        for (ChangeView change : changes) {
            if (change.neutralSummary() == null || change.contentLanguage() == null) {
                localized.add(change);
                continue;
            }
            Map<String, String> texts = textsFor(change, audienceCode);
            CurrentTranslation current = translationService.current(release.getOrganizationId(),
                    release.getProjectId(), change.id(), change.contentLanguage(), language, texts);
            foreignWords.add(change.contentLanguage(), texts, current.texts());
            found.add(current);
            glossary.add(current.glossary());
            localized.add(translated(change, current.texts(), language));
        }
        String summary = release.getSummary();
        if (summary != null && !summary.isBlank()) {
            Map<String, String> texts = Map.of(RELEASE_SUMMARY, summary);
            CurrentTranslation current = translationService.currentForRelease(release.getOrganizationId(),
                    release.getProjectId(), release.getId(), summaryLanguage(release), language, texts);
            foreignWords.add(summaryLanguage(release), texts, current.texts());
            found.add(current);
            glossary.add(current.glossary());
            summary = current.texts().get(RELEASE_SUMMARY);
        }
        int missingTexts = 0;
        Set<MissingTranslation> missing = new HashSet<>();
        Set<MissingTranslation> toSend = new HashSet<>();
        boolean pending = false;
        boolean failed = false;
        for (CurrentTranslation current : found) {
            missingTexts += current.missing().size();
            missing.addAll(current.missingTranslations());
            toSend.addAll(current.toSend());
            if (!current.complete()) {
                pending |= current.job() == CurrentTranslation.Job.PENDING;
                failed |= current.job() == CurrentTranslation.Job.FAILED;
            }
        }
        // A failure needs a person, so it outranks a translation still on its way.
        NoteTranslation translation = missingTexts == 0 ? NoteTranslation.READY
                : failed ? NoteTranslation.FAILED : pending ? NoteTranslation.PENDING : NoteTranslation.NONE;
        return new Current(localized, summary, missingTexts, MissingTranslation.characters(missing),
                MissingTranslation.characters(toSend), translation, GlossaryUse.combine(glossary), foreignWords.found());
    }

    /**
     * Sends DeepL, through the queue, the texts of one note that {@link #localizeCurrent} found
     * no answer for: one job per change, or the release for its summary, with only that
     * subject's texts for this note. A failed job is retried; nothing else is touched.
     */
    void translateAgain(Release release, List<ChangeView> changes, String language, String audienceCode) {
        for (ChangeView change : changes) {
            if (change.neutralSummary() == null || change.contentLanguage() == null) {
                continue;
            }
            Map<String, String> texts = textsFor(change, audienceCode);
            if (!translationService.current(release.getOrganizationId(), release.getProjectId(), change.id(),
                    change.contentLanguage(), language, texts).complete()) {
                translationService.translateAgain(release.getOrganizationId(), release.getProjectId(), change.id(),
                        change.contentLanguage(), language, texts);
            }
        }
        String summary = release.getSummary();
        if (summary != null && !summary.isBlank()) {
            Map<String, String> texts = Map.of(RELEASE_SUMMARY, summary);
            if (!translationService.currentForRelease(release.getOrganizationId(), release.getProjectId(),
                    release.getId(), summaryLanguage(release), language, texts).complete()) {
                translationService.translateAgainForRelease(release.getOrganizationId(), release.getProjectId(),
                        release.getId(), summaryLanguage(release), language, texts);
            }
        }
    }

    boolean translates() {
        return translationService.isEnabled();
    }

    private String summaryLanguage(Release release) {
        return outputLanguageService.outputLanguage(release.getOrganizationId()).tag();
    }

    // The texts one audience's note uses: the summary fields, and that audience's own headline
    // and narrative. Another audience's are not this note's, so none of them is looked for.
    private static Map<String, String> textsFor(ChangeView change, String audienceCode) {
        Map<String, String> texts = texts(change);
        texts.keySet().removeIf(key -> (key.startsWith(NARRATIVE) || key.startsWith(HEADLINE))
                && !key.equals(NARRATIVE + audienceCode) && !key.equals(HEADLINE + audienceCode));
        return texts;
    }

    static Map<String, String> texts(ChangeView change) {
        return texts(change, Set.of());
    }

    /**
     * The texts of a change that are translated: its summary fields and each active
     * audience's headline and body. With no audience retired, these are every audience's, so
     * the request and its input hash are what they always were.
     */
    static Map<String, String> texts(ChangeView change, Set<String> retired) {
        NeutralSummary summary = change.neutralSummary();
        Map<String, String> texts = new LinkedHashMap<>();
        texts.put(WHAT_CHANGED, summary.whatChanged());
        texts.put(WHY_CHANGED, summary.whyChanged());
        texts.put(TECHNICAL_DETAIL, summary.technicalDetail());
        texts.put(MIGRATION_STEP, summary.migrationStep());
        // Blank texts are never sent, so a summary without limitations hashes as it did before.
        texts.put(LIMITATIONS, summary.limitations());
        change.audienceNarrativeDetails().forEach((code, narrative) -> {
            if (retired.contains(code)) {
                return;
            }
            texts.put(NARRATIVE + code, narrative.body());
            // Blank, so not sent, for a narrative without one: its translation hashes as before.
            texts.put(HEADLINE + code, narrative.headline());
        });
        return texts;
    }

    // Neither the migration kind nor a relevance is text: the translation keeps the source's.
    static ChangeView translated(ChangeView change, Map<String, String> texts, String language) {
        NeutralSummary summary = new NeutralSummary(
                texts.get(WHAT_CHANGED),
                texts.get(WHY_CHANGED),
                texts.get(TECHNICAL_DETAIL),
                texts.get(MIGRATION_STEP),
                change.neutralSummary().migrationKind(),
                texts.getOrDefault(LIMITATIONS, "")
        );
        Map<String, AudienceNarrative> narratives = new LinkedHashMap<>();
        change.audienceNarrativeDetails().forEach((code, narrative) -> narratives.put(code, new AudienceNarrative(
                narrative.relevance(),
                texts.getOrDefault(HEADLINE + code, ""),
                texts.getOrDefault(NARRATIVE + code, "")
        )));
        return change.withContent(summary, narratives, language);
    }

    // A failure needs a person, so it outranks a translation still on its way.
    static TranslationState.Status worse(TranslationState.Status first, TranslationState.Status second) {
        if (first == TranslationState.Status.FAILED || second == TranslationState.Status.FAILED) {
            return TranslationState.Status.FAILED;
        }
        if (first == TranslationState.Status.PENDING || second == TranslationState.Status.PENDING) {
            return TranslationState.Status.PENDING;
        }
        return TranslationState.Status.READY;
    }

    /**
     * A release's changes and summary in one note language, how ready that language is,
     * and what its translations did with the glossary.
     */
    record Localized(List<ChangeView> changes, String summary, TranslationState.Status status, GlossaryUse glossary,
                     NoteForeignWords foreignWords) {
    }

    /**
     * A published release's changes and summary in one note's language, how many of the
     * note's texts had no answer and how long they are, and what the answers found did with
     * the glossary.
     */
    record Published(List<ChangeView> changes, String summary, int missingTexts, int missingCharacters,
                     GlossaryUse glossary, NoteForeignWords foreignWords) {
    }

    /**
     * A published release's changes and summary in one note's language as they translate today:
     * how many of the note's texts have no answer and how long they are, the characters translating
     * again would send now, where its jobs stand, and what the answers did with the glossary.
     */
    record Current(List<ChangeView> changes, String summary, int missingTexts, int missingCharacters, int characters,
                   NoteTranslation translation, GlossaryUse glossary, NoteForeignWords foreignWords) {
    }

    /**
     * Collects, text by text, the words each answer may have left in another language (#112;
     * ADR-0036, amended 2026-12-22): a text with no answer is still in its own language and adds
     * nothing. The glossary is read once per source language, from the database alone.
     */
    private final class ForeignWordFinder {

        private final UUID organizationId;
        private final String language;
        private final Map<String, Optional<ForeignWords>> bySourceLanguage = new HashMap<>();
        private final List<NoteForeignWords.Found> found = new ArrayList<>();
        private boolean checked;

        ForeignWordFinder(UUID organizationId, String language) {
            this.organizationId = organizationId;
            this.language = language;
        }

        void add(String sourceLanguage, Map<String, String> sources, Map<String, String> answers) {
            Optional<ForeignWords> finder = bySourceLanguage.computeIfAbsent(sourceLanguage,
                    source -> translationService.foreignWords(organizationId, source, language));
            if (finder.isEmpty()) {
                return;
            }
            checked = true;
            sources.forEach((key, source) -> {
                String answer = answers.get(key);
                if (source != null && answer != null && !answer.equals(source)) {
                    finder.get().find(source, answer).forEach(word -> found.add(new NoteForeignWords.Found(key, word)));
                }
            });
        }

        NoteForeignWords found() {
            return checked ? new NoteForeignWords(true, found) : NoteForeignWords.NOT_CHECKED;
        }
    }
}
