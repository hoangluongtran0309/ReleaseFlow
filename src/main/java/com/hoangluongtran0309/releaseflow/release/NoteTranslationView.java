package com.hoangluongtran0309.releaseflow.release;

/**
 * Translating a published note again, once asked for (ADR-0046, amended 2026-12-13): the
 * characters sent to DeepL through the queue, how many of the note's texts still wait for an
 * answer, and where its jobs stand.
 */
public record NoteTranslationView(int characters, int missingTexts, NoteTranslation translation) {
}
