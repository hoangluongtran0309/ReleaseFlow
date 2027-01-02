package com.hoangluongtran0309.releaseflow.change;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;

/**
 * One AI provider. Each call makes exactly one request, never inside a database
 * transaction, and turns every failure into an {@link AiClassificationException}
 * with a safe, fixed message.
 */
interface AiChangeClassifier {

    AiProvider provider();

    String model();

    AiClassification classify(AiClassificationRequest request);

    /**
     * Sends any other request the same way and returns its complete answer unread (ADR-0049).
     *
     * @param limit how long the request may take; it changes nothing that is sent
     * @throws AiRequestException if there is no complete answer
     */
    AiAnswer ask(AiRequest request, Duration limit);

    static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The AI provider must not be called inside a database transaction.");
        }
    }

    /** The fixed message a change keeps when its classification request failed this way. */
    static String message(AiProvider provider, Duration timeout, AiRequestException exception) {
        String label = provider.getLabel();
        return switch (exception.reason()) {
            case HTTP_STATUS -> label + " returned HTTP " + exception.httpStatus() + ".";
            case TIMEOUT -> label + " did not respond within " + describe(timeout) + ".";
            case UNREACHABLE -> "Could not reach " + label + ".";
            case REFUSED -> label + " declined to classify this change.";
            case INCOMPLETE -> label + " returned an incomplete response.";
            case UNREADABLE -> label + " returned an invalid classification.";
        };
    }

    private static String describe(Duration duration) {
        return duration.toMillis() % 1000 == 0 ? duration.toSeconds() + " seconds" : duration.toMillis() + " ms";
    }
}
