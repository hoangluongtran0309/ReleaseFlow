package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

/**
 * A text the note uses has no answer, so rendering or translating again cannot complete it: under
 * the translations the release was published with, or, translated again, under today's Project
 * context and glossary.
 */
public class ReleaseNoteRenderIncompleteException extends LocalizedException {

    private ReleaseNoteRenderIncompleteException(String key, int missingTexts) {
        super(key, missingTexts);
    }

    /** Rendered again: the texts have no answer the release was published with. */
    static ReleaseNoteRenderIncompleteException rendered(int missingTexts) {
        return new ReleaseNoteRenderIncompleteException("error.release_note_render_incomplete", missingTexts);
    }

    /**
     * Translated again: what a person does next depends on the texts' translation, and the
     * detail names the very button the correction page shows for it.
     */
    static ReleaseNoteRenderIncompleteException translated(int missingTexts, NoteTranslation translation) {
        String key = switch (translation == null ? NoteTranslation.NONE : translation) {
            case FAILED -> "error.release_note_render_incomplete.translated.failed";
            case PENDING -> "error.release_note_render_incomplete.translated.pending";
            case NONE, READY -> "error.release_note_render_incomplete.translated";
        };
        return new ReleaseNoteRenderIncompleteException(key, missingTexts);
    }
}
