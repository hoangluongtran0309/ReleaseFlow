package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.translation.GlossaryUse;

import java.time.Instant;
import java.util.List;

/**
 * One revision of a published note (ADR-0046). Revision 1 is the note as published, made by
 * {@code PUBLISHED}, with no reason, the publisher's name as recorded, and the publication
 * time. A later revision says how its text was made, why, and by whom, under the name the
 * person had then. {@code foreignWords} lists the words its translations may have left in another
 * language, for reviewers only (ADR-0036, amended 2026-12-22): null when not checked.
 */
public record ReleaseNoteRevisionView(
        int revision,
        Origin origin,
        String content,
        String reason,
        String authorName,
        Instant createdAt,
        GlossaryUse.Status glossaryStatus,
        String glossaryReason,
        Integer glossaryTexts,
        Integer glossaryTextsWithoutGlossary,
        List<String> foreignWords
) {

    /** How a revision's text was made. */
    public enum Origin {
        PUBLISHED,
        MANUAL,
        RENDERED,
        TRANSLATED
    }
}
