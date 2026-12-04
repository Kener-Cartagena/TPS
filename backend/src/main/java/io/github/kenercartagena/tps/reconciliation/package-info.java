/**
 * Reconciliation module: compares the payments of TPS with the provider's own records,
 * and reports what does not match (ADR 0010).
 *
 * <p>Once a day (and whenever an operator asks), a <em>run</em> reads the provider's
 * statement of a day and compares it, payment reference by payment reference, with the
 * payments TPS sent that day. A payment TPS never got a final answer for is settled with
 * what the statement says; every other difference (a payment missing on one side, another
 * amount, a contradicting status, a duplicate) is a <em>discrepancy</em> that stays open
 * until a person resolves it. Runs, the statements they read and their results are kept
 * as history. See {@code docs/reconciliation.md}.
 *
 * <ul>
 *   <li>{@code reconciliation.domain} (internal) — runs, statement lines, results and
 *       their reviews, persistence.</li>
 *   <li>{@code reconciliation.application} (internal) — the matching rules, the runs, the
 *       resolutions, the statement port ({@code ProviderStatements}) and the daily
 *       schedule.</li>
 *   <li>{@code reconciliation.provider} (internal) — the HTTP adapter of the provider's
 *       statement API.</li>
 *   <li>{@code reconciliation.web} (internal) — REST controller and request bodies.</li>
 * </ul>
 *
 * <p>The module sits on top of {@code payments}, through its public API
 * ({@code PaymentReconciliation}); nothing depends on it.
 */
@ApplicationModule(displayName = "Reconciliation",
        allowedDependencies = {"payments", "transactions", "identity", "shared :: audit", "shared :: error",
                "shared :: money", "shared :: web"})
package io.github.kenercartagena.tps.reconciliation;

import org.springframework.modulith.ApplicationModule;
