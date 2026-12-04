/**
 * Public audit API of the shared module: how a module reports that something worth
 * auditing happened (a login, a user or an account changed, a reconciliation resolved).
 *
 * <p>A module publishes an {@link io.github.kenercartagena.tps.shared.audit.AuditEvent}
 * with Spring's {@code ApplicationEventPublisher}; the audit module stores it. The
 * publisher does not know the audit module exists. See ADR 0011.
 */
@NamedInterface("audit")
package io.github.kenercartagena.tps.shared.audit;

import org.springframework.modulith.NamedInterface;
