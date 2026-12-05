package io.github.kenercartagena.tps;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The dashboard runs in a browser on another origin than the API (ADR 0014): the browser
 * asks first (a preflight) and only lets the page read answers TPS allows. Tests run with
 * one allowed origin ({@code src/test/resources/config/application.yml}); without any, the
 * default, no CORS rule exists at all ({@code DashboardCorsTests}).
 *
 * <p>Requests here carry an {@code Origin} header, as a browser's do; requests without
 * one (every other test) are not affected by CORS.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class CorsTests {

    private static final String DASHBOARD = "https://dashboard.tps.test";
    private static final String OTHER_SITE = "https://evil.example";

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Test
    void theDashboardMayPrepareAMoneyOperation() {
        preflight(DASHBOARD, "/api/v1/transfers", "POST", "authorization,content-type,idempotency-key")
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", DASHBOARD)
                .expectHeader().value("Access-Control-Allow-Methods", methods ->
                        assertThat(list(methods)).contains("GET", "POST", "PUT").doesNotContain("DELETE", "PATCH"))
                .expectHeader().value("Access-Control-Allow-Headers", headers ->
                        assertThat(list(headers.toLowerCase())).contains("authorization", "content-type", "idempotency-key"))
                .expectHeader().valueEquals("Access-Control-Max-Age", "3600")
                .expectHeader().doesNotExist("Access-Control-Allow-Credentials");
    }

    @Test
    void theDashboardReadsAnswersAndTheHeadersItNeeds() {
        client.post().uri("/api/v1/auth/tokens")
                .header("Origin", DASHBOARD)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", "nobody", "password", "wrong-password"))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", DASHBOARD)
                .expectHeader().value("Access-Control-Expose-Headers", headers ->
                        assertThat(list(headers)).contains("Location", "Retry-After", "Idempotent-Replayed", "X-Request-Id"));

        String token = new TestUsers(client, securityProperties).administratorToken();
        client.get().uri("/api/v1/users/me")
                .header("Origin", DASHBOARD)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", DASHBOARD);
    }

    /** The dashboard waits for the demo to wake up and shows the version. */
    @Test
    void theDashboardMayReadHealthAndInfo() {
        for (String uri : new String[] {"/actuator/health", "/actuator/health/readiness", "/actuator/info"}) {
            client.get().uri(uri).header("Origin", DASHBOARD).exchange()
                    .expectStatus().isOk()
                    .expectHeader().valueEquals("Access-Control-Allow-Origin", DASHBOARD);
        }
    }

    @Test
    void otherSitesAreRefused() {
        preflight(OTHER_SITE, "/api/v1/transfers", "POST", "authorization,content-type")
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");

        client.get().uri("/actuator/info").header("Origin", OTHER_SITE).exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }

    /** Only what the dashboard uses: not the simulator, not the API documentation. */
    @Test
    void noCorsOutsideWhatTheDashboardUses() {
        for (String uri : new String[] {"/simulator/v1/payments", "/v3/api-docs"}) {
            client.method(HttpMethod.OPTIONS).uri(uri)
                    .header("Origin", DASHBOARD)
                    .header("Access-Control-Request-Method", "GET")
                    .exchange()
                    .expectHeader().doesNotExist("Access-Control-Allow-Origin");
        }
    }

    @Test
    void methodsAndHeadersTheApiDoesNotUseAreNotAllowed() {
        preflight(DASHBOARD, "/api/v1/accounts", "DELETE", "authorization")
                .expectStatus().isForbidden();
        preflight(DASHBOARD, "/api/v1/accounts", "GET", "x-forwarded-for")
                .expectStatus().isForbidden();
    }

    private RestTestClient.ResponseSpec preflight(String origin, String uri, String method, String headers) {
        return client.method(HttpMethod.OPTIONS).uri(uri)
                .header("Origin", origin)
                .header("Access-Control-Request-Method", method)
                .header("Access-Control-Request-Headers", headers)
                .exchange();
    }

    private static List<String> list(String commaSeparated) {
        return Arrays.stream(commaSeparated.split(",")).map(String::trim).toList();
    }
}
