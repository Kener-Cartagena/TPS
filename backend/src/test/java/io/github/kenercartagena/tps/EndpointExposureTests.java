package io.github.kenercartagena.tps;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * No endpoint is public by accident. Every operation the application serves is found by
 * asking Spring MVC itself, so a new endpoint is covered the day it is added: unless it is
 * on the short list below, calling it without credentials must be refused with
 * {@code 401}. Making an endpoint public therefore takes a visible change to this test.
 *
 * <p>Also checked: only the health and info actuator endpoints are exposed, and a token
 * that claims to need no signature ({@code alg: none}) is refused. (That health shows no
 * details is checked on the production image, by the smoke test: tests run with the
 * development profile, which shows them on purpose.)
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class EndpointExposureTests {

    /** The only operations anyone may call without credentials. */
    private static final Set<String> PUBLIC_OPERATIONS = Set.of(
            "POST /api/v1/auth/tokens",
            "GET /v3/api-docs",
            "GET /v3/api-docs.yaml",
            "GET /v3/api-docs/swagger-config",
            "GET /swagger-ui.html");

    @Autowired
    private RestTestClient client;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private SecurityProperties securityProperties;

    @Test
    void everyOperationOffThePublicListRefusesCallersWithoutCredentials() {
        TreeMap<String, String> operations = operations();
        assertThat(operations).as("operations found").hasSizeGreaterThan(40);

        SoftAssertions softly = new SoftAssertions();
        operations.forEach((operation, uri) -> {
            if (PUBLIC_OPERATIONS.contains(operation)) {
                return;
            }
            HttpMethod method = HttpMethod.valueOf(operation.substring(0, operation.indexOf(' ')));
            int status = client.method(method).uri(uri)
                    .contentType(MediaType.APPLICATION_JSON).body("{}")
                    .exchange()
                    .returnResult().getStatus().value();
            softly.assertThat(status).as(operation).isEqualTo(401);
        });
        softly.assertAll();
    }

    /** The list only names operations that exist, so it cannot hide a typo. */
    @Test
    void thePublicListOnlyNamesOperationsThatExist() {
        assertThat(operations().keySet()).containsAll(PUBLIC_OPERATIONS);
    }

    @Test
    void onlyHealthAndInfoAreExposedByTheActuator() {
        String administrator = new TestUsers(client, securityProperties).administratorToken();

        for (String endpoint : new String[] {"/actuator/health", "/actuator/health/readiness",
                "/actuator/health/liveness", "/actuator/info"}) {
            client.get().uri(endpoint).exchange().expectStatus().isOk();
        }
        for (String endpoint : new String[] {"/actuator/env", "/actuator/beans", "/actuator/configprops",
                "/actuator/heapdump", "/actuator/loggers", "/actuator/mappings", "/actuator/metrics"}) {
            client.get().uri(endpoint).exchange().expectStatus().isUnauthorized();
            client.get().uri(endpoint).headers(h -> h.setBearerAuth(administrator)).exchange()
                    .expectStatus().isNotFound();
        }
    }

    /** Every response, an error included, tells browsers how not to misuse it. */
    @Test
    void responsesCarryTheSecurityHeaders() {
        for (String uri : new String[] {"/actuator/health", "/api/v1/users"}) {
            client.get().uri(uri).exchange()
                    .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                    .expectHeader().valueEquals("X-Frame-Options", "DENY")
                    .expectHeader().valueEquals("Cross-Origin-Resource-Policy", "same-origin");
        }
    }

    /**
     * A token that says it needs no signature is a classic forgery: the "signature" is
     * simply left out. It must be refused like any invalid token.
     */
    @Test
    void anUnsignedTokenIsRefused() {
        Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();
        String header = base64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long expires = Instant.now().plusSeconds(600).getEpochSecond();
        String claims = base64.encodeToString(("{\"iss\":\"tps\",\"sub\":\"" + UUID.randomUUID()
                + "\",\"role\":\"SYSTEM_ADMIN\",\"exp\":" + expires + "}").getBytes(StandardCharsets.UTF_8));

        client.get().uri("/api/v1/users").headers(h -> h.setBearerAuth(header + "." + claims + "."))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("WWW-Authenticate", "Bearer error=\"invalid_token\"");
    }

    /**
     * Every operation Spring MVC serves, as {@code "METHOD /path"}, mapped to a URI that
     * reaches it: path variables get a value of the right shape (a date where the name
     * says so, a UUID otherwise), so the request is not refused for its URI.
     */
    /**
     * Unless a deployment trusts its proxy ({@link ForwardedHeadersTests}), the
     * {@code X-Forwarded-*} headers a client sends change nothing: it cannot pick the
     * address or the host TPS believes it called from.
     */
    @Test
    void forwardedHeadersFromClientsAreIgnoredByDefault() {
        String body = client.get().uri("/v3/api-docs")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "attacker.example")
                .header("X-Forwarded-For", "203.0.113.66")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();

        assertThat(body).contains("\"url\":\"http://localhost:").doesNotContain("attacker.example");
    }

    private TreeMap<String, String> operations() {
        TreeMap<String, String> operations = new TreeMap<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            Set<RequestMethod> effective = methods.isEmpty() ? Set.of(RequestMethod.GET) : new TreeSet<>(methods);
            for (String pattern : info.getPatternValues()) {
                String uri = pattern.replaceAll("\\{[^}]*date[^}]*}", "2026-01-01")
                        .replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                effective.forEach(method -> operations.put(method.name() + " " + pattern, uri));
            }
        }
        return operations;
    }
}
