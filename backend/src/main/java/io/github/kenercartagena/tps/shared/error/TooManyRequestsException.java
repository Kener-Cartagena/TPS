package io.github.kenercartagena.tps.shared.error;

import java.time.Duration;
import java.util.Objects;

/**
 * The caller sent too many requests in too short a time and must wait before trying
 * again (e.g. too many logins from one address). Translated into HTTP
 * {@code 429 Too Many Requests} with a {@code Retry-After} header.
 */
public class TooManyRequestsException extends TpsException {

    private final Duration retryAfter;

    /**
     * @param retryAfter how long the caller must wait before its next request is accepted
     */
    public TooManyRequestsException(ErrorCode errorCode, String message, Duration retryAfter) {
        super(errorCode, message);
        this.retryAfter = Objects.requireNonNull(retryAfter, "retryAfter");
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }
}
