package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.audience.MarkdownHtml;
import com.hoangluongtran0309.releaseflow.translation.GlossaryUse;
import com.hoangluongtran0309.releaseflow.translation.TranslationState;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One audience's stored note in one language. {@code autoRerender} is true while the
 * note still follows its template, and false once a person has edited it.
 * {@code translationStatus} is READY once every translation it needs is in; until then
 * it shows the untranslated text. {@code glossaryStatus} says what those translations did
 * with the Organization's glossary, with {@code glossaryReason} when it was not applied.
 * {@code revision} is the note's latest revision (ADR-0046): 1 until a published note is
 * corrected, and then the content, glossary, and update time are that revision's.
 * {@code updatedAt} is when the text last changed, and {@code lastEditedAt} when a person last
 * edited it (ADR-0047): null when nobody did, and on a note edited before V42 whose release was
 * already published. {@code foreignWords} lists the words its translations may have left in
 * another language, for reviewers only and never sent anywhere (ADR-0036, amended 2026-12-22):
 * null when not checked, as in a language other than Vietnamese or on a note a person wrote.
 */
public record AudienceNoteView(
        UUID id,
        UUID audienceId,
        String audienceCode,
        String audienceName,
        String language,
        String content,
        boolean autoRerender,
        String lastEditorName,
        Instant lastEditedAt,
        Instant updatedAt,
        TranslationState.Status translationStatus,
        GlossaryUse.Status glossaryStatus,
        String glossaryReason,
        // The texts behind the note, and those translated without the glossary (ADR-0036,
        // amended 2026-11-30); null when not counted.
        Integer glossaryTexts,
        Integer glossaryTextsWithoutGlossary,
        List<String> foreignWords,
        int revision
) {

    /** The content as HTML that is safe to insert into a page. */
    public String html() {
        return MarkdownHtml.render(content);
    }
}
