package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.Accounts;
import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.ledger.Ledger;
import io.github.kenercartagena.tps.ledger.PostedJournalEntry;
import io.github.kenercartagena.tps.shared.error.ErrorCode;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.PaymentOrder;
import io.github.kenercartagena.tps.transactions.PaymentSubmission;
import io.github.kenercartagena.tps.transactions.PaymentTransaction;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionRepository;
import io.github.kenercartagena.tps.transactions.domain.TransactionStatusChangeRepository;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link PaymentTransactions}: payments go through the same engine as
 * every other operation ({@link TransactionEngine}), which holds their amount and leaves
 * them {@code PENDING}; this class settles them once the provider has answered.
 *
 * <p>Settling locks in the global order, like every operation: the customer account
 * ({@code FOR SHARE}), then the transaction ({@code FOR UPDATE}), then the ledger accounts
 * (when posting). The account ids are read without loading the transaction, so the lock
 * reads its latest committed state. A transaction that is no longer {@code PENDING} is
 * returned unchanged: an answer applied twice, or two answers applied at once (a request
 * and a background retry), move money at most once.
 */
@Service
class PaymentTransactionService implements PaymentTransactions {

    private static final Logger log = LoggerFactory.getLogger(PaymentTransactionService.class);

    private final TransactionEngine engine;
    private final TransactionQueries queries;
    private final TransactionRepository transactions;
    private final TransactionStatusChangeRepository history;
    private final Accounts accounts;
    private final Ledger ledger;
    private final OperationHandlers handlers;
    private final LockTimeout lockTimeout;
    private final Clock clock;

    PaymentTransactionService(TransactionEngine engine, TransactionQueries queries,
            TransactionRepository transactions, TransactionStatusChangeRepository history,
            Accounts accounts, Ledger ledger, OperationHandlers handlers, LockTimeout lockTimeout,
            Clock clock) {
        this.engine = engine;
        this.queries = queries;
        this.transactions = transactions;
        this.history = history;
        this.accounts = accounts;
        this.ledger = ledger;
        this.handlers = handlers;
        this.lockTimeout = lockTimeout;
        this.clock = clock;
    }

    @Override
    public PaymentSubmission submit(PaymentOrder order, IdempotencyKey key, UUID actorId,
            Consumer<PaymentTransaction> record) {
        TransactionRequest request = TransactionRequest.payment(order.sourceAccountId(), order.amount(),
                order.beneficiary(), order.description());
        TransactionOutcome outcome = engine.submit(request, key, actorId,
                transaction -> record.accept(viewOf(transaction)));
        if (outcome.transaction().type() != TransactionType.PAYMENT) {
            // Unreachable: a key used for another type has a different fingerprint, so the
            // engine refuses it before answering.
            throw new IllegalStateException("Transaction " + outcome.transaction().id() + " is not a payment");
        }
        return new PaymentSubmission(viewOf(outcome.transaction()), outcome.replayed());
    }

    @Override
    public PaymentTransaction get(UUID transactionId) {
        TransactionView transaction = queries.get(transactionId);
        if (transaction.type() != TransactionType.PAYMENT) {
            throw TransactionQueries.notFound(transactionId);
        }
        return viewOf(transaction);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaymentTransaction> getAll(Collection<UUID> transactionIds) {
        return transactions.findAllById(transactionIds).stream()
                .filter(transaction -> transaction.getType() == TransactionType.PAYMENT)
                .map(PaymentTransactionService::viewOf)
                .toList();
    }

    @Override
    public Page<PaymentTransaction> list(@Nullable UUID accountId, @Nullable TransactionStatus status,
            int page, int size) {
        return queries.list(new TransactionFilter(accountId, TransactionType.PAYMENT, status), page, size)
                .map(PaymentTransactionService::viewOf);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentTransaction lock(UUID transactionId) {
        return viewOf(lockPayment(transactionId).transaction());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentTransaction complete(UUID transactionId, @Nullable UUID actorId) {
        Locked locked = lockPayment(transactionId);
        Transaction transaction = locked.transaction();
        if (transaction.getStatus() == TransactionStatus.PENDING) {
            history.save(transaction.start(actorId, clock.instant()));
            MoneyMovement movement = handlers.of(transaction.getType()).movementOf(transaction, locked.accounts());
            PostedJournalEntry entry = ledger.post(movement.toJournalEntry(transaction.getAmount(),
                    transaction.getId().toString(), actorId));
            accounts.captureHold(transaction.getId());
            history.save(transaction.complete(entry.journalEntryId(), actorId, clock.instant()));
            log.info("Payment {} ({}) completed with journal entry {}", transaction.getId(),
                    transaction.getAmount(), entry.journalEntryId());
        }
        return viewOf(transaction);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentTransaction decline(UUID transactionId, ErrorCode code, String detail,
            @Nullable UUID actorId) {
        Transaction transaction = lockPayment(transactionId).transaction();
        if (transaction.getStatus() == TransactionStatus.PENDING) {
            history.save(transaction.reject(code.code(), detail, actorId, clock.instant()));
            accounts.releaseHold(transaction.getId());
            log.info("Payment {} declined: {}", transaction.getId(), code.code());
        }
        return viewOf(transaction);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentTransaction fail(UUID transactionId, ErrorCode code, String detail,
            @Nullable UUID actorId) {
        Transaction transaction = lockPayment(transactionId).transaction();
        if (transaction.getStatus() == TransactionStatus.PENDING) {
            history.save(transaction.fail(code.code(), detail, actorId, clock.instant()));
            accounts.releaseHold(transaction.getId());
            log.warn("Payment {} failed: {}", transaction.getId(), code.code());
        }
        return viewOf(transaction);
    }

    /** Locks the account, then the payment, in the global lock order. */
    private Locked lockPayment(UUID transactionId) {
        lockTimeout.applyToCurrentTransaction();
        TransactionRepository.AccountIds ids = transactions.findAccountIdsById(transactionId)
                .orElseThrow(() -> TransactionQueries.notFound(transactionId));
        Map<UUID, OperableAccount> locked = accounts.lockForOperation(ids.asSet());
        Transaction transaction = transactions.lockById(transactionId)
                .orElseThrow(() -> TransactionQueries.notFound(transactionId));
        if (transaction.getType() != TransactionType.PAYMENT) {
            throw new IllegalArgumentException("Transaction " + transactionId + " is not a payment");
        }
        return new Locked(transaction, locked);
    }

    private record Locked(Transaction transaction, Map<UUID, OperableAccount> accounts) {
    }

    private static PaymentTransaction viewOf(Transaction transaction) {
        return viewOf(TransactionView.of(transaction));
    }

    private static PaymentTransaction viewOf(TransactionView view) {
        return new PaymentTransaction(view.id(), view.status(), view.amount(), view.currency(),
                Objects.requireNonNull(view.sourceAccountId()), view.description(), view.journalEntryId(),
                view.rejectionCode(), view.rejectionDetail(), view.createdBy(), view.createdAt(),
                view.updatedAt(), view.processedAt());
    }
}
