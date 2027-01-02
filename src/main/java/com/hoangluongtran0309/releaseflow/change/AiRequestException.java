package com.hoangluongtran0309.releaseflow.change;

/**
 * A request to the provider that brought no complete answer, and why. It holds no body, key, or
 * underlying message. An answer that arrived and was refused or cut off was still billed, so what
 * the provider said it used is kept.
 */
public final class AiRequestException extends RuntimeException {

    public enum Reason {
        HTTP_STATUS,
        TIMEOUT,
        UNREACHABLE,
        REFUSED,
        INCOMPLETE,
        UNREADABLE
    }

    private final Reason reason;
    private final Integer httpStatus;
    private final transient AiUsage usage;

    private AiRequestException(Reason reason, Integer httpStatus, AiUsage usage) {
        super("The AI request failed: " + reason);
        this.reason = reason;
        this.httpStatus = httpStatus;
        this.usage = usage;
    }

    static AiRequestException of(Reason reason) {
        return new AiRequestException(reason, null, AiUsage.UNKNOWN);
    }

    static AiRequestException of(Reason reason, AiUsage usage) {
        return new AiRequestException(reason, null, usage);
    }

    static AiRequestException httpStatus(int status) {
        return new AiRequestException(Reason.HTTP_STATUS, status, AiUsage.UNKNOWN);
    }

    public Reason reason() {
        return reason;
    }

    /** The status the provider answered with; null unless that is the reason. */
    public Integer httpStatus() {
        return httpStatus;
    }

    public AiUsage usage() {
        return usage;
    }
}
