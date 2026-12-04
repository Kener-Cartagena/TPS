package io.github.kenercartagena.tps.simulator.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One line of the simulated provider's daily statement: a payment it received that day,
 * and what it did with it.
 *
 * @param paymentId  the provider's id of the payment
 * @param reference  the client's reference (for TPS: the payment's id)
 * @param amount     what the provider says it paid
 * @param status     {@code PENDING}, {@code APPROVED}, {@code DECLINED}, {@code FAILED}, or
 *                   {@code RETURNED} (paid, then sent back by the beneficiary's bank)
 * @param reasonCode why it was declined, failed or returned
 * @param receivedAt when the provider received it
 */
public record StatementEntry(
        UUID paymentId,
        String reference,
        BigDecimal amount,
        String currency,
        String status,
        @Nullable String reasonCode,
        Instant receivedAt) {

    public StatementEntry {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(receivedAt, "receivedAt");
    }

    StatementEntry withAmount(BigDecimal reported) {
        return new StatementEntry(paymentId, reference, reported, currency, status, reasonCode, receivedAt);
    }

    StatementEntry returned(String reason) {
        return new StatementEntry(paymentId, reference, amount, currency, "RETURNED", reason, receivedAt);
    }
}
