package io.github.kenercartagena.tps.accounts.application;

import io.github.kenercartagena.tps.accounts.Accounts;
import io.github.kenercartagena.tps.accounts.OperableAccount;
import io.github.kenercartagena.tps.accounts.domain.Account;
import io.github.kenercartagena.tps.accounts.domain.AccountHold;
import io.github.kenercartagena.tps.accounts.domain.AccountHoldRepository;
import io.github.kenercartagena.tps.accounts.domain.AccountRepository;
import io.github.kenercartagena.tps.accounts.domain.HoldStatus;
import io.github.kenercartagena.tps.shared.money.Money;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of the {@link Accounts} facade. {@code MANDATORY}: every method fails at
 * once if there is no transaction to hold its locks or its holds.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class AccountOperations implements Accounts {

    private final AccountRepository accounts;
    private final AccountHoldRepository holds;
    private final Clock clock;

    AccountOperations(AccountRepository accounts, AccountHoldRepository holds, Clock clock) {
        this.accounts = accounts;
        this.holds = holds;
        this.clock = clock;
    }

    @Override
    public Map<UUID, OperableAccount> lockForOperation(Set<UUID> accountIds) {
        Map<UUID, OperableAccount> locked = new LinkedHashMap<>();
        accountIds.stream().sorted().forEach(id -> {
            Account account = accounts.lockForShareById(id)
                    .orElseThrow(() -> AccountService.notFound(id));
            locked.put(id, new OperableAccount(account.getId(), account.getAccountNumber().value(),
                    account.getCurrency(), account.getStatus(), account.getLedgerAccountId()));
        });
        return locked;
    }

    @Override
    public Money heldAmount(OperableAccount account) {
        return Money.of(holds.sumByAccountIdAndStatus(account.id(), HoldStatus.ACTIVE), account.currency());
    }

    @Override
    public void placeHold(UUID accountId, UUID transactionId, Money amount) {
        holds.save(AccountHold.place(accountId, transactionId, amount, clock.instant()));
    }

    @Override
    public void captureHold(UUID transactionId) {
        holdOf(transactionId).capture(clock.instant());
    }

    @Override
    public void releaseHold(UUID transactionId) {
        holdOf(transactionId).release(clock.instant());
    }

    private AccountHold holdOf(UUID transactionId) {
        return holds.findByTransactionId(transactionId).orElseThrow(() ->
                new IllegalStateException("Transaction " + transactionId + " has no hold"));
    }
}
