package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.audience.AudienceService;
import com.hoangluongtran0309.releaseflow.release.AudienceNoteView;
import com.hoangluongtran0309.releaseflow.release.ReleaseAccess;
import com.hoangluongtran0309.releaseflow.translation.TranslationState;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The note a run would carry and the reasons its worker would skip or fail before delivery. */
@Component
class NoteDelivery {

    private final AudienceService audiences;
    private final ReleaseAccess releases;

    NoteDelivery(AudienceService audiences, ReleaseAccess releases) {
        this.audiences = audiences;
        this.releases = releases;
    }

    record Target(UUID audienceId, String language) {
        Optional<AudienceNoteView> noteIn(List<AudienceNoteView> notes) {
            return notes.stream()
                    .filter(note -> audienceId.equals(note.audienceId()) && language.equals(note.language()))
                    .findFirst();
        }
    }

    static boolean ready(AudienceNoteView note) {
        return note.translationStatus() == TranslationState.Status.READY;
    }

    /**
     * {@code correcting} is whether the delivery replaces one the destination holds: a
     * correction's, never a first delivery's, even in a correction run.
     */
    Optional<ActionResult> check(UUID organizationId, UUID releaseId, Target target, boolean hasReadyNote,
                                 boolean correcting) {
        if (audiences.isRetired(organizationId, target.audienceId())) {
            return Optional.of(ActionResult.skipped(ActionResult.AUDIENCE_RETIRED));
        }
        if (!hasReadyNote) {
            return Optional.of(ActionResult.failed(ActionResult.NOTE_MISSING));
        }
        // A correction replaces text already delivered. Every other delivery, a first delivery
        // from a correction run included, respects a person's latest text and uses the digest's
        // relevance rule for a note that follows its template.
        if (!correcting
                && releases.hasNothingFor(organizationId, releaseId, target.audienceId(), target.language())) {
            return Optional.of(ActionResult.skipped(ActionResult.NOTHING_FOR_AUDIENCE));
        }
        return Optional.empty();
    }
}
