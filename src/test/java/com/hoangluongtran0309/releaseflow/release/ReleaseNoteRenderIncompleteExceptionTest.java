package com.hoangluongtran0309.releaseflow.release;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReleaseNoteRenderIncompleteExceptionTest {

    @Test
    void rendersAgainWithItsOwnDetail() {
        ReleaseNoteRenderIncompleteException exception = ReleaseNoteRenderIncompleteException.rendered(2);

        assertThat(exception.messageKey()).isEqualTo("error.release_note_render_incomplete");
        assertThat(exception.arguments()).containsExactly(2);
    }

    @Test
    void translatedAgainNamesWhatThePageOffersForTheTranslation() {
        assertThat(ReleaseNoteRenderIncompleteException.translated(3, NoteTranslation.NONE).messageKey())
                .isEqualTo("error.release_note_render_incomplete.translated");
        assertThat(ReleaseNoteRenderIncompleteException.translated(3, NoteTranslation.FAILED).messageKey())
                .isEqualTo("error.release_note_render_incomplete.translated.failed");
        assertThat(ReleaseNoteRenderIncompleteException.translated(3, NoteTranslation.PENDING).messageKey())
                .isEqualTo("error.release_note_render_incomplete.translated.pending");
        // A ready translation leaves nothing missing; were it to, sending is what would fill it.
        assertThat(ReleaseNoteRenderIncompleteException.translated(3, NoteTranslation.READY).messageKey())
                .isEqualTo("error.release_note_render_incomplete.translated");
        assertThat(ReleaseNoteRenderIncompleteException.translated(3, null).messageKey())
                .isEqualTo("error.release_note_render_incomplete.translated");
        assertThat(ReleaseNoteRenderIncompleteException.translated(3, NoteTranslation.FAILED).arguments())
                .containsExactly(3);
    }
}
