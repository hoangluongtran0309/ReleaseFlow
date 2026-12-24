package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

/**
 * Translating a note again would send more characters than the person was shown (ADR-0046,
 * amended 2026-12-13). Nothing was sent; the request is made again with {@link #characters()}.
 */
public class ReleaseNoteTranslationGrownException extends LocalizedException {

    private final int characters;

    ReleaseNoteTranslationGrownException(int characters) {
        super("error.release_note_translation_grown", characters);
        this.characters = characters;
    }

    public int characters() {
        return characters;
    }
}
