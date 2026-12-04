package io.github.kenercartagena.tps.audit.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An event of the audit trail, as auditors read it.
 *
 * @param action       what happened, e.g. {@code USER_CREATED}
 * @param resourceType the kind of resource, e.g. {@code USER}
 * @param resourceId   the id of the resource; {@code null} if there is none
 * @param actorId      who did it; {@code null} for TPS itself or an anonymous caller
 * @param requestId    the {@code X-Request-Id} of the request it happened in, to find its
 *                     log lines; {@code null} outside a request
 * @param details      a few facts that explain it
 */
public record AuditEventView(
        UUID id,
        Instant occurredAt,
        String action,
        String resourceType,
        @Nullable String resourceId,
        @Nullable UUID actorId,
        @Nullable String requestId,
        Map<String, String> details) {
}
