package com.hoangluongtran0309.releaseflow.change;

/**
 * A complete answer: its text, which nothing has read yet, and the tokens the provider says it
 * used.
 */
public record AiAnswer(String content, AiUsage usage) {
}
