package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.ledger.EntryDirection;
import io.github.kenercartagena.tps.ledger.SystemLedgerAccounts;
import io.github.kenercartagena.tps.transactions.application.MoneyMovement.Leg;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * A payment to a beneficiary outside TPS. When the provider pays, the money leaves the
 * customer account and TPS's bank account, like a withdrawal: debit the customer account,
 * credit the settlement account. Until then the amount is only held ({@code PENDING}):
 * the engine checks the rules and holds it, and {@link PaymentTransactionService} posts
 * this movement once the provider confirms.
 */
@Component
class PaymentHandler implements OperationHandler {

    @Override
    public TransactionType type() {
        return TransactionType.PAYMENT;
    }

    @Override
    public MoneyMovement movementOf(Transaction transaction, Map<UUID, OperableAccount> accounts) {
        OperableAccount source = accounts.get(Objects.requireNonNull(transaction.getSourceAccountId()));
        return new MoneyMovement(OperationHandler.describe("Payment", transaction), List.of(
                Leg.customer(source, EntryDirection.DEBIT),
                Leg.internal(SystemLedgerAccounts.settlement(transaction.getCurrency()), EntryDirection.CREDIT)));
    }
}
