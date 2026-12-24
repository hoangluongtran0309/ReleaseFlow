package com.hoangluongtran0309.releaseflow.change;

/**
 * Where a review of a change happened (ADR-0048). A code a caller matches on, never translated.
 * {@code RECORDED_BEFORE_HISTORY} is only ever written by {@code V45}: the change as it stood when
 * history began, under its latest review then.
 */
public enum ChangeReviewOrigin {
    INBOX,
    RELEASE_DECISION,
    RELEASE_FOLD,
    RECORDED_BEFORE_HISTORY
}
