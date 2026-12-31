package com.hoangluongtran0309.releaseflow.change;

/**
 * Why a change must be reviewed by a person regardless of its category.
 */
public enum ReviewTriggerType {
    /** A changed file matched a sensitive-path rule; the detail is the path. */
    SENSITIVE_PATH,
    /** The changed files could not be listed, so nothing could be ruled out. */
    CHANGED_FILES_UNAVAILABLE,
    /** A source without changed files used a risky word; the detail is that word. */
    SENSITIVE_KEYWORD,
    /** The AI provider failed or its answer was unusable, so no AI judgement exists. */
    CLASSIFIER_FALLBACK,
    /** No catalog category fit, and the AI proposed a new one; the detail is its code. */
    CATEGORY_SUGGESTION_PENDING,
    /** The pull request gave too little evidence; the detail lists the reasons. */
    CONTEXT_INSUFFICIENT,
    /** The issue tracker could not explain everything the change mentions. */
    LINKED_CONTEXT_UNAVAILABLE,
    /** An earlier change looks the same; the detail is that change's ID. */
    DUPLICATE_CANDIDATE,
    /** The AI's migration kind did not match its step and was corrected; the detail is what it returned. */
    MIGRATION_KIND_MISMATCH,
    /** An AI narrative named no passage that is in what the AI was sent; the detail is the audience codes. */
    NARRATIVE_EVIDENCE_MISSING
}
