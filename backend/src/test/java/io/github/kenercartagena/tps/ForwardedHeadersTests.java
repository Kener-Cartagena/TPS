package io.github.kenercartagena.tps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Behind a hosting platform's reverse proxy (ADR 0013), TPS sees every request coming from
 * the proxy. With {@code server.forward-headers-strategy=native}, Tomcat takes the client's
 * address and scheme from the {@code X-Forwarded-*} headers, but only when the request
 * arrives from a trusted proxy ({@code server.tomcat.remoteip.internal-proxies}; by default
 * private and loopback addresses, like the one these tests connect from).
 *
 * <p>That is what makes the login rate limit count each client, not the proxy, and the
 * links TPS builds (Location, Swagger UI's server) use the {@code https} address the client
 * called. Without the setting (the default, checked in {@link EndpointExposureTests}), a
 * client cannot choose its own address with these headers.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "server.forward-headers-strategy=native",
        "tps.security.login.rate-limit.attempts=2"})
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class ForwardedHeadersTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private RestTestClient client;

    @Test
    void theLoginRateLimitCountsTheClientTheProxyReports() {
        loginFrom("203.0.113.10").expectStatus().isUnauthorized();
        loginFrom("203.0.113.10").expectStatus().isUnauthorized();
        loginFrom("203.0.113.10").expectStatus().isEqualTo(429);

        // Another client behind the same proxy still has its own attempts.
        loginFrom("203.0.113.11").expectStatus().isUnauthorized();
    }

    @Test
    @SuppressWarnings("unchecked")
    void linksUseTheAddressTheClientCalled() {
        String body = client.get().uri("/v3/api-docs")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "tps-demo.example")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();

        List<Map<String, Object>> servers = (List<Map<String, Object>>) JSON.readValue(body, Map.class).get("servers");
        assertThat(servers).extracting(server -> server.get("url")).containsExactly("https://tps-demo.example");
    }

    /** Unknown user: 401 without touching any account, so only the rate limit is counted. */
    private RestTestClient.ResponseSpec loginFrom(String clientAddress) {
        return client.post().uri("/api/v1/auth/tokens")
                .header("X-Forwarded-For", clientAddress)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", "nobody-" + clientAddress, "password", "wrong-password"))
                .exchange();
    }
}
