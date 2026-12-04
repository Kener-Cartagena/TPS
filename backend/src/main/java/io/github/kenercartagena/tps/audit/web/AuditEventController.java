package io.github.kenercartagena.tps.audit.web;

import io.github.kenercartagena.tps.audit.application.AuditEventView;
import io.github.kenercartagena.tps.audit.application.AuditFilter;
import io.github.kenercartagena.tps.audit.application.AuditQueries;
import io.github.kenercartagena.tps.identity.Permissions;
import io.github.kenercartagena.tps.shared.web.ApiPaths;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The audit trail, for auditors: read-only, nothing in it can be changed. */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/audit-events")
@Tag(name = "Audit")
class AuditEventController {

    private static final String CODE = "^[A-Z][A-Z0-9_]*$";
    private static final String INVALID_CODE = "must be an UPPER_SNAKE_CASE code";

    private final AuditQueries queries;

    AuditEventController(AuditQueries queries) {
        this.queries = queries;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.AUDIT_READ + "')")
    @Operation(summary = "Search the audit trail", description = """
            Who did what and when, outside the books: logins (LOGIN_SUCCEEDED, \
            LOGIN_FAILED, USER_LOCKED), ACCESS_DENIED, changes to users (USER_CREATED, \
            USER_ROLE_CHANGED, USER_STATUS_CHANGED, PASSWORD_CHANGED) and to accounts \
            (ACCOUNT_HOLDER_REGISTERED, ACCOUNT_OPENED, ACCOUNT_STATUS_CHANGED), and \
            reconciliations (RECONCILIATION_RUN_COMPLETED, RECONCILIATION_RUN_FAILED, \
            RECONCILIATION_ITEM_RESOLVED). Money movements have their own history under \
            /transactions. Newest first. Optional filters: actorId, action, resourceType, \
            resourceId, from (inclusive) and to (exclusive), as ISO-8601 instants. \
            Requires AUDIT_READ.""")
    public PagedModel<AuditEventView> searchAuditEvents(
            @RequestParam(required = false) @Nullable UUID actorId,
            @RequestParam(required = false) @Nullable @Pattern(regexp = CODE, message = INVALID_CODE)
            String action,
            @RequestParam(required = false) @Nullable @Pattern(regexp = CODE, message = INVALID_CODE)
            String resourceType,
            @RequestParam(required = false) @Nullable @Size(max = 64) String resourceId,
            @RequestParam(required = false) @Nullable Instant from,
            @RequestParam(required = false) @Nullable Instant to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(queries.list(new AuditFilter(actorId, action, resourceType, resourceId, from, to),
                page, size));
    }
}
