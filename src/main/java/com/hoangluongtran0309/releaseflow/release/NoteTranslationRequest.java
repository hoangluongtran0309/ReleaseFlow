package com.hoangluongtran0309.releaseflow.release;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * A request to send a published note's missing texts to DeepL (ADR-0046, amended 2026-12-13),
 * with the character count the person was shown. A larger count now is refused; a smaller one
 * goes ahead.
 */
public class NoteTranslationRequest {

    @NotNull(message = "{validation.noteTranslation.charactersRequired}")
    @Min(value = 0, message = "{validation.noteTranslation.charactersRequired}")
    private Integer characters;

    public Integer getCharacters() {
        return characters;
    }

    public void setCharacters(Integer characters) {
        this.characters = characters;
    }
}
