package io.github.kenercartagena.tps.transactions;

import java.util.Objects;

/**
 * Result of submitting a payment.
 *
 * @param transaction its current state: {@code PENDING} (the amount is held, the provider
 *                    has not answered yet) or {@code REJECTED} for a new request; for a
 *                    retry, whatever it became since
 * @param replayed    {@code true} if the request was a retry: nothing was recorded now
 */
public record PaymentSubmission(PaymentTransaction transaction, boolean replayed) {

    public PaymentSubmission {
        Objects.requireNonNull(transaction, "transaction");
    }
}
