package io.github.kenercartagena.tps.shared.error;

/**
 * A service outside TPS that the operation depends on (e.g. a payment provider) failed or
 * refused to process it. TPS itself worked correctly; the failure is upstream.
 * Translated into HTTP {@code 502 Bad Gateway}.
 */
public class ExternalServiceException extends TpsException {

    public ExternalServiceException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public ExternalServiceException(ErrorCode errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
