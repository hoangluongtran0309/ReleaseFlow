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
 * when nothing was left out, as always for what a person wrote. {@code evidence} is the passage
 * of the change the AI says the narrative rests on (ADR-0035, amended 2026-12-31), as the AI
 * copied it: empty when it named none that is there, and null for a person's words, for "not for
 * them", and for a narrative recorded before it was asked for. It is for reviewers only too.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AudienceNarrative(
        Relevance relevance,
        String headline,
        String body,
        @JsonInclude(JsonInclude.Include.NON_NULL) String leftOut,
        @JsonInclude(JsonInclude.Include.NON_NULL) String evidence
) {

    public AudienceNarrative {
        relevance = Objects.requireNonNullElse(relevance, Relevance.FULL);
        headline = Objects.requireNonNullElse(headline, "");
        body = Objects.requireNonNullElse(body, "");
        leftOut = leftOut == null || leftOut.isBlank() ? null : leftOut;
    }

    /** A narrative with nothing beside it, as a person writes one and as a translation reads. */
    public AudienceNarrative(Relevance relevance, String headline, String body) {
        this(relevance, headline, body, null, null);
    }

    /** A narrative written as plain text before relevance existed: full, with no headline. */
    public static AudienceNarrative of(String body) {
        return new AudienceNarrative(Relevance.FULL, "", body);
    }

    /** The same narrative with a sentence left out of its body. */
    AudienceNarrative withoutClosing(String shorterBody, String sentence) {
        return new AudienceNarrative(relevance, headline, shorterBody, sentence, evidence);
    }

    /** The same narrative with the passage it rests on, or an empty one when there is none. */
    AudienceNarrative withEvidence(String passage) {
        return new AudienceNarrative(relevance, headline, body, leftOut, passage);
    }

    /** Whether it has the same relevance, headline, and body, whatever is kept beside them. */
    boolean saysTheSameAs(AudienceNarrative other) {
        return other != null && relevance == other.relevance && headline.equals(other.headline) && body.equals(other.body);
    }

    /** Whether the AI wrote it and named no passage that is in what it was sent. */
    public boolean lacksEvidence() {
        return evidence != null && evidence.isEmpty();
    }

    /**
     * Whether it says nothing that having no narrative would not: full, with neither a
     * headline nor a body. Such a narrative is left out.
     */
    public boolean saysNothing() {
        return relevance == Relevance.FULL && headline.isBlank() && body.isBlank();
    }
}
