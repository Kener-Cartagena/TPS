/**
 * Simulator module: a payment provider that does not exist, so TPS can be developed,
 * tested and shown without a real one (ADR 0009).
 *
 * <p>It plays the provider's side, outside the TPS API ({@code /simulator/v1}, never under
 * {@code /api}): it has its own API key, its own records, and deduplicates payments by
 * the reference TPS sends. Its behaviour is chosen by the beneficiary's account number, so
 * every situation the payments module must survive (a decline, a pending payment, a
 * timeout, provider errors, a refused request) can be reproduced on purpose; see
 * {@code docs/payments.md}. Payments talks to it over HTTP, exactly as it would to a real
 * provider. It also publishes a daily statement of the payments it received, which the
 * reconciliation module reads (with scenarios that make the statement disagree on
 * purpose; see {@code docs/reconciliation.md}).
 *
 * <ul>
 *   <li>{@code simulator.domain} (internal) — the simulated payments and their scenarios.</li>
 *   <li>{@code simulator.application} (internal) — what the provider answers.</li>
 *   <li>{@code simulator.web} (internal) — its HTTP API and its API key check.</li>
 * </ul>
 *
 * <p>It depends on no other module, and no module depends on it: it is a stand-in for a
 * system outside TPS.
 */
@ApplicationModule(displayName = "Payment provider simulator", allowedDependencies = {})
package io.github.kenercartagena.tps.simulator;

import org.springframework.modulith.ApplicationModule;
