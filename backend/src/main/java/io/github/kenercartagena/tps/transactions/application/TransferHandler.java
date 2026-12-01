package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.ledger.EntryDirection;
import io.github.kenercartagena.tps.transactions.application.MoneyMovement.Leg;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Money moves between two customer accounts. What TPS owes the source holder shrinks
 * (debit) and what it owes the destination holder grows by the same amount (credit), in
 * one journal entry: one side never moves without the other. The money TPS holds does not
 * change, so the settlement account is not involved.
 */
@Component
class TransferHandler implements OperationHandler {

    @Override
    public TransactionType type() {
        return TransactionType.TRANSFER;
    }

    @Override
    public MoneyMovement movementOf(Transaction transaction, Map<UUID, OperableAccount> accounts) {
        OperableAccount source = accounts.get(Objects.requireNonNull(transaction.getSourceAccountId()));
        OperableAccount destination = accounts.get(
                Objects.requireNonNull(transaction.getDestinationAccountId()));
        return new MoneyMovement(OperationHandler.describe("Transfer", transaction), List.of(
                Leg.customer(source, EntryDirection.DEBIT),
                Leg.customer(destination, EntryDirection.CREDIT)));
    }
}
