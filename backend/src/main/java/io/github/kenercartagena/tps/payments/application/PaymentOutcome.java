package io.github.kenercartagena.tps.payments.application;

import java.util.Objects;

/**
 * Result of requesting a payment.
 *
 * @param payment  its current state
 * @param replayed {@code true} if the request was a retry: nothing was done now, this is
 *                 the payment of the first request with the same key
 */
public record PaymentOutcome(PaymentView payment, boolean replayed) {

    public PaymentOutcome {
        Objects.requireNonNull(payment, "payment");
    }
}
