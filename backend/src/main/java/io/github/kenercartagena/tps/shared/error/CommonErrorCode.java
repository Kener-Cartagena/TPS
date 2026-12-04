package io.github.kenercartagena.tps.shared.error;

/**
 * Generic error codes for failures that are not specific to a business module
 * (invalid requests, unknown endpoints, unexpected errors).
 */
public enum CommonErrorCode implements ErrorCode {

    /** The request body or parameters failed Bean Validation, or the body has an unknown field. */
    VALIDATION_FAILED,
    /** The request body could not be read (malformed JSON, wrong types). */
    MALFORMED_REQUEST,
    /** Any other client error not covered by a more specific code. */
    BAD_REQUEST,
    /** No valid credentials were presented: missing, malformed, expired or tampered token. */
    AUTHENTICATION_REQUIRED,
    /** The caller is authenticated but lacks the permission for this operation. */
    ACCESS_DENIED,
    /** The requested endpoint or resource does not exist. */
    NOT_FOUND,
    /** Any other conflict with the current state of a resource. */
    CONFLICT,
    /** Someone else changed the resource at the same time; read it again and retry. */
    CONCURRENT_MODIFICATION,
    METHOD_NOT_ALLOWED,
    NOT_ACCEPTABLE,
    UNSUPPORTED_MEDIA_TYPE,
    /** The request body is larger than the API accepts. */
    PAYLOAD_TOO_LARGE,
    /** Too many requests in too short a time; retry after the time in {@code Retry-After}. */
    RATE_LIMITED,
    /**
     * TPS cannot serve the request right now (its database is unreachable). Nothing was
     * saved; retry after the time in {@code Retry-After}, with the same idempotency key.
     */
    SERVICE_UNAVAILABLE,
    /** An unexpected server-side failure. Details are logged, never returned. */
    INTERNAL_ERROR,
    /** Fallback for any other HTTP error status. */
    REQUEST_FAILED;

    @Override
    public String code() {
        return name();
    }
}
