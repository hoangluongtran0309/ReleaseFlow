package com.hoangluongtran0309.releaseflow.release;

/**
 * A change's description beside its narratives (#111): whole, or its first {@value #LIMIT}
 * characters. A release page holds many changes and a dependency bot's description can be tens of
 * thousands of characters; the AI request cuts one at the same length. The Change Inbox shows it all.
 */
public record DescriptionExcerpt(String text, boolean cut) {

    static final int LIMIT = 4000;

    /** Null for a missing or blank description. Counted in code points, so no character is halved. */
    static DescriptionExcerpt of(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        return description.codePointCount(0, description.length()) <= LIMIT
                ? new DescriptionExcerpt(description, false)
                : new DescriptionExcerpt(description.substring(0, description.offsetByCodePoints(0, LIMIT)), true);
    }

    public int limit() {
        return LIMIT;
    }
}
