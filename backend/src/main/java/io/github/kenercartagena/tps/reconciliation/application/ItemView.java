package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItem;
import io.github.kenercartagena.tps.reconciliation.domain.Resolution;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Read model of the result of one payment reference in a run.
 *
 * @param businessDate          the day of its run
 * @param paymentId             the TPS payment with this reference; {@code null} if TPS
 *                              has none
 * @param reviewStatus          {@code OPEN} for a discrepancy waiting for a person
 * @param tpsStatus             the payment's status in TPS, after the run (amounts are
 *                              decimal strings, e.g. {@code "1250.50"})
 * @param providerStatus        what the statement says (its first line with the reference)
 * @param statementLines        how many lines of the statement have the reference
 * @param detail                what was found
 * @param resolutionCarriedFrom the item of an earlier run of the same day whose resolution
 *                              this one keeps
 */
public record ItemView(
        UUID id,
        UUID runId,
        LocalDate businessDate,
        String reference,
        @Nullable UUID paymentId,
        ItemOutcome outcome,
        ReviewStatus reviewStatus,
        @Nullable String tpsStatus,
        @Nullable String tpsAmount,
        @Nullable String tpsCurrency,
        @Nullable String providerPaymentId,
        @Nullable String providerStatus,
        @Nullable String providerAmount,
        @Nullable String providerCurrency,
        int statementLines,
        String detail,
        @Nullable Resolution resolution,
        @Nullable String resolutionNote,
        @Nullable UUID resolvedBy,
        @Nullable Instant resolvedAt,
        @Nullable UUID resolutionCarriedFrom,
        Instant createdAt) {

    static ItemView of(ReconciliationItem item, LocalDate businessDate) {
        return new ItemView(item.getId(), item.getRunId(), businessDate, item.getReference(), item.getPaymentId(),
                item.getOutcome(), item.getReviewStatus(), item.getTpsStatus(), decimal(item.getTpsAmount()),
                item.getTpsCurrency(), item.getProviderPaymentId(), item.getProviderStatus(),
                decimal(item.getProviderAmount()), item.getProviderCurrency(), item.getStatementLines(),
                item.getDetail(), item.getResolution(), item.getResolutionNote(), item.getResolvedBy(),
                item.getResolvedAt(), item.getResolutionCarriedFrom(), item.getCreatedAt());
    }

    static @Nullable String decimal(@Nullable BigDecimal amount) {
        return amount == null ? null : amount.toPlainString();
    }
}
