package io.github.kenercartagena.tps.transactions;

import io.github.kenercartagena.tps.shared.error.ErrorCode;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;

/**
 * The transactions of payments: the public API the payments module uses to move money
 * (ADR 0009). The payments module talks to the provider; this module decides, with the
 * same engine and rules as every other operation, what happens to the money.
 *
 * <p>A payment is processed in two steps, never inside a call to the provider:
 *
 * <ol>
 *   <li>{@link #submit}: the rules are checked and the amount is held ({@code PENDING}),
 *       or the payment is {@code REJECTED}. Idempotent, like every operation.</li>
 *   <li>Once the provider answers, one of {@link #complete}, {@link #decline} or
 *       {@link #fail}; or {@link #lock} to keep it {@code PENDING} and try again later.</li>
 * </ol>
 *
 * <p>The second step joins the caller's database transaction ({@code MANDATORY}), so the
 * caller records what the provider answered atomically with its effect on the money.
 * Each of these methods locks the transaction first, and does nothing if it is no longer
 * {@code PENDING}: applying the same answer twice, or two answers at once, cannot move
 * money twice. Lock order: the customer account ({@code FOR SHARE}), the transaction
 * ({@code FOR UPDATE}), the ledger accounts; the caller may lock its own rows after.
 */
public interface PaymentTransactions {

    /**
     * Records a payment once per idempotency key: checks the status, currency and
     * available funds of the source account and, if they allow it, holds the amount and
     * leaves the transaction {@code PENDING}; otherwise it is {@code REJECTED}. A retry
     * with the same key returns the first payment in its current state and records
     * nothing.
     *
     * @param record called once for a new payment (never on a retry), inside the database
     *               transaction that records it, after its outcome: what it stores commits
     *               or rolls back together with the payment
     * @throws io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException
     *         {@code IDEMPOTENCY_KEY_REUSED} if the key was used for a different request
     * @throws io.github.kenercartagena.tps.shared.error.ResourceNotFoundException
     *         {@code ACCOUNT_NOT_FOUND} if the source account does not exist (nothing is
     *         recorded)
     */
    PaymentSubmission submit(PaymentOrder order, IdempotencyKey key, UUID actorId,
            Consumer<PaymentTransaction> record);

    /**
     * @throws io.github.kenercartagena.tps.shared.error.ResourceNotFoundException
     *         {@code TRANSACTION_NOT_FOUND} if there is no such transaction
     */
    PaymentTransaction get(UUID transactionId);

    /**
     * The payment transactions with these ids, in no particular order; ids of no payment
     * are left out.
     */
    List<PaymentTransaction> getAll(Collection<UUID> transactionIds);

    /**
     * One page of payment transactions, newest first.
     *
     * @param accountId only those from this account; {@code null} for any
     * @param status    only those in this status; {@code null} for any
     */
    Page<PaymentTransaction> list(@Nullable UUID accountId, @Nullable TransactionStatus status,
            int page, int size);

    /**
     * Locks the transaction until the caller's database transaction ends, and returns its
     * current state: the provider gave no final answer, and the payment stays as it is.
     */
    PaymentTransaction lock(UUID transactionId);

    /**
     * The provider paid: {@code PENDING → PROCESSING → COMPLETED}. The journal entry is
     * posted (debit the customer account, credit the settlement account) and the hold is
     * captured. The rules are not checked again: they were checked when the amount was
     * held, and the money already left through the provider.
     *
     * @param actorId the user whose request applies the answer; {@code null} for TPS
     *                itself (a retry in the background)
     */
    PaymentTransaction complete(UUID transactionId, @Nullable UUID actorId);

    /**
     * The provider refused the payment: {@code PENDING → REJECTED} with the code, and the
     * hold is released.
     */
    PaymentTransaction decline(UUID transactionId, ErrorCode code, String detail, @Nullable UUID actorId);

    /**
     * The provider will not process the payment, for a technical reason:
     * {@code PENDING → FAILED} with the code, and the hold is released.
     */
    PaymentTransaction fail(UUID transactionId, ErrorCode code, String detail, @Nullable UUID actorId);
}
