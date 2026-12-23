package com.hoangluongtran0309.releaseflow.release;

import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What one note lists of the words its language's translations found (ADR-0036, amended 2026-12-22). */
class NoteForeignWordsTest {

    @Test
    void nothingCheckedListsNothingNotEvenAnEmptyList() {
        assertThat(NoteForeignWords.NOT_CHECKED.forNote("end_user", "skript")).isNull();
        assertThat(new NoteForeignWords(true, List.of()).forNote("end_user", "skript")).isEmpty();
    }

    @Test
    void aNoteListsTheWordsOfItsOwnTextsAndNoOtherAudiences() {
        NoteForeignWords found = new NoteForeignWords(true, List.of(
                new NoteForeignWords.Found(ReleaseNoteWriter.WHAT_CHANGED, "skript"),
                new NoteForeignWords.Found(ReleaseNoteWriter.NARRATIVE + "end_user", "Werkzeug"),
                new NoteForeignWords.Found(ReleaseNoteWriter.HEADLINE + "developer", "Pipelinen"),
                new NoteForeignWords.Found(ReleaseNoteWriter.RELEASE_SUMMARY, "Kunde")));
        String content = "Kunde. Werkzeug, skript, Pipelinen.";

        assertThat(found.forNote("end_user", content)).containsExactly("Kunde", "Werkzeug", "skript");
        assertThat(found.forNote("developer", content)).containsExactly("Kunde", "skript", "Pipelinen");
    }

    // A change the audience's note leaves out, or a word a person took out, is not listed.
    @Test
    void onlyWhatTheContentHoldsIsListed() {
        NoteForeignWords found = new NoteForeignWords(true, List.of(
                new NoteForeignWords.Found(ReleaseNoteWriter.WHAT_CHANGED, "skript"),
                new NoteForeignWords.Found(ReleaseNoteWriter.WHY_CHANGED, "Kunde")));

        assertThat(found.forNote("end_user", "Các skriptcũ và Kunden.")).isEmpty();
        assertThat(found.forNote("end_user", "Các skript cũ.")).containsExactly("skript");
    }

    @Test
    void eachWordOnceInTheOrderTheContentFirstHoldsItAsTheAnswerWroteIt() {
        String decomposed = Normalizer.normalize("café", Normalizer.Form.NFD);
        NoteForeignWords found = new NoteForeignWords(true, List.of(
                new NoteForeignWords.Found(ReleaseNoteWriter.WHAT_CHANGED, "skript"),
                new NoteForeignWords.Found(ReleaseNoteWriter.WHY_CHANGED, "Skript"),
                new NoteForeignWords.Found(ReleaseNoteWriter.TECHNICAL_DETAIL, decomposed)));

        assertThat(found.forNote("end_user", "café trước. Skript rồi skript.")).containsExactly(decomposed, "Skript");
    }
}
