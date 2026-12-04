package io.github.kenercartagena.tps.audit.application;

import io.github.kenercartagena.tps.shared.audit.AuditEvent;
import io.github.kenercartagena.tps.shared.web.RequestContext;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores every {@link AuditEvent} published by any module.
 *
 * <p>The listener is synchronous on purpose: it runs in the thread, and the database
 * transaction, of the operation that published the event. The event is therefore kept if,
 * and only if, the operation commits: an operation that fails leaves no event behind, and
 * an event cannot be lost after its operation committed. Without a transaction (a failed
 * login, access denied) it is stored on its own, at once. If storing it fails, the
 * operation fails too: nothing auditable happens without its trace.
 *
 * <p>Plain SQL (append-only, no entity to manage); the details are stored as JSONB.
 */
@Component
class AuditTrail {

    private static final Logger log = LoggerFactory.getLogger(AuditTrail.class);

    private static final String INSERT = """
            INSERT INTO audit_events (occurred_at, action, resource_type, resource_id, actor_id,
                                      request_id, details)
            VALUES (:occurredAt, :action, :resourceType, :resourceId, :actorId, :requestId,
                    CAST(:details AS jsonb))""";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    AuditTrail(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @EventListener
    void record(AuditEvent event) {
        jdbc.sql(INSERT)
                .param("occurredAt", Timestamp.from(clock.instant()))
                .param("action", event.action().code())
                .param("resourceType", event.action().resourceType())
                .param("resourceId", event.resourceId())
                .param("actorId", event.actorId())
                .param("requestId", RequestContext.requestId())
                // Sorted keys: the same details are always stored the same way.
                .param("details", json.writeValueAsString(new TreeMap<>(event.details())))
                .update();
        log.debug("Audit event {} on {} {} by {}", event.action().code(), event.action().resourceType(),
                event.resourceId(), event.actorId());
    }
}
