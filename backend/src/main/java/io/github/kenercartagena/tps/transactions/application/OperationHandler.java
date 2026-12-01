package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What is specific to one transaction type (Strategy pattern): how it moves money and,
 * optionally, its own rules and what else changes when it completes. The engine
 * ({@link TransactionProcessor}) does everything else the same way for every type:
 * idempotency, locking, the status and funds rules, posting, the lifecycle.
 *
 * <p>A new type is a new handler; the engine does not change. Every
 * {@link TransactionType} must have exactly one handler, or the application does not
 * start.
 */
interface OperationHandler {

    TransactionType type();

    /**
     * @param accounts the customer accounts of the transaction, locked, by id
     */
    MoneyMovement movementOf(Transaction transaction, Map<UUID, OperableAccount> accounts);

    /**
     * Rules of this type only, checked in the transaction's database transaction before the
     * ledger accounts are locked and the common rules are checked. A handler may lock here
     * the rows its rules depend on (that is their place in the global lock order). The rule
     * itself is plain Java on data already read: a {@code @Transactional} method of
     * another bean must never be what throws the rejection, or it could not be committed
     * (ADR 0007). None by default.
     *
     * @throws BusinessRuleViolationException the rule that refuses the transaction
     */
    default void checkTypeRules(Transaction transaction) {
    }

    /**
     * What else changes once the transaction is {@code COMPLETED}, in the same database
     * transaction (e.g. a reversal marks its original as reversed). Nothing by default.
     */
    default void onCompleted(Transaction transaction, @Nullable UUID actorId) {
    }

    /** The journal entry description: what happened, plus the client's note if any. */
    static String describe(String operation, Transaction transaction) {
        String note = transaction.getDescription();
        return note == null ? operation : operation + ": " + note;
    }
}
