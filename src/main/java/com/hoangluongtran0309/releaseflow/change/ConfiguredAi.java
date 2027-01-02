package com.hoangluongtran0309.releaseflow.change;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * The configured AI provider, for a request that is not a classification (ADR-0049). It is sent as
 * a classification is, with the same model, temperature, output limit, and stop rule, and is not
 * counted in the classification metrics.
 */
@Component
public class ConfiguredAi {

    /** The most output tokens any request allows, reasoning included as the provider documents it. */
    public static final int MAX_OUTPUT_TOKENS = AiClassificationPrompt.MAX_OUTPUT_TOKENS;

    private final AiClassifiers classifiers;
    private final Duration timeout;

    ConfiguredAi(AiClassifiers classifiers, @Value("${releaseflow.ai.timeout}") Duration timeout) {
        this.classifiers = classifiers;
        this.timeout = timeout;
    }

    /** The provider and model a request goes to, or nothing when none is configured. */
    public Optional<Model> model() {
        return classifiers.active().map(active -> new Model(active.provider(), active.model()));
    }

    /** How long one classification request may take: {@code RELEASEFLOW_AI_TIMEOUT}. */
    public Duration timeout() {
        return timeout;
    }

    /**
     * Sends one request, never inside a database transaction, and returns its complete answer unread.
     *
     * @param limit how long the request may take
     * @throws AiRequestException if there is no complete answer
     */
    public AiAnswer ask(AiRequest request, Duration limit) {
        return classifiers.active()
                .orElseThrow(() -> new IllegalStateException("No AI provider is configured."))
                .ask(request, limit);
    }

    public record Model(AiProvider provider, String name) {
    }
}
