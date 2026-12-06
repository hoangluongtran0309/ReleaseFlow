package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.translation.GlossaryUse;

/**
 * What the translations behind one language's notes did with the Organization's glossary
 * (ADR-0036): {@code PENDING}, {@code APPLIED}, or {@code NOT_APPLIED} with a
 * {@code reason}. {@code texts} and {@code textsWithoutGlossary} count the fields those
 * translations held and those translated without the glossary, when known (amended
 * 2026-11-30). A language whose pair has no glossary, or whose notes a person wrote, is not
 * listed.
 */
public record ReleaseGlossaryView(String language, GlossaryUse.Status status, String reason, Integer texts,
                                  Integer textsWithoutGlossary) {

    public boolean notApplied() {
        return status == GlossaryUse.Status.NOT_APPLIED;
    }

    private GlossaryUse use() {
        return new GlossaryUse(status, reason, texts, textsWithoutGlossary);
    }

    /** Whether DeepL answered some texts in the source language, and how many is known. */
    public boolean countedFallback() {
        return use().countedFallback();
    }

    /** The texts that used the glossary, when counted. */
    public Integer textsWith() {
        return use().textsWith();
    }
}
