package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.ledger.EntryDirection;
import io.github.kenercartagena.tps.ledger.SystemLedgerAccounts;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.transactions.application.MoneyMovement.Leg;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionRepository;
import io.github.kenercartagena.tps.transactions.domain.TransactionStatus;
import io.github.kenercartagena.tps.transactions.domain.TransactionStatusChangeRepository;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import io.github.kenercartagena.tps.transactions.domain.TransactionsErrorCode;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Undoes a completed deposit, withdrawal or transfer with a journal entry of its own that
 * moves the same amount back: the original entry is never changed or deleted, so the
 * ledger keeps the complete history.
 *
 * <p>The reversal's accounts are the original's, swapped ({@link TransactionRequest#reversalOf}):
 * what was credited is debited, and the other way round. A side without a customer
 * account is the settlement account of the currency, as for deposits and withdrawals.
 *
 * <p>Only one reversal of a transaction can complete. Its rules lock the original
 * ({@code FOR UPDATE}) before reading its status, so two reversals of the same transaction
 * at the same time run one after the other: the second one finds it {@code REVERSED} and
 * is rejected. A unique index on completed reversals guards the same rule in the database.
 */
@Component
class ReversalHandler implements OperationHandler {

    private final TransactionRepository transactions;
    private final TransactionStatusChangeRepository history;
    private final Clock clock;

    ReversalHandler(TransactionRepository transactions, TransactionStatusChangeRepository history,
            Clock clock) {
        this.transactions = transactions;
        this.history = history;
        this.clock = clock;
    }

    @Override
    public TransactionType type() {
        return TransactionType.REVERSAL;
    }

    @Override
    public MoneyMovement movementOf(Transaction reversal, Map<UUID, OperableAccount> accounts) {
        UUID settlement = SystemLedgerAccounts.settlement(reversal.getCurrency());
        UUID source = reversal.getSourceAccountId();
        UUID destination = reversal.getDestinationAccountId();
        Leg debit = source == null
                ? Leg.internal(settlement, EntryDirection.DEBIT)
                : Leg.customer(accounts.get(source), EntryDirection.DEBIT);
        Leg credit = destination == null
                ? Leg.internal(settlement, EntryDirection.CREDIT)
                : Leg.customer(accounts.get(destination), EntryDirection.CREDIT);
        return new MoneyMovement(
                OperationHandler.describe("Reversal of " + originalId(reversal), reversal),
                List.of(debit, credit));
    }

    /**
     * The original must be a completed deposit, withdrawal or transfer. Locks it until the
     * reversal ends.
     */
    @Override
    public void checkTypeRules(Transaction reversal) {
        UUID originalId = originalId(reversal);
        Transaction original = transactions.lockById(originalId).orElseThrow(() ->
                new IllegalStateException("Transaction " + originalId + " disappeared"));
        if (!original.getType().isReversible()) {
            throw new BusinessRuleViolationException(TransactionsErrorCode.TRANSACTION_NOT_REVERSIBLE,
                    "A %s cannot be reversed.".formatted(original.getType()));
        }
        if (original.getStatus() == TransactionStatus.REVERSED) {
            throw new BusinessRuleViolationException(TransactionsErrorCode.TRANSACTION_ALREADY_REVERSED,
                    "Transaction '%s' was already reversed.".formatted(originalId));
        }
        if (original.getStatus() != TransactionStatus.COMPLETED) {
            throw new BusinessRuleViolationException(TransactionsErrorCode.TRANSACTION_NOT_REVERSIBLE,
                    "Only a completed transaction can be reversed; transaction '%s' is %s."
                            .formatted(originalId, original.getStatus()));
        }
    }

    /** The original, already locked by {@link #checkTypeRules}, becomes {@code REVERSED}. */
    @Override
    public void onCompleted(Transaction reversal, @Nullable UUID actorId) {
        Transaction original = transactions.findById(originalId(reversal)).orElseThrow();
        history.save(original.markReversed(actorId, clock.instant()));
    }

    private static UUID originalId(Transaction reversal) {
        return Objects.requireNonNull(reversal.getReversedTransactionId());
    }
}
