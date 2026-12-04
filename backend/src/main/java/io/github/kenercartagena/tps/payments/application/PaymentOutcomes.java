package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.Payment;
import io.github.kenercartagena.tps.payments.domain.PaymentAttempt;
import io.github.kenercartagena.tps.payments.domain.PaymentAttemptRepository;
import io.github.kenercartagena.tps.payments.domain.PaymentRepository;
import io.github.kenercartagena.tps.payments.domain.PaymentsErrorCode;
import io.github.kenercartagena.tps.transactions.PaymentTransaction;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The short database transactions around a call to the provider: claiming the payments
 * due, and recording what the provider answered together with its effect on the money.
 */
@Component
class PaymentOutcomes {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutcomes.class);

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final PaymentTransactions transactions;
    private final RetryPolicy retryPolicy;
    private final PaymentProperties properties;
    private final Clock clock;

    PaymentOutcomes(PaymentRepository payments, PaymentAttemptRepository attempts,
            PaymentTransactions transactions, RetryPolicy retryPolicy, PaymentProperties properties,
            Clock clock) {
        this.payments = payments;
        this.attempts = attempts;
        this.transactions = transactions;
        this.retryPolicy = retryPolicy;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Takes up to {@code limit} payments due for an attempt and leases them: they are not
     * due again until the lease ends. Payments another worker holds are skipped.
     */
    @Transactional
    List<UUID> claimDue(int limit) {
        Instant now = clock.instant();
        List<UUID> due = payments.lockDue(now, limit);
        if (!due.isEmpty()) {
            payments.lease(due, now.plus(properties.attemptLease()), now);
        }
        return due;
    }

    /**
     * Records one call to the provider and applies its answer, atomically:
     *
     * <ul>
     *   <li>{@code APPROVED}: the payment completes (journal entry, hold captured);</li>
     *   <li>{@code DECLINED}: rejected with {@code PAYMENT_DECLINED}, hold released;</li>
     *   <li>{@code FAILED}: failed with {@code PAYMENT_PROVIDER_FAILED}, hold released;</li>
     *   <li>{@code PENDING} or {@code UNKNOWN}: nothing changes for the money; the next
     *       attempt is scheduled, or none if the retries ran out.</li>
     * </ul>
     *
     * <p>The transaction is locked first (the global lock order), then the payment. If the
     * payment already had its final answer (applied by someone else meanwhile), the money
     * is left as it is and only the attempt is recorded.
     *
     * @param actorId the user whose request made the call; {@code null} for the worker
     */
    @Transactional
    PaymentTransaction apply(UUID paymentId, ProviderAnswer answer, Instant startedAt, Duration duration,
            @Nullable UUID actorId) {
        PaymentTransaction transaction = switch (answer.outcome()) {
            case APPROVED -> transactions.complete(paymentId, actorId);
            case DECLINED -> transactions.decline(paymentId, PaymentsErrorCode.PAYMENT_DECLINED,
                    "The provider declined the payment" + reason(answer), actorId);
            case FAILED -> transactions.fail(paymentId, PaymentsErrorCode.PAYMENT_PROVIDER_FAILED,
                    "The provider will not process the payment" + reason(answer), actorId);
            case PENDING, UNKNOWN -> transactions.lock(paymentId);
        };
        Instant now = clock.instant();
        Payment payment = payments.lockById(paymentId).orElseThrow(() ->
                new IllegalStateException("Payment " + paymentId + " disappeared"));
        boolean isFinal = answer.outcome().isFinal();
        int number = payment.recordAttempt(answer.providerReference(), isFinal ? answer.code() : null, now);
        attempts.save(PaymentAttempt.of(paymentId, number, startedAt, duration, answer.outcome(),
                answer.httpStatus(), answer.code(), answer.message()));
        if (transaction.status() == TransactionStatus.PENDING) {
            Instant next = retryPolicy.nextAttempt(number, now);
            payment.retryAt(next, now);
            if (next == null) {
                log.atWarn().setMessage("Payment {} is still pending after {} attempts: retries exhausted, its "
                                + "money stays on hold until reconciliation resolves it")
                        .addArgument(paymentId).addArgument(number)
                        .addKeyValue("event", "payment.retries_exhausted")
                        .addKeyValue("paymentId", paymentId)
                        .log();
            } else {
                log.info("Payment {} attempt {}: {} ({}), next attempt at {}", paymentId, number,
                        answer.outcome(), answer.code(), next);
            }
        } else {
            payment.finish(now);
            log.info("Payment {} attempt {}: {}, payment is {}", paymentId, number, answer.outcome(),
                    transaction.status());
        }
        return transaction;
    }

    /** The payment's transaction is no longer pending: the provider is not asked again. */
    @Transactional
    void stopAttempts(UUID paymentId) {
        payments.lockById(paymentId).ifPresent(payment -> payment.finish(clock.instant()));
    }

    private static String reason(ProviderAnswer answer) {
        String message = answer.message() != null ? answer.message() : answer.code();
        return message == null ? "." : ": " + message;
    }
}
