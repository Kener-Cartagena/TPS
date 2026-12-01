package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.accounts.Accounts;
import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.ledger.LedgerBalance;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.money.Money;
import io.github.kenercartagena.tps.transactions.domain.TransactionsErrorCode;
import org.springframework.stereotype.Component;

/**
 * The one place that decides how much of an account's money can be used: its ledger
 * balance minus the money on hold for pending payments. Every debit (withdrawal, transfer,
 * reversal, payment) goes through it, so held money cannot be spent twice.
 *
 * <p>Call it after locking the account's ledger account: every hold is placed under that
 * lock, so the answer cannot change before the caller's transaction ends.
 */
@Component
class AvailableFunds {

    private final Accounts accounts;

    AvailableFunds(Accounts accounts) {
        this.accounts = accounts;
    }

    /** What the holder can use now. */
    Money of(OperableAccount account, LedgerBalance balance) {
        return balance.balance().minus(accounts.heldAmount(account));
    }

    /**
     * @throws BusinessRuleViolationException {@code INSUFFICIENT_FUNDS} if the account
     *         cannot pay the amount
     */
    void require(OperableAccount account, LedgerBalance balance, Money amount) {
        if (of(account, balance).compareTo(amount) < 0) {
            throw new BusinessRuleViolationException(TransactionsErrorCode.INSUFFICIENT_FUNDS,
                    "The account does not have enough funds for this operation.");
        }
    }
}
