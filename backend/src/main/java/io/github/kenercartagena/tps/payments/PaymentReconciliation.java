package io.github.kenercartagena.tps.payments;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Payments as reconciliation needs them: the public API of the payments module (ADR
 * 0010). Reconciliation compares them with the provider's statements and, when the
 * statement settles a payment TPS never got a final answer for, applies it here.
 *
 * <p>The rule of ADR 0009 still holds: only the provider's word releases or moves money.
 * A statement is the provider's word, given through another channel than the answer to a
 * call; the only other way to release a payment's money is {@link #releaseUnprocessed},
 * which needs a complete statement proving the provider never had the payment, and a
 * person who confirms it.
 */
public interface PaymentReconciliation {

    /** The provider the payments are sent to, as named in each payment and its statements. */
    String provider();

    /**
     * The payments of the provider created in {@code [from, to)} that were sent to it, or
     * are about to be: those with at least one call, or still waiting for their first.
     * Payments rejected before reaching the provider are left out.
     */
    List<ReconcilablePayment> sentBetween(Instant from, Instant to);

    /** The payments with these ids, in no particular order; unknown ids are left out. */
    List<ReconcilablePayment> findAll(Collection<UUID> paymentIds);

    /**
     * Applies the final status the provider's statement shows for a payment still
     * {@code PENDING}, exactly as if the provider had answered a call: {@code APPROVED}
     * completes it, {@code DECLINED} rejects it, {@code FAILED} fails it; the provider is
     * not asked again. A payment that is no longer pending is left as it is.
     *
     * @param providerPaymentId the provider's id of the payment, from the statement
     * @param reasonCode        the provider's reason of a decline or a failure
     * @param actorId           the user whose reconciliation applies it; {@code null} for a
     *                          scheduled one
     * @return the payment after it
     * @throws io.github.kenercartagena.tps.shared.error.ResourceNotFoundException
     *         {@code PAYMENT_NOT_FOUND}
     */
    ReconcilablePayment applyStatement(UUID paymentId, StatementOutcome outcome, @Nullable String providerPaymentId,
            @Nullable String reasonCode, @Nullable UUID actorId);

    /**
     * Fails a payment the provider never processed, and releases its money: the payment is
     * still {@code PENDING}, its retries ran out, and the provider's complete statement of
     * the day it was sent does not list it. The caller checks the statement; this checks
     * the payment. Fails it with {@code PAYMENT_NOT_PROCESSED}.
     *
     * @param reason why, as confirmed by the person who resolves it
     * @return the payment after it ({@code FAILED})
     * @throws io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException
     *         {@code PAYMENT_NOT_RELEASABLE} if it is not pending, or still being retried
     * @throws io.github.kenercartagena.tps.shared.error.ResourceNotFoundException
     *         {@code PAYMENT_NOT_FOUND}
     */
    ReconcilablePayment releaseUnprocessed(UUID paymentId, String reason, UUID actorId);
}
