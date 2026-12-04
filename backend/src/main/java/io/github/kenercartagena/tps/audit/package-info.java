/**
 * Audit module: the audit trail of TPS, who did what and when outside the books.
 *
 * <p>Other modules publish an {@link io.github.kenercartagena.tps.shared.audit.AuditEvent}
 * when something worth auditing happens (a login, access denied, a user or an account
 * changed, a reconciliation resolved); this module stores it, in the same database
 * transaction, in an append-only table, and lets auditors read it. Money movements are
 * not repeated here: transactions and the ledger already keep their own immutable
 * history. See ADR 0011.
 *
 * <ul>
 *   <li>{@code audit.application} (internal) — stores the events and reads them back.</li>
 *   <li>{@code audit.web} (internal) — the read-only REST API for auditors.</li>
 * </ul>
 *
 * <p>No module depends on it: they only know the event, from the shared module.
 */
@ApplicationModule(displayName = "Audit",
        allowedDependencies = {"identity", "shared :: audit", "shared :: error", "shared :: web"})
package io.github.kenercartagena.tps.audit;

import org.springframework.modulith.ApplicationModule;
