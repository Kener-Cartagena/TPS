package io.github.kenercartagena.tps.reconciliation.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The provider's statement of a day, as read by its adapter: every payment it received
 * that day, and what it did with it.
 *
 * @param complete {@code true} if the day was over when it was produced: nothing will be
 *                 added to it. Only a complete statement proves that a payment is not
 *                 there.
 */
public record ProviderStatement(LocalDate date, boolean complete, List<Line> lines) {

    public ProviderStatement {
        Objects.requireNonNull(date, "date");
        lines = List.copyOf(lines);
    }

    /**
     * One line of the statement.
     *
     * @param providerPaymentId the provider's id of the payment
     * @param reference         the client's reference: for TPS, the payment's id
     * @param status            {@code PENDING}, {@code APPROVED}, {@code DECLINED},
     *                          {@code FAILED}, {@code RETURNED}, or whatever else the
     *                          provider says (kept as it came)
     * @param reasonCode        why it was declined, failed or returned
     */
    public record Line(
            String providerPaymentId,
            String reference,
            BigDecimal amount,
            String currency,
            String status,
            @Nullable String reasonCode,
            Instant receivedAt) {

        public Line {
            Objects.requireNonNull(providerPaymentId, "providerPaymentId");
            Objects.requireNonNull(reference, "reference");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(receivedAt, "receivedAt");
        }
    }
}
