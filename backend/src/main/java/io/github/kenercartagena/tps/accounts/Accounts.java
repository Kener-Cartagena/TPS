package io.github.kenercartagena.tps.accounts;

import io.github.kenercartagena.tps.shared.money.Money;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Customer accounts as other modules see them: the public API of the accounts module.
 * The transaction engine uses it to check, before moving money, that each account exists,
 * uses the right currency and allows the movement in its current status, and to hold the
 * money of operations that complete later.
 *
 * <p>Every method must be called inside the caller's database transaction: the locks and
 * holds belong to the operation, and commit or roll back with it.
 */
public interface Accounts {

    /**
     * Locks the accounts for a money movement and returns their current state.
     *
     * <p>Each account is locked with {@code SELECT ... FOR SHARE}, in ascending id order,
     * until the caller's transaction ends. Many movements can hold the lock on the same
     * account at once, but its status cannot change until they finish: a movement never
     * debits an account that was suspended after it checked the status.
     *
     * <p>Lock order across modules: accounts first (this method), then their ledger
     * accounts ({@code Ledger.lockForPosting}). Changing a status follows the same order,
     * so the two never deadlock.
     *
     * @return each account, by id
     * @throws io.github.kenercartagena.tps.shared.error.ResourceNotFoundException
     *         {@code ACCOUNT_NOT_FOUND} if an account does not exist
     */
    Map<UUID, OperableAccount> lockForOperation(Set<UUID> accountIds);

    /**
     * The money on hold in the account: the sum of its active holds. Its available
     * balance is its ledger balance minus this amount.
     *
     * <p>Read it <em>after</em> locking the account's ledger account
     * ({@code Ledger.lockForPosting}): every hold is placed under that lock, so the
     * answer includes every hold committed before, and no other hold can be placed until
     * the caller's transaction ends.
     */
    Money heldAmount(OperableAccount account);

    /**
     * Reserves part of the balance for an operation that completes later: the amount
     * stays in the ledger balance but is no longer available. The caller has already
     * checked, under the ledger lock, that the amount is available.
     *
     * @param transactionId the operation; it can hold money only once
     */
    void placeHold(UUID accountId, UUID transactionId, Money amount);

    /**
     * The operation completed: its held money left the account, with the journal entry
     * the caller posts in the same transaction.
     *
     * @throws IllegalStateException if the operation has no active hold
     */
    void captureHold(UUID transactionId);

    /**
     * The operation did not complete: its held money is available again.
     *
     * @throws IllegalStateException if the operation has no active hold
     */
    void releaseHold(UUID transactionId);
}
