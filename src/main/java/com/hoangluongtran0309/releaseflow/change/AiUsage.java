package com.hoangluongtran0309.releaseflow.change;

/**
 * The input and output tokens a provider reported for one request, each null when it did not. It is
 * read for nothing but to be recorded, so a missing or odd count never fails an answer.
 */
public record AiUsage(Long inputTokens, Long outputTokens) {

    static final AiUsage UNKNOWN = new AiUsage(null, null);

    public AiUsage {
        inputTokens = inputTokens == null || inputTokens < 0 ? null : inputTokens;
        outputTokens = outputTokens == null || outputTokens < 0 ? null : outputTokens;
    }
}
