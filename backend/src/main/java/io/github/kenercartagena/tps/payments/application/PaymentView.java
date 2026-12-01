package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.Payment;
import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.transactions.Beneficiary;
import io.github.kenercartagena.tps.transactions.PaymentTransaction;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Read model of a payment, returned by the API: its transaction plus what the provider
 * answered.
 *
 * @param id                also its transaction's id, and its reference at the provider
 * @param status            {@code PENDING} while the provider has not given a final
 *                          answer (the amount is on hold), then {@code COMPLETED},
 *                          {@code REJECTED} or {@code FAILED}
 * @param amount            decimal string, e.g. {@code "1250.50"}
 * @param providerReference the provider's id of the payment, once it gave one
 * @param providerCode      the provider's reason of a decline or a failure
 * @param attempts          calls made to the provider so far
 * @param nextAttemptAt     when the provider is asked again; only while pending
 * @param retriesExhausted  {@code true} if the provider never gave a final answer and the
 *                          retries ran out: the money stays on hold until it is resolved
 * @param journalEntryId    ledger entry that moved the money; only when completed
 * @param rejectionCode     why it was rejected or failed; only then
 * @param rejectionDetail   explanation of the rejection or failure; only then
 * @param processedAt       when it reached its outcome
 */
public record PaymentView(
        UUID id,
        TransactionStatus status,
        String amount,
        Currency currency,
        UUID sourceAccountId,
        Beneficiary beneficiary,
        @Nullable String description,
        String provider,
        @Nullable String providerReference,
        @Nullable String providerCode,
        int attempts,
        @Nullable Instant nextAttemptAt,
        boolean retriesExhausted,
        @Nullable UUID journalEntryId,
        @Nullable String rejectionCode,
        @Nullable String rejectionDetail,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        @Nullable Instant processedAt) {

    static PaymentView of(PaymentTransaction transaction, Payment payment) {
        boolean pending = transaction.status() == TransactionStatus.PENDING;
        Instant updatedAt = payment.getUpdatedAt().isAfter(transaction.updatedAt())
                ? payment.getUpdatedAt() : transaction.updatedAt();
        return new PaymentView(transaction.id(), transaction.status(), transaction.amount(),
                transaction.currency(), transaction.sourceAccountId(), payment.getBeneficiary(),
                transaction.description(), payment.getProvider(), payment.getProviderReference(),
                payment.getProviderCode(), payment.getAttempts(), pending ? payment.getNextAttemptAt() : null,
                payment.isRetriesExhausted(), transaction.journalEntryId(), transaction.rejectionCode(),
                transaction.rejectionDetail(), transaction.createdBy(), transaction.createdAt(), updatedAt,
                transaction.processedAt());
    }
}
