package com.hoangluongtran0309.releaseflow.automation;

/**
 * Where removing the links Notion added to a delivered page stands (ADR-0024, amended
 * 2026-12-31). It is recorded beside the delivery and never changes how the delivery ended.
 */
public enum LinkCleanupStatus {

    /** The page is delivered and the step has not started. */
    PENDING,
    /** A worker is reading and repairing the page. */
    RUNNING,
    /** The whole page was read where Notion could have added a link, and none is left. */
    CLEAN,
    /** Some links Notion added are still there, or may be. */
    LINKS_REMAIN,
    /** A correction wrote the whole page again before the step started, so it was dropped. */
    SUPERSEDED
}
