package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.audience.AudienceView;
import com.hoangluongtran0309.releaseflow.change.AudienceNarrative;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.change.Relevance;

/**
 * What one change says to one active audience, beside its evidence on the Review tab (#111):
 * the narrative, or null when the change has none for the audience, the relevance the audience's
 * note reads it with, and whether the change reaches that note at all. Both come from the
 * digest's own rule, so the row says what the note will do.
 */
public record ReleaseNarrativeRow(
        String audienceCode,
        String audienceName,
        AudienceNarrative narrative,
        Relevance relevance,
        boolean inNote
) {

    /** Whether the narrative has words to read: "Not for them" with no text is not counted as one. */
    public boolean written() {
        return narrative != null && !(narrative.headline().isBlank() && narrative.body().isBlank());
    }

    static ReleaseNarrativeRow of(ChangeView change, AudienceView audience) {
        return new ReleaseNarrativeRow(
                audience.code(),
                audience.displayName(),
                change.audienceNarrative(audience.code()),
                ReleaseNoteDigest.relevance(change, audience.code()),
                ReleaseNoteDigest.concerns(change, audience.code())
        );
    }
}
