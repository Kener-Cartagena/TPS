package io.github.kenercartagena.tps.transactions;

import io.github.kenercartagena.tps.shared.money.Currency;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The transaction of a payment, as the payments module sees it: what moves the money and
 * how it ended.
 *
 * @param id              also the payment's id and its reference at the provider
 * @param amount          decimal string, e.g. {@code "1250.50"}
 * @param journalEntryId  ledger entry that moved the money; only when completed
 * @param rejectionCode   why it was rejected or failed (e.g. {@code INSUFFICIENT_FUNDS},
 *                        {@code PAYMENT_DECLINED}); only then
 * @param rejectionDetail explanation of the rejection or failure; only then
 * @param processedAt     when it reached its outcome
 */
public record PaymentTransaction(
        UUID id,
        TransactionStatus status,
        String amount,
        Currency currency,
        UUID sourceAccountId,
        @Nullable String description,
        @Nullable UUID journalEntryId,
        @Nullable String rejectionCode,
        @Nullable String rejectionDetail,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        @Nullable Instant processedAt) {
}
