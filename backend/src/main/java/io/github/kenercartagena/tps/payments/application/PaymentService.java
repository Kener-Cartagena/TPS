package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.Payment;
import io.github.kenercartagena.tps.payments.domain.PaymentRepository;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.PaymentOrder;
import io.github.kenercartagena.tps.transactions.PaymentSubmission;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Pays a beneficiary outside TPS, in three steps:
 *
 * <ol>
 *   <li>The transactions engine records the payment once per idempotency key: it checks
 *       the rules and holds the amount ({@code PENDING}), or rejects it. In the same
 *       database transaction, the payment's own record is stored, with its first attempt
 *       already scheduled: if the application stopped right after, the worker would still
 *       call the provider.</li>
 *   <li>The provider is called once, outside any database transaction.</li>
 *   <li>Its answer is recorded with its effect on the money. If it is not final, the
 *       worker asks again later ({@link PaymentWorker}).</li>
 * </ol>
 *
 * <p>A retry of the request (same key) calls nothing: it returns the payment as it is now.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentTransactions transactions;
    private final PaymentRepository payments;
    private final PaymentAttempts attempts;
    private final PaymentQueries queries;
    private final PaymentProvider provider;
    private final PaymentProperties properties;
    private final Clock clock;

    PaymentService(PaymentTransactions transactions, PaymentRepository payments, PaymentAttempts attempts,
            PaymentQueries queries, PaymentProvider provider, PaymentProperties properties, Clock clock) {
        this.transactions = transactions;
        this.payments = payments;
        this.attempts = attempts;
        this.queries = queries;
        this.provider = provider;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * @throws io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException
     *         {@code IDEMPOTENCY_KEY_REUSED} if the key was used for a different request
     * @throws io.github.kenercartagena.tps.shared.error.ResourceNotFoundException
     *         {@code ACCOUNT_NOT_FOUND} if the source account does not exist
     */
    public PaymentOutcome pay(PaymentOrder order, IdempotencyKey key, UUID actorId) {
        PaymentSubmission submission = transactions.submit(order, key, actorId, transaction -> {
            Instant now = clock.instant();
            // The request calls the provider at once; the lease keeps the worker away
            // meanwhile, and lets it take over if this request never records an answer.
            Instant firstAttemptAt = transaction.status() == TransactionStatus.PENDING
                    ? now.plus(properties.attemptLease()) : null;
            payments.save(Payment.create(transaction.id(), order.beneficiary(), provider.name(),
                    firstAttemptAt, now));
        });
        UUID paymentId = submission.transaction().id();
        if (!submission.replayed() && submission.transaction().status() == TransactionStatus.PENDING) {
            try {
                attempts.attempt(paymentId, actorId);
            } catch (RuntimeException ex) {
                // The payment is recorded and its money held: the worker retries it when the
                // lease ends. The client gets it as PENDING, not an error.
                log.error("First attempt of payment {} failed; the worker will retry it", paymentId, ex);
            }
        }
        return new PaymentOutcome(queries.get(paymentId), submission.replayed());
    }
}
