package io.github.kenercartagena.tps.audit.application;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Optional criteria to search the audit trail; {@code null} means any.
 *
 * @param from only events at or after this instant
 * @param to   only events before this instant
 */
public record AuditFilter(
        @Nullable UUID actorId,
        @Nullable String action,
        @Nullable String resourceType,
        @Nullable String resourceId,
        @Nullable Instant from,
        @Nullable Instant to) {
}
