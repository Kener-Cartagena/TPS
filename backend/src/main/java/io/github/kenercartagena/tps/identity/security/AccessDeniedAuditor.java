package io.github.kenercartagena.tps.identity.security;

import io.github.kenercartagena.tps.identity.application.IdentityAuditAction;
import io.github.kenercartagena.tps.shared.audit.AuditEvent;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.security.authorization.ExpressionAuthorizationDecision;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Records in the audit trail every operation an authenticated user was refused (403):
 * someone trying what their role does not allow is worth an auditor's attention.
 *
 * <p>Spring Security publishes an {@link AuthorizationDeniedEvent} for every denial, from
 * the filter chain and from {@code @PreAuthorize} (see {@code SecurityConfiguration}).
 * Denials of anonymous callers (no or invalid token, answered {@code 401}) are not
 * recorded: they say nothing about a user, and anyone on the internet can cause them.
 */
@Component
class AccessDeniedAuditor {

    private static final Logger log = LoggerFactory.getLogger(AccessDeniedAuditor.class);

    /** Longest path recorded: enough for any TPS endpoint, bounded for anything else. */
    private static final int MAX_PATH = 200;

    private final ApplicationEventPublisher events;

    AccessDeniedAuditor(ApplicationEventPublisher events) {
        this.events = events;
    }

    @EventListener
    void onDenied(AuthorizationDeniedEvent<?> denied) {
        Authentication authentication = denied.getAuthentication().get();
        if (!(authentication instanceof JwtAuthenticationToken token)) {
            return;
        }
        UUID userId = UUID.fromString(token.getToken().getSubject());
        Map<String, String> details = new LinkedHashMap<>();
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            details.put("method", request.getMethod());
            String path = request.getRequestURI();
            details.put("path", path.length() > MAX_PATH ? path.substring(0, MAX_PATH) : path);
        }
        if (denied.getAuthorizationResult() instanceof ExpressionAuthorizationDecision decision) {
            details.put("rule", decision.getExpression().getExpressionString());
        }
        log.warn("Access denied to user {}: {} {}", userId, details.get("method"), details.get("path"));
        events.publishEvent(AuditEvent.of(IdentityAuditAction.ACCESS_DENIED, null, userId, details));
    }
}
