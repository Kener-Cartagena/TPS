package io.github.kenercartagena.tps.shared.web;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * The context of the current request in the logs (SLF4J's MDC): every log line written
 * while a request is processed carries these values, and so do the audit events it
 * records. In production they are fields of the JSON log lines (ECS).
 */
public final class RequestContext {

    /** The id of the request ({@code X-Request-Id}), set for every HTTP request. */
    public static final String REQUEST_ID = "requestId";

    /** The id of the authenticated user, set once the access token has been verified. */
    public static final String USER_ID = "userId";

    private RequestContext() {
    }

    /** The id of the request being processed; {@code null} outside a request (e.g. a scheduled task). */
    public static @Nullable String requestId() {
        return MDC.get(REQUEST_ID);
    }
}
