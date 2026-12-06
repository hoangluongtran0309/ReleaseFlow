package com.hoangluongtran0309.releaseflow.change;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Where a change went (ADR-0041, amended 2026-11-30): the release it is in, each fold that took
 * a tracker change out of one, and, for a tracker change, the published code changes that
 * already carry its work. Computed from stored rows; evidence only.
 *
 * @param release     the release the change is in, or null when it is in none
 * @param folds       each accepted fold of this tracker change, oldest first
 * @param shippedWith each code change of a published release that holds this tracker change's
 *                    key from the same tracker, or was confirmed as its duplicate
 */
public record ChangePlacement(InRelease release, List<FoldedOut> folds, List<ShippedWith> shippedWith) {

    public static final ChangePlacement NONE = new ChangePlacement(null, List.of(), List.of());

    public ChangePlacement {
        folds = List.copyOf(folds);
        shippedWith = List.copyOf(shippedWith);
    }

    /** The release a change is in, by version and status. */
    public record InRelease(UUID id, String version, String status) {

        public String statusKey() {
            return "ui.enum.releaseStatus." + status;
        }
    }

    /**
     * A fold that took this tracker change out of a release. {@code reason} is null for a reject
     * recorded before V43, which asked for none.
     */
    public record FoldedOut(UUID releaseId, String version, UUID codeChangeId, String codeReference, String removal,
                            String reason, String deciderName, Instant decidedAt) {
    }

    /** A published code change that carries this tracker change's work. */
    public record ShippedWith(UUID changeId, String reference, UUID releaseId, String version) {
    }

    @JsonIgnore
    public boolean shipped() {
        return !shippedWith.isEmpty();
    }

    /** The code changes that carry this tracker change's work, the latest publication first. */
    @JsonIgnore
    public List<ShippedWith> shippedLatestFirst() {
        return shippedWith.reversed();
    }
}
