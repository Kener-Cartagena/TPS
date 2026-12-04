package io.github.kenercartagena.tps.reconciliation.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The result of comparing one payment reference: what TPS has, what the statement says,
 * and whether a person must look into it.
 *
 * @param paymentId         the TPS payment with this reference; {@code null} if none
 * @param tpsStatus         the payment's status in TPS (after the run settled it, if it did)
 * @param providerPaymentId what the statement says, from its first line with the reference
 * @param statementLines    how many lines of the statement have the reference
 * @param detail            what was found, for a person to read
 */
public record ItemResult(
        String reference,
        @Nullable UUID paymentId,
        ItemOutcome outcome,
        ReviewStatus review,
        @Nullable String tpsStatus,
        @Nullable BigDecimal tpsAmount,
        @Nullable String tpsCurrency,
        @Nullable String providerPaymentId,
        @Nullable String providerStatus,
        @Nullable BigDecimal providerAmount,
        @Nullable String providerCurrency,
        int statementLines,
        String detail) {

    public static final int MAX_DETAIL_LENGTH = 255;

    public ItemResult {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(review, "review");
        Objects.requireNonNull(detail, "detail");
        if (review == ReviewStatus.RESOLVED) {
            throw new IllegalArgumentException("A new result is not resolved yet");
        }
        if (statementLines < 0) {
            throw new IllegalArgumentException("statementLines must not be negative");
        }
        if (detail.length() > MAX_DETAIL_LENGTH) {
            detail = detail.substring(0, MAX_DETAIL_LENGTH);
        }
    }
}
