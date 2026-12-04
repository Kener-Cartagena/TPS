package io.github.kenercartagena.tps.payments.application;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Asks the provider again about the payments that are due: those whose answer was not
 * final ({@code PENDING} at the provider, or unknown), and those whose first attempt never
 * recorded an answer. Run every few seconds by {@link PaymentScheduling}; safe to run in
 * several threads or instances at once, since each payment is claimed by one of them only
 * ({@code FOR UPDATE SKIP LOCKED}, then a lease).
 */
@Component
public class PaymentWorker {

    private static final Logger log = LoggerFactory.getLogger(PaymentWorker.class);

    /** Logging context of a background attempt (a request already has its request id). */
    static final String MDC_PAYMENT_ID = "paymentId";

    private final PaymentOutcomes outcomes;
    private final PaymentAttempts attempts;
    private final PaymentProperties properties;

    PaymentWorker(PaymentOutcomes outcomes, PaymentAttempts attempts, PaymentProperties properties) {
        this.outcomes = outcomes;
        this.attempts = attempts;
        this.properties = properties;
    }

    /**
     * One round: claims up to a batch of due payments and makes one attempt for each. A
     * payment that fails unexpectedly is logged and left for a later round; the others go
     * on.
     *
     * @return how many payments were attempted
     */
    public int runOnce() {
        List<UUID> due = outcomes.claimDue(properties.worker().batchSize());
        for (UUID paymentId : due) {
            // Every log line of the attempt says which payment it is about.
            MDC.put(MDC_PAYMENT_ID, paymentId.toString());
            try {
                attempts.attempt(paymentId, null);
            } catch (RuntimeException ex) {
                log.error("Attempt of payment {} failed; it will be retried when its lease ends", paymentId, ex);
            } finally {
                MDC.remove(MDC_PAYMENT_ID);
            }
        }
        return due.size();
    }
}
