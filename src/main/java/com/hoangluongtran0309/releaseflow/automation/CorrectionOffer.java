package com.hoangluongtran0309.releaseflow.automation;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * What a correction run of one rule could deliver for one published release (ADR-0046, part
 * 5, amended 2026-12-13): each of the rule's actions, offered or not, with the reason it is
 * not. An action is offered as a correction when it has a successful delivery for the release
 * and its note has a later revision than that delivery carried, and as a first delivery when it
 * was only ever skipped and would not be skipped again. {@code suggestedReason} is the reasons
 * of the revisions the default picks would deliver, for the person to write the run's reason
 * from.
 */
public record CorrectionOffer(
        UUID ruleId,
        UUID releaseId,
        String releaseVersion,
        List<Item> items,
        String suggestedReason
) {

    public CorrectionOffer {
        items = List.copyOf(items);
    }

    public boolean anyOffered() {
        return items.stream().anyMatch(Item::offered);
    }

    /**
     * One action of the rule. {@code kind} is what it would deliver, and null when it is not
     * offered. {@code carriedRevision} is the revision its last successful delivery carried,
     * and {@code latestRevision} the note's latest; either is null when there is none.
     */
    public record Item(
            UUID ruleActionId,
            int position,
            ActionType actionType,
            String audienceName,
            String language,
            DeliveryKind kind,
            Unavailable unavailable,
            boolean picked,
            Integer carriedRevision,
            Integer latestRevision
    ) {

        public boolean offered() {
            return unavailable == null;
        }

        /** Whether it would show the run's reason: only a correction does. */
        public boolean correction() {
            return kind == DeliveryKind.CORRECTION;
        }
    }

    /**
     * What "Where it went" says beside a destination that is behind (ADR-0046, amended
     * 2026-12-13, part 5), asked of the same code as the form: whether the form offers it, and
     * otherwise the bundle key of the reason the form gives.
     */
    public record Standing(ActionType actionType, boolean offered, String reasonKey) {

        /** A Zendesk article is corrected in Zendesk, by hand. */
        public boolean correctedByHand() {
            return !offered && actionType == ActionType.ZENDESK
                    && Unavailable.NOT_SUPPORTED.getLabelKey().equals(reasonKey);
        }
    }

    /**
     * Why an action is not offered, in the order they are asked (ADR-0046, amended 2026-12-13,
     * part 6): a destination that cannot be corrected at all first, since then its state does
     * not matter.
     */
    public enum Unavailable {

        /** Its audience is retired, so nothing is delivered for it (ADR-0044). */
        AUDIENCE_RETIRED,
        /** Zendesk keeps the article it published; a correction is made there by hand. */
        NOT_SUPPORTED,
        /** Its latest delivery's outcome is unknown, and a person settles it first. */
        UNKNOWN,
        /** A delivery of it for this release has not finished yet. */
        IN_PROGRESS,
        /** It was only ever skipped, and the latest revision would be skipped again (ADR-0035). */
        NOTHING_FOR_AUDIENCE,
        /** It never delivered this release: it failed, or never ran. */
        NEVER_DELIVERED,
        /** Its last successful delivery recorded no link to a page, so nothing says which to correct. */
        TARGET_UNKNOWN,
        /** Its last successful delivery wrote a page on another Confluence site than the action's. */
        OTHER_SITE,
        /** The note has no revision later than the one it last delivered. */
        NOTHING_NEWER,
        /** A Notion correction, which comes in a change of its own (#88). */
        LATER;

        /** What an API caller matches on. */
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** The bundle key of the sentence a page shows. */
        public String getLabelKey() {
            return "ui.automation.correction.unavailable." + code();
        }
    }
}
