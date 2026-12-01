package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.Accounts;
import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.ledger.EntryDirection;
import io.github.kenercartagena.tps.ledger.Ledger;
import io.github.kenercartagena.tps.ledger.LedgerBalance;
import io.github.kenercartagena.tps.ledger.PostedJournalEntry;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.application.MoneyMovement.Leg;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionRepository;
import io.github.kenercartagena.tps.transactions.domain.TransactionStatusChange;
import io.github.kenercartagena.tps.transactions.domain.TransactionStatusChangeRepository;
import io.github.kenercartagena.tps.transactions.domain.TransactionsErrorCode;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processes one transaction in <strong>one database transaction</strong>: it is recorded,
 * checked and executed, and its outcome stored, or nothing at all happens.
 *
 * <ol>
 *   <li>Limit lock waits ({@code lock_timeout}).</li>
 *   <li>Lock the customer accounts ({@code FOR SHARE}): their status cannot change now.</li>
 *   <li>Insert the transaction ({@code CREATED}). Its idempotency key is unique: a
 *       concurrent request with the same key waits here until this one ends.</li>
 *   <li>{@code PROCESSING} (a payment stays {@code CREATED}: it is not executed now):
 *       check the rules of the type, which may lock rows of their own (a reversal locks
 *       its original, {@code FOR UPDATE}).</li>
 *   <li>Lock the ledger accounts ({@code FOR UPDATE}) and check the common rules with the
 *       balances that cannot change any more.</li>
 *   <li>A rule fails: {@code REJECTED} with its code, and the transaction commits
 *       normally, so the rejection is recorded and a retry gets the same answer.</li>
 *   <li>Every rule passes:
 *     <ul>
 *       <li>a type that settles later (a payment): hold the amount, then
 *           {@code PENDING}. The money moves when the provider confirms
 *           ({@link PaymentTransactionService});</li>
 *       <li>any other: post the journal entry, then {@code COMPLETED}, then what else the
 *           type changes (a reversal marks its original {@code REVERSED}).</li>
 *     </ul>
 *   </li>
 * </ol>
 *
 * <p>Every operation takes its locks in this order: customer accounts, its own
 * transaction row, the rows of its type's rules, ledger accounts. The same order
 * everywhere means no two operations can deadlock.
 *
 * <p>Why rules are checked <em>before</em> posting, instead of letting the ledger reject
 * the entry: an exception that leaves a {@code @Transactional} method of another bean (like
 * {@code Ledger.post}) marks the whole transaction rollback-only, even if it is caught. The
 * rejection could not be committed. The rules are therefore checked in plain Java here; the
 * ledger's own checks stay as a second line of defense.
 *
 * <p>Any other failure (account not found, lock timeout, a bug) rolls everything back:
 * nothing is recorded, the idempotency key stays free, and retrying is safe.
 */
@Component
class TransactionProcessor {

    private static final Logger log = LoggerFactory.getLogger(TransactionProcessor.class);

    private final TransactionRepository transactions;
    private final TransactionStatusChangeRepository history;
    private final Accounts accounts;
    private final Ledger ledger;
    private final AvailableFunds availableFunds;
    private final LockTimeout lockTimeout;
    private final OperationHandlers handlers;
    private final Clock clock;

    TransactionProcessor(TransactionRepository transactions, TransactionStatusChangeRepository history,
            Accounts accounts, Ledger ledger, AvailableFunds availableFunds, LockTimeout lockTimeout,
            OperationHandlers handlers, Clock clock) {
        this.transactions = transactions;
        this.history = history;
        this.accounts = accounts;
        this.ledger = ledger;
        this.availableFunds = availableFunds;
        this.lockTimeout = lockTimeout;
        this.handlers = handlers;
        this.clock = clock;
    }

    /**
     * @param onRecorded called with the transaction once its outcome is known, before the
     *                   database transaction commits: what it stores commits or rolls back
     *                   with the transaction
     */
    @Transactional
    public Transaction process(TransactionRequest request, IdempotencyKey key, UUID actorId,
            Consumer<Transaction> onRecorded) {
        lockTimeout.applyToCurrentTransaction();
        Map<UUID, OperableAccount> locked = accounts.lockForOperation(request.accountIds());

        Transaction transaction = Transaction.create(request.type(), request.amount(),
                request.sourceAccountId(), request.destinationAccountId(),
                request.reversedTransactionId(), request.description(), key, request.fingerprint(),
                actorId, clock.instant());
        // Flush now: a duplicate key fails (or waits for the other request) here, before
        // any balance is locked.
        transactions.saveAndFlush(transaction);
        history.save(TransactionStatusChange.creation(transaction));
        boolean settlesLater = transaction.getType().settlesLater();
        if (!settlesLater) {
            history.save(transaction.start(actorId, clock.instant()));
        }

        OperationHandler handler = handlers.of(transaction.getType());
        MoneyMovement movement = handler.movementOf(transaction, locked);
        BusinessRuleViolationException rule = brokenRule(handler, transaction, movement);
        if (rule != null) {
            history.save(transaction.reject(rule.getErrorCode().code(), rule.getMessage(), actorId,
                    clock.instant()));
            log.info("Transaction {} ({}) rejected: {}", transaction.getId(), transaction.getType(),
                    rule.getErrorCode().code());
        } else if (settlesLater) {
            hold(transaction, movement);
            history.save(transaction.awaitSettlement(actorId, clock.instant()));
            log.info("Transaction {} ({} {}) pending: amount on hold", transaction.getId(),
                    transaction.getType(), transaction.getAmount());
        } else {
            PostedJournalEntry entry = ledger.post(movement.toJournalEntry(transaction.getAmount(),
                    transaction.getId().toString(), actorId));
            history.save(transaction.complete(entry.journalEntryId(), actorId, clock.instant()));
            handler.onCompleted(transaction, actorId);
            log.info("Transaction {} ({} {}) completed with journal entry {}", transaction.getId(),
                    transaction.getType(), transaction.getAmount(), entry.journalEntryId());
        }
        onRecorded.accept(transaction);
        return transaction;
    }

    /**
     * Checks the rules of the type, locks the ledger accounts, then checks the common rules.
     * Only the plain-Java checks are inside a {@code try}: the ledger lock is a
     * {@code @Transactional} call of another bean, and must never be the source of a
     * rejection (see the class comment).
     *
     * @return the first rule that refuses the transaction, or {@code null} if all pass
     */
    private @Nullable BusinessRuleViolationException brokenRule(OperationHandler handler,
            Transaction transaction, MoneyMovement movement) {
        try {
            handler.checkTypeRules(transaction);
        } catch (BusinessRuleViolationException rule) {
            return rule;
        }
        Map<UUID, LedgerBalance> balances = ledger.lockForPosting(movement.ledgerAccountIds());
        try {
            checkRules(transaction, movement, balances);
        } catch (BusinessRuleViolationException rule) {
            return rule;
        }
        return null;
    }

    /**
     * The rules every movement must pass, for each customer account it touches: the status
     * allows the direction, the currency matches, and a debited account has the available
     * funds. Plain Java on locked data, so the answer cannot change before the posting.
     *
     * @throws BusinessRuleViolationException the first rule that fails
     */
    private void checkRules(Transaction transaction, MoneyMovement movement,
            Map<UUID, LedgerBalance> balances) {
        for (Leg leg : movement.legs()) {
            OperableAccount account = leg.customerAccount();
            if (account == null) {
                continue;
            }
            if (leg.direction() == EntryDirection.DEBIT) {
                account.requireDebitable();
            } else {
                account.requireCreditable();
            }
            if (account.currency() != transaction.getCurrency()) {
                throw new BusinessRuleViolationException(TransactionsErrorCode.CURRENCY_MISMATCH,
                        "The account is in %s, but the transaction is in %s."
                                .formatted(account.currency(), transaction.getCurrency()));
            }
            if (leg.direction() == EntryDirection.DEBIT) {
                availableFunds.require(account, balances.get(account.ledgerAccountId()),
                        transaction.getAmount());
            }
        }
    }

    /**
     * Holds the amount in every customer account the movement will debit, while the ledger
     * accounts are still locked: no other operation can spend it in between.
     */
    private void hold(Transaction transaction, MoneyMovement movement) {
        for (Leg leg : movement.legs()) {
            OperableAccount account = leg.customerAccount();
            if (account != null && leg.direction() == EntryDirection.DEBIT) {
                accounts.placeHold(account.id(), transaction.getId(), transaction.getAmount());
            }
        }
    }
}
