package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

/**
 * The Organization no longer writes the note's language, so it is not translated again
 * (ADR-0046, amended 2026-12-13); it is corrected by hand only.
 */
public class ReleaseNoteLanguageNotWrittenException extends LocalizedException {

    ReleaseNoteLanguageNotWrittenException(String language) {
        super("error.release_note_language_not_written", language);
    }
}
