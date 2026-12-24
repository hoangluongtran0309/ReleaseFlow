package com.hoangluongtran0309.releaseflow.change;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Objects;

/**
 * What one change says to one audience (ADR-0035): how much the audience needs to hear,
 * its one-line headline, and the body that templates print as {@code narrative}. A
 * missing relevance is full, and missing text is empty. {@code leftOut} is the closing
 * sentence of the AI's body that only said nothing needs doing (ADR-0035, amended
 * 2026-12-23), kept for reviewers: never in a note, a translation, or a request, and null
 * when nothing was left out, as always for what a person wrote.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AudienceNarrative(
        Relevance relevance,
        String headline,
        String body,
        @JsonInclude(JsonInclude.Include.NON_NULL) String leftOut
) {

    public AudienceNarrative {
        relevance = Objects.requireNonNullElse(relevance, Relevance.FULL);
        headline = Objects.requireNonNullElse(headline, "");
        body = Objects.requireNonNullElse(body, "");
        leftOut = leftOut == null || leftOut.isBlank() ? null : leftOut;
    }

    /** A narrative with nothing left out, as a person writes one and as a translation reads. */
    public AudienceNarrative(Relevance relevance, String headline, String body) {
        this(relevance, headline, body, null);
    }

    /** A narrative written as plain text before relevance existed: full, with no headline. */
    public static AudienceNarrative of(String body) {
        return new AudienceNarrative(Relevance.FULL, "", body);
    }

    /**
     * Whether it says nothing that having no narrative would not: full, with neither a
     * headline nor a body. Such a narrative is left out.
     */
    public boolean saysNothing() {
        return relevance == Relevance.FULL && headline.isBlank() && body.isBlank();
    }
}
