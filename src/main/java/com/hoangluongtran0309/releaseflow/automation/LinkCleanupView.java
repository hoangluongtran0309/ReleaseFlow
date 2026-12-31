package com.hoangluongtran0309.releaseflow.automation;

import java.time.Instant;

/**
 * What became of the links Notion added to a delivered page. {@code removed} is how many were
 * removed, or null while nobody knows; {@code remaining} is how many are left, or null when the
 * page was not read to its end or none is; {@code reason} is why any is left.
 */
public record LinkCleanupView(
        LinkCleanupStatus status,
        Integer removed,
        Integer remaining,
        String reason,
        Instant completedAt
) {
}
