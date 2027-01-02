package com.hoangluongtran0309.releaseflow.translation;

import java.util.Map;
import java.util.UUID;

/**
 * What a translation job is about: one change's content, or one release's own summary, with its
 * texts by key in the language they were written in. Exactly one of the two IDs is set.
 */
public record TranslatedSubject(UUID changeId, UUID releaseId, String sourceLanguage, Map<String, String> texts) {

    public TranslatedSubject {
        if ((changeId == null) == (releaseId == null)) {
            throw new IllegalArgumentException("A translation is about a change or a release, never both.");
        }
    }

    UUID id() {
        return changeId != null ? changeId : releaseId;
    }
}
