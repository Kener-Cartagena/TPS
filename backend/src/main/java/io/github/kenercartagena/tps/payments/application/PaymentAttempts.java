package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.Payment;
import io.github.kenercartagena.tps.payments.domain.PaymentRepository;
import io.github.kenercartagena.tps.transactions.PaymentTransaction;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * One attempt of a payment: call the provider, then record the answer. Deliberately
 * <strong>not</strong> {@code @Transactional}: the call happens between two short database
 * transactions, so a slow provider never holds a lock or a connection.
 */
@Component
class PaymentAttempts {

    private final PaymentRepository payments;
    private final PaymentTransactions transactions;
    private final PaymentProvider provider;
    private final PaymentOutcomes outcomes;
    private final Clock clock;

    PaymentAttempts(PaymentRepository payments, PaymentTransactions transactions, PaymentProvider provider,
            PaymentOutcomes outcomes, Clock clock) {
        this.payments = payments;
        this.transactions = transactions;
        this.provider = provider;
        this.outcomes = outcomes;
        this.clock = clock;
    }

    /**
     * @param actorId the user whose request makes the call; {@code null} for the worker
     */
    void attempt(UUID paymentId, @Nullable UUID actorId) {
        PaymentTransaction transaction = transactions.get(paymentId);
        if (transaction.status() != TransactionStatus.PENDING) {
            outcomes.stopAttempts(paymentId);
            return;
        }
        Payment payment = payments.findById(paymentId).orElseThrow(() ->
                new IllegalStateException("Payment " + paymentId + " has no payment record"));
        ProviderPaymentRequest request = new ProviderPaymentRequest(paymentId.toString(),
                transaction.amount(), transaction.currency(), payment.getBeneficiary(),
                transaction.description());

        Instant startedAt = clock.instant();
        long start = System.nanoTime();
        ProviderAnswer answer = provider.submit(request);
        Duration duration = Duration.ofNanos(System.nanoTime() - start);

        outcomes.apply(paymentId, answer, startedAt, duration, actorId);
    }
}
