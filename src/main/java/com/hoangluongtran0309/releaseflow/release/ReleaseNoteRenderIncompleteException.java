package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

/**
 * A text the note uses has no answer, so rendering or translating again cannot complete it: under
 * the translations the release was published with, or, translated again, under today's Project
 * context and glossary.
 */
public class ReleaseNoteRenderIncompleteException extends LocalizedException {

    public ReleaseNoteRenderIncompleteException(int missingTexts, boolean translated) {
        super(translated ? "error.release_note_render_incomplete.translated" : "error.release_note_render_incomplete",
                missingTexts);
    }
}
