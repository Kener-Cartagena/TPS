package io.github.kenercartagena.tps.payments.domain;

/**
 * What one call to the provider answered. Only {@code APPROVED}, {@code DECLINED} and
 * {@code FAILED} are final; after {@code PENDING} or {@code UNKNOWN} the payment is asked
 * again later, with the same reference.
 */
public enum AttemptOutcome {

    /** The provider paid the beneficiary. */
    APPROVED,
    /** The provider refused the payment (a business reason, e.g. the beneficiary account is closed). */
    DECLINED,
    /** The provider accepted the payment and is still processing it. */
    PENDING,
    /** The provider will not process the payment, for a technical reason (it refused the request itself). */
    FAILED,
    /**
     * No usable answer: a timeout, a connection error, a provider error ({@code 5xx}).
     * The provider may or may not have processed the payment.
     */
    UNKNOWN;

    /** Whether the payment ends with this answer. */
    public boolean isFinal() {
        return this == APPROVED || this == DECLINED || this == FAILED;
    }
}
