package io.github.kenercartagena.tps.audit.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Reads the audit trail, newest first. */
@Service
@Transactional(readOnly = true)
public class AuditQueries {

    private static final String COLUMNS = """
            SELECT id, occurred_at, action, resource_type, resource_id, actor_id, request_id,
                   details::text AS details
              FROM audit_events""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditQueries(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** One page of the events that match the filter, newest first. */
    public Page<AuditEventView> list(AuditFilter filter, int page, int size) {
        List<String> conditions = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (filter.actorId() != null) {
            conditions.add("actor_id = :actorId");
            params.put("actorId", filter.actorId());
        }
        if (filter.action() != null) {
            conditions.add("action = :action");
            params.put("action", filter.action());
        }
        if (filter.resourceType() != null) {
            conditions.add("resource_type = :resourceType");
            params.put("resourceType", filter.resourceType());
        }
        if (filter.resourceId() != null) {
            conditions.add("resource_id = :resourceId");
            params.put("resourceId", filter.resourceId());
        }
        if (filter.from() != null) {
            conditions.add("occurred_at >= :from");
            params.put("from", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            conditions.add("occurred_at < :to");
            params.put("to", Timestamp.from(filter.to()));
        }
        // Only fixed fragments are concatenated; every value is a bound parameter.
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);

        long total = jdbc.sql("SELECT count(*) FROM audit_events" + where).params(params)
                .query(Long.class).single();
        List<AuditEventView> events = jdbc.sql(COLUMNS + where
                        + " ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .param("limit", size)
                .param("offset", (long) page * size)
                .query(this::view)
                .list();
        return new PageImpl<>(events, PageRequest.of(page, size), total);
    }

    private AuditEventView view(ResultSet row, int rowNumber) throws SQLException {
        return new AuditEventView(row.getObject("id", UUID.class),
                row.getTimestamp("occurred_at").toInstant(), row.getString("action"),
                row.getString("resource_type"), row.getString("resource_id"),
                row.getObject("actor_id", UUID.class), row.getString("request_id"),
                details(row.getString("details")));
    }

    private Map<String, String> details(String details) {
        Map<?, ?> parsed = json.readValue(details, Map.class);
        Map<String, String> values = new LinkedHashMap<>();
        parsed.forEach((key, value) -> values.put(String.valueOf(key), String.valueOf(value)));
        return values;
    }
}
