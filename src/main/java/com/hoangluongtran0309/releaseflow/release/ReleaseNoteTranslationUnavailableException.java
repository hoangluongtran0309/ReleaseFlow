package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

/** No translation provider is configured, so a note cannot be translated again (ADR-0046, amended 2026-12-13). */
public class ReleaseNoteTranslationUnavailableException extends LocalizedException {

    ReleaseNoteTranslationUnavailableException() {
        super("error.release_note_translation_unavailable");
    }
}
