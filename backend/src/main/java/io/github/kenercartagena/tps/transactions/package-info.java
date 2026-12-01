/**
 * Transactions module: the transaction engine of TPS.
 *
 * <p>Every financial operation requested through the API (a deposit, a withdrawal, a
 * transfer, a reversal, a payment) becomes a <em>transaction</em> with a controlled
 * lifecycle. The engine checks the accounts and the funds, posts the journal entry to the
 * ledger, and records the outcome, all in one database transaction; a payment is held
 * first and completed when its provider confirms. Retries are safe: every request carries
 * an idempotency key, and a repeated key returns the result of the first request instead
 * of moving money again. A completed transaction is corrected by a reversal, a
 * transaction of its own; nothing is ever changed or deleted. See
 * {@code docs/transactions.md}, ADR 0007, ADR 0008 and ADR 0009.
 *
 * <ul>
 *   <li>{@code transactions} (public) — {@link io.github.kenercartagena.tps.transactions.PaymentTransactions},
 *       the API the payments module uses to submit a payment and settle it once the
 *       provider has answered, with its types; {@link io.github.kenercartagena.tps.transactions.IdempotencyKey}
 *       and {@link io.github.kenercartagena.tps.transactions.TransactionStatus}.</li>
 *   <li>{@code transactions.domain} (internal) — the {@code Transaction} aggregate, its
 *       types and their allowed transitions, request fingerprints, persistence.</li>
 *   <li>{@code transactions.application} (internal) — the engine: idempotency, locking,
 *       validation, holds, posting; one handler per transaction type; read models.</li>
 *   <li>{@code transactions.web} (internal) — REST controllers and request bodies.</li>
 * </ul>
 *
 * <p>The module sits on top of {@code accounts} (status, currency and holds of each
 * account) and {@code ledger} (balances and postings); neither of them knows it exists.
 * The payments module sits on top of it.
 */
@ApplicationModule(displayName = "Transactions",
        allowedDependencies = {"accounts", "ledger", "identity",
                "shared :: error", "shared :: money", "shared :: web"})
package io.github.kenercartagena.tps.transactions;

import org.springframework.modulith.ApplicationModule;
