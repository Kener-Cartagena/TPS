package io.github.kenercartagena.tps.shared.audit;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Something worth auditing just happened. Publish it with Spring's
 * {@code ApplicationEventPublisher} from inside the operation (and its database
 * transaction, if it has one): it is stored in the same transaction, so it is kept if, and
 * only if, the operation commits.
 *
 * <pre>{@code
 * events.publishEvent(AuditEvent.of(IdentityAuditAction.USER_CREATED, user.getId(), actorId,
 *         Map.of("role", user.getRole().name())));
 * }</pre>
 *
 * <p>The request id and the time are added when it is stored. Never put secrets in the
 * details (passwords, tokens, keys): they are kept forever and shown to auditors.
 *
 * @param resourceId the id of the resource it happened to; {@code null} if there is none
 *                   (e.g. a failed login of an unknown username)
 * @param actorId    the user who did it; {@code null} for TPS itself (a scheduled task, the
 *                   first administrator) or an anonymous caller
 * @param details    a few facts that explain it, e.g. {@code {"from": "ACTIVE", "to":
 *                   "SUSPENDED"}}; never {@code null}
 */
public record AuditEvent(
        AuditAction action,
        @Nullable String resourceId,
        @Nullable UUID actorId,
        Map<String, String> details) {

    public AuditEvent {
        Objects.requireNonNull(action, "action");
        details = Map.copyOf(Objects.requireNonNull(details, "details"));
    }

    public static AuditEvent of(AuditAction action, @Nullable Object resourceId, @Nullable UUID actorId,
            Map<String, String> details) {
        return new AuditEvent(action, resourceId == null ? null : resourceId.toString(), actorId, details);
    }

    public static AuditEvent of(AuditAction action, @Nullable Object resourceId, @Nullable UUID actorId) {
        return of(action, resourceId, actorId, Map.of());
    }
}
