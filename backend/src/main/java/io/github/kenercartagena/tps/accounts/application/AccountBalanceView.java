package io.github.kenercartagena.tps.accounts.application;

import io.github.kenercartagena.tps.shared.money.Currency;
import java.time.Instant;
import java.util.UUID;

/**
 * Balances of an account, as decimal strings.
 *
 * @param ledgerBalance    the sum of every posted movement
 * @param availableBalance what the holder can use: the ledger balance minus the money on
 *                         hold for pending payments
 * @param asOf             when the balances were read
 */
public record AccountBalanceView(
        UUID accountId,
        String accountNumber,
        Currency currency,
        String ledgerBalance,
        String availableBalance,
        Instant asOf) {
}
