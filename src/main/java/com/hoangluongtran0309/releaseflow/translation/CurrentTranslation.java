package com.hoangluongtran0309.releaseflow.translation;

import java.util.Map;
import java.util.Set;

/**
 * Texts as they translate under today's Project context and the pair's current glossary
 * version, for translating a published note again (ADR-0046, amended 2026-12-13): the job made
 * for exactly these texts when it succeeded, or else each text found in the cache, repaired as
 * ADR-0040 repairs any answer. A text with no answer keeps its own language and is counted.
 * Nothing was written and nothing was asked of a provider.
 *
 * @param texts       the given texts, each found one replaced by its translation
 * @param missing     the keys of the non-blank texts with no answer under today's key
 * @param missingTranslations the distinct translations those fields lack
 * @param toSend      the distinct texts translating again would send DeepL now: those a new job
 *                    sends, or a failed job's retry sends; none while a job waits
 * @param job         where the job for these texts stands
 * @param glossary    what the answers did with the glossary
 */
public record CurrentTranslation(Map<String, String> texts, Set<String> missing,
                                 Set<MissingTranslation> missingTranslations, Set<MissingTranslation> toSend,
                                 Job job, GlossaryUse glossary) {

    public enum Job {
        NONE,
        PENDING,
        FAILED,
        SUCCEEDED
    }

    public CurrentTranslation {
        texts = Map.copyOf(texts);
        missing = Set.copyOf(missing);
        missingTranslations = Set.copyOf(missingTranslations);
        toSend = Set.copyOf(toSend);
    }

    public boolean complete() {
        return missing.isEmpty();
    }
}
