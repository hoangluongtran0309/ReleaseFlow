package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;

import org.springframework.http.HttpStatus;

import java.util.Locale;

/** A term check that was refused before anything was sent (ADR-0049). */
public class TermCheckException extends LocalizedException {

    public enum Reason {
        UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
        LANGUAGE_INVALID(HttpStatus.BAD_REQUEST),
        NOTHING_TO_CHECK(HttpStatus.CONFLICT),
        RUNNING(HttpStatus.CONFLICT),
        ESTIMATE_GROWN(HttpStatus.CONFLICT),
        TOO_LARGE(HttpStatus.CONFLICT);

        private final HttpStatus status;

        Reason(HttpStatus status) {
            this.status = status;
        }

        /** What the page and the API both answer with. */
        public HttpStatus status() {
            return status;
        }

        /** What a caller matches on, and what its words are found by. */
        public String code() {
            return "term_check_" + name().toLowerCase(Locale.ROOT);
        }
    }

    private final Reason reason;
    private final Integer estimatedTokens;
    private final Integer maxInputTokens;

    private TermCheckException(Reason reason, Integer estimatedTokens, Integer maxInputTokens, Object... arguments) {
        super("error." + reason.code(), arguments);
        this.reason = reason;
        this.estimatedTokens = estimatedTokens;
        this.maxInputTokens = maxInputTokens;
    }

    static TermCheckException of(Reason reason) {
        return new TermCheckException(reason, null, null);
    }

    static TermCheckException grown(int estimatedTokens) {
        return new TermCheckException(Reason.ESTIMATE_GROWN, estimatedTokens, null, estimatedTokens);
    }

    static TermCheckException tooLarge(int estimatedTokens, int maxInputTokens) {
        return new TermCheckException(Reason.TOO_LARGE, estimatedTokens, maxInputTokens, estimatedTokens, maxInputTokens);
    }

    public Reason reason() {
        return reason;
    }

    /** What the check needs now; null unless that is why it was refused. */
    public Integer estimatedTokens() {
        return estimatedTokens;
    }

    /** What the deployment allows; null unless the check needs more. */
    public Integer maxInputTokens() {
        return maxInputTokens;
    }
}
