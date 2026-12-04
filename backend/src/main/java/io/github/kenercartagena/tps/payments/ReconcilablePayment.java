package io.github.kenercartagena.tps.payments;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A payment as reconciliation compares it with the provider's records.
 *
 * @param id                also its reference at the provider
 * @param status            {@code PENDING}, {@code COMPLETED}, {@code REJECTED} or
 *                          {@code FAILED}
 * @param rejectionCode     why it was rejected or failed (e.g. {@code PAYMENT_DECLINED})
 * @param providerReference the provider's id of the payment, once it gave one
 * @param attempts          calls made to the provider
 * @param retriesExhausted  the provider never gave a final answer and the retries ran out
 */
public record ReconcilablePayment(
        UUID id,
        String provider,
        TransactionStatus status,
        BigDecimal amount,
        Currency currency,
        @Nullable String rejectionCode,
        @Nullable String providerReference,
        int attempts,
        boolean retriesExhausted,
        Instant createdAt) {

    public ReconcilablePayment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
