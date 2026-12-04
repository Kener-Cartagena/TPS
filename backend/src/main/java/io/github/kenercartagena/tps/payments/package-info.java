/**
 * Payments module: payments to beneficiaries outside TPS, through a payment provider.
 *
 * <p>A payment is a {@code PAYMENT} transaction of the transactions module (which checks
 * the rules, holds the amount and moves the money) plus what this module adds: who is paid,
 * the calls to the provider, and the retries until the provider gives a final answer. The
 * provider is never called inside a database transaction, and an unknown outcome (a
 * timeout, a provider error) never releases the money: the same request is sent again,
 * with the same reference, until the provider answers. See ADR 0009 and
 * {@code docs/payments.md}.
 *
 * <ul>
 *   <li>{@code payments} (public) — {@link io.github.kenercartagena.tps.payments.PaymentReconciliation},
 *       what the reconciliation module needs: the payments sent to the provider, and
 *       settling them from the provider's statement (ADR 0010).</li>
 *   <li>{@code payments.domain} (internal) — payments, their provider attempts, error
 *       codes, persistence.</li>
 *   <li>{@code payments.application} (internal) — the payment use cases, the provider port
 *       ({@code PaymentProvider}), the retry policy and the background worker.</li>
 *   <li>{@code payments.provider} (internal) — the HTTP adapter of the provider.</li>
 *   <li>{@code payments.web} (internal) — REST controller and request bodies.</li>
 * </ul>
 *
 * <p>The module sits on top of {@code transactions}, through its public API
 * ({@code PaymentTransactions}); the reconciliation module sits on top of it.
 */
@ApplicationModule(displayName = "Payments",
        allowedDependencies = {"transactions", "identity", "shared :: error", "shared :: money", "shared :: web"})
package io.github.kenercartagena.tps.payments;

import org.springframework.modulith.ApplicationModule;
