package com.hoangluongtran0309.releaseflow.translation;

import java.util.Collection;

/**
 * What translations did with the Organization's glossary (ADR-0036): {@code NONE} when the
 * pair has no glossary, {@code PENDING} while they wait, {@code APPLIED} when every one used
 * the version it asked for, and {@code NOT_APPLIED} with a reason otherwise:
 * {@code unsupported_language_pair}, {@code glossary_sync_failed}, or
 * {@code glossary_answer_untranslated}. Nothing claims a glossary it did not use.
 *
 * <p>{@code texts} and {@code textsWithout} count, for {@code APPLIED} and {@code NOT_APPLIED},
 * the texts of the translations behind it and those translated without the glossary they asked
 * for (ADR-0036, amended 2026-11-30). A text is one field a job holds, so a text two changes
 * share counts once for each. Both are null when unknown: before V44, or while any of them waits.
 */
public record GlossaryUse(Status status, String reason, Integer texts, Integer textsWithout) {

    public static final GlossaryUse NONE = new GlossaryUse(Status.NONE, null);
    public static final GlossaryUse PENDING = new GlossaryUse(Status.PENDING, null);
    public static final GlossaryUse APPLIED = new GlossaryUse(Status.APPLIED, null);

    static final String APPLIED_OUTCOME = "applied";
    static final String UNSUPPORTED = "unsupported_language_pair";
    static final String SYNC_FAILED = "glossary_sync_failed";
    static final String ANSWER_UNTRANSLATED = "glossary_answer_untranslated";

    public enum Status {
        NONE,
        PENDING,
        APPLIED,
        NOT_APPLIED
    }

    public GlossaryUse {
        if ((status == Status.NOT_APPLIED) != (reason != null)) {
            throw new IllegalArgumentException("A reason is given exactly when the glossary was not applied.");
        }
        if ((texts == null) != (textsWithout == null)) {
            throw new IllegalArgumentException("The texts and those without the glossary are counted together.");
        }
        if (texts != null) {
            if (status != Status.APPLIED && status != Status.NOT_APPLIED) {
                throw new IllegalArgumentException("Only an applied or not applied glossary counts its texts.");
            }
            if (textsWithout < 0 || textsWithout > texts || (status == Status.APPLIED && textsWithout != 0)) {
                throw new IllegalArgumentException("The texts without the glossary are among the texts.");
            }
        }
    }

    /** A use whose texts were not counted. */
    public GlossaryUse(Status status, String reason) {
        this(status, reason, null, null);
    }

    public static GlossaryUse notApplied(String reason) {
        return new GlossaryUse(Status.NOT_APPLIED, reason);
    }

    /** A job's recorded outcome: {@code applied}, a reason, or nothing. */
    static GlossaryUse fromOutcome(String outcome) {
        if (outcome == null) {
            return NONE;
        }
        return outcome.equals(APPLIED_OUTCOME) ? APPLIED : notApplied(outcome);
    }

    /** A job's recorded outcome, with its texts counted when it recorded how many went without. */
    static GlossaryUse fromOutcome(String outcome, int texts, Integer textsWithout) {
        GlossaryUse use = fromOutcome(outcome);
        if (outcome == null || textsWithout == null) {
            return use;
        }
        return new GlossaryUse(use.status(), use.reason(), texts, textsWithout);
    }

    /** Whether the reason is a text DeepL answered in its source language, with its counts known. */
    public boolean countedFallback() {
        return status == Status.NOT_APPLIED && ANSWER_UNTRANSLATED.equals(reason) && texts != null;
    }

    /** The texts that used the glossary, when counted. */
    public Integer textsWith() {
        return texts == null ? null : texts - textsWithout;
    }

    /**
     * Several translations together: not applied if any one was not, then pending, then
     * applied. Translations that had no glossary to use say nothing about the others. Their
     * texts add up while every one that used or missed the glossary counted its own, and none
     * still waits.
     */
    public static GlossaryUse combine(Collection<GlossaryUse> uses) {
        GlossaryUse combined = NONE;
        int texts = 0;
        int without = 0;
        boolean counted = true;
        for (GlossaryUse use : uses) {
            if (precedence(use.status()) > precedence(combined.status())) {
                combined = use;
            }
            switch (use.status()) {
                case APPLIED, NOT_APPLIED -> {
                    if (use.texts() == null) {
                        counted = false;
                    } else {
                        texts += use.texts();
                        without += use.textsWithout();
                    }
                }
                case PENDING -> counted = false;
                case NONE -> {
                }
            }
        }
        boolean measurable = combined.status() == Status.APPLIED || combined.status() == Status.NOT_APPLIED;
        return measurable && counted
                ? new GlossaryUse(combined.status(), combined.reason(), texts, without)
                : new GlossaryUse(combined.status(), combined.reason());
    }

    /** Not applied outranks pending, which outranks applied: a note never claims what a waiting job may not use. */
    private static int precedence(Status status) {
        return switch (status) {
            case NONE -> 0;
            case APPLIED -> 1;
            case PENDING -> 2;
            case NOT_APPLIED -> 3;
        };
    }
}
