package io.github.kenercartagena.tps.shared.internal;

/** A request body over the limit, refused by {@link RequestBodyLimitFilter}: {@code 413}. */
class RequestBodyTooLargeException extends RuntimeException {

    private final long maxBytes;

    RequestBodyTooLargeException(long maxBytes) {
        super("Request body larger than " + maxBytes + " bytes");
        this.maxBytes = maxBytes;
    }

    long getMaxBytes() {
        return maxBytes;
    }
}
