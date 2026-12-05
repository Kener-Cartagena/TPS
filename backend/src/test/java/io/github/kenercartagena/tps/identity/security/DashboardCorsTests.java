package io.github.kenercartagena.tps.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

/** The CORS rules built from {@code tps.security.cors} (the HTTP behaviour: {@code CorsTests}). */
class DashboardCorsTests {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    @Test
    void withoutOriginsThereIsNoCorsRuleAtAll() {
        SecurityProperties.Cors none = new SecurityProperties.Cors(null);

        assertThat(none.origins()).isEmpty();
        assertThat(DashboardCors.source(none).getCorsConfiguration(request("/api/v1/accounts"))).isNull();
    }

    @Test
    void unsetCorsSettingsMeanNoOrigins() {
        SecurityProperties properties = new SecurityProperties(
                new SecurityProperties.Jwt("unused", "tps", Duration.ofMinutes(30)),
                new SecurityProperties.Login(5, Duration.ofMinutes(15),
                        new SecurityProperties.RateLimit(20, Duration.ofMinutes(1))),
                null, null);

        assertThat(properties.cors().origins()).isEmpty();
    }

    @Test
    void theOriginsApplyToTheApiOnly() {
        SecurityProperties.Cors cors = new SecurityProperties.Cors(List.of("https://dashboard.example"));

        assertThat(DashboardCors.source(cors).getCorsConfiguration(request("/api/v1/accounts")).getAllowedOrigins())
                .containsExactly("https://dashboard.example");
        assertThat(DashboardCors.source(cors).getCorsConfiguration(request("/simulator/v1/payments"))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://tps-dashboard.vercel.app", "http://localhost:4173", "https://a.example:8443"})
    void exactOriginsAreValid(String origin) {
        assertThat(VALIDATOR.validate(new SecurityProperties.Cors(List.of(origin)))).isEmpty();
    }

    /** A path, a trailing slash or a wildcard would be a mistake (or too broad): refused at startup. */
    @ParameterizedTest
    @ValueSource(strings = {"*", "https://*.vercel.app", "https://tps-dashboard.vercel.app/",
            "https://example.com/app", "tps-dashboard.vercel.app", "ftp://example.com", ""})
    void anythingButAnExactOriginIsInvalid(String origin) {
        assertThat(VALIDATOR.validate(new SecurityProperties.Cors(List.of(origin)))).isNotEmpty();
    }

    private static MockHttpServletRequest request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRequestURI(uri);
        return request;
    }
}
