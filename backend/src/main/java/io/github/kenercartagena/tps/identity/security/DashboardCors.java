package io.github.kenercartagena.tps.identity.security;

import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Cross-origin calls from the dashboard (ADR 0014).
 *
 * <p>The dashboard is served from another origin than the API (a static host, see
 * {@code docs/frontend.md}), so the browser asks TPS first whether that origin may call it
 * (a CORS preflight) and hides the answers otherwise. Only the origins listed in
 * {@code tps.security.cors.origins} are allowed; with none (the default) no CORS header is
 * ever sent and browsers keep pages of other origins out, as before.
 *
 * <ul>
 *   <li><strong>Only what the dashboard uses</strong>: the API, health (to wait while the
 *       demo wakes up) and info (the version). Never the simulator, nor the API
 *       documentation.</li>
 *   <li><strong>No credentials</strong>: the dashboard sends its token in the
 *       {@code Authorization} header itself; cookies are not used, so they are not allowed
 *       either (and CSRF stays out of scope, see {@link SecurityConfiguration}).</li>
 *   <li><strong>Headers the client must read are exposed</strong>: without that, a browser
 *       hides every response header but a few simple ones.</li>
 * </ul>
 *
 * <p>A request from an origin not on the list is refused with {@code 403} by Spring's CORS
 * processing; requests without an {@code Origin} header (curl, servers) are not affected.
 */
final class DashboardCors {

    /** Paths the dashboard calls. */
    static final List<String> PATHS = List.of(
            "/api/**", "/actuator/health", "/actuator/health/**", "/actuator/info");

    static final List<String> ALLOWED_HEADERS = List.of(
            HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "Idempotency-Key");

    static final List<String> EXPOSED_HEADERS = List.of(
            HttpHeaders.LOCATION, HttpHeaders.RETRY_AFTER, "Idempotent-Replayed", "X-Request-Id");

    /** How long a browser may reuse a preflight answer (browsers cap it, e.g. Chrome at 2 h). */
    static final Duration MAX_AGE = Duration.ofHours(1);

    private DashboardCors() {
    }

    /** The CORS rules for these settings: none at all if no origin is allowed. */
    static CorsConfigurationSource source(SecurityProperties.Cors settings) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        if (settings.origins().isEmpty()) {
            return source;
        }
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(settings.origins());
        configuration.setAllowedMethods(List.of(
                HttpMethod.GET.name(), HttpMethod.POST.name(), HttpMethod.PUT.name()));
        configuration.setAllowedHeaders(ALLOWED_HEADERS);
        configuration.setExposedHeaders(EXPOSED_HEADERS);
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(MAX_AGE);
        PATHS.forEach(path -> source.registerCorsConfiguration(path, configuration));
        return source;
    }
}
