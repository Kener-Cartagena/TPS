/**
 * Accounts module: account holders and their customer accounts.
 *
 * <p>An account has a number, a type, a currency and a status; its balance and movements
 * are kept by its own ledger account (a {@code LIABILITY}: money TPS owes the holder),
 * opened through the {@link io.github.kenercartagena.tps.ledger.Ledger} facade together
 * with the account. Part of the balance can be <em>on hold</em> for a pending payment: it
 * is still in the ledger balance, but not available (ADR 0009).
 *
 * <ul>
 *   <li>{@code accounts} (public) — {@link io.github.kenercartagena.tps.accounts.Accounts},
 *       the facade the transaction engine uses to lock accounts, check their status
 *       before moving money, and hold money for pending payments; {@link io.github.kenercartagena.tps.accounts.OperableAccount}
 *       and {@link io.github.kenercartagena.tps.accounts.AccountStatus}, with the movements
 *       each status allows.</li>
 *   <li>{@code accounts.domain} (internal) — holders, accounts, account numbers, status
 *       history, holds, persistence.</li>
 *   <li>{@code accounts.application} (internal) — use cases, read models and the facade
 *       implementation.</li>
 *   <li>{@code accounts.web} (internal) — REST controllers and request bodies.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Accounts",
        allowedDependencies = {"ledger", "identity", "shared :: audit", "shared :: error", "shared :: money",
                "shared :: web"})
package io.github.kenercartagena.tps.accounts;

import org.springframework.modulith.ApplicationModule;
