package io.github.kenercartagena.tps.reconciliation.provider;

import io.github.kenercartagena.tps.reconciliation.application.ProviderStatement;
import io.github.kenercartagena.tps.reconciliation.application.ProviderStatements;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationProperties;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationErrorCode;
import io.github.kenercartagena.tps.shared.error.ExternalServiceException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The adapter of the provider's statement API (today the simulated provider,
 * {@code GET <base-url>/statements/{date}}): reads a day's statement and checks that it
 * is one, before anything in it is trusted.
 *
 * <p>An answer that is not a valid statement of the day asked for (an error status, no
 * answer within the timeouts, a missing or malformed field, another day) is
 * {@code PROVIDER_STATEMENT_UNAVAILABLE}: reconciling with half a statement, or the wrong
 * one, would report discrepancies that do not exist, or hide real ones.
 */
@Component
class HttpProviderStatements implements ProviderStatements {

    private static final Logger log = LoggerFactory.getLogger(HttpProviderStatements.class);

    static final String API_KEY_HEADER = "X-Api-Key";

    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_STATUS_LENGTH = 20;
    private static final int MAX_REASON_LENGTH = 50;
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    private final ReconciliationProperties.Provider properties;
    private final Environment environment;
    private volatile @Nullable RestClient client;

    HttpProviderStatements(ReconciliationProperties properties, Environment environment) {
        this.properties = properties.provider();
        this.environment = environment;
    }

    @Override
    public ProviderStatement fetch(LocalDate date) {
        StatementBody body;
        try {
            body = client().get().uri("/statements/{date}", date)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(API_KEY_HEADER, Objects.requireNonNull(properties.apiKey()))
                    .retrieve()
                    .body(StatementBody.class);
        } catch (RestClientResponseException ex) {
            log.warn("The provider refused the statement of {}: HTTP {}", date, ex.getStatusCode().value());
            throw unavailable("The provider answered HTTP %d to the statement of %s."
                    .formatted(ex.getStatusCode().value(), date), ex);
        } catch (RestClientException ex) {
            log.warn("No statement of {} from the provider: {}", date, ex.getMessage());
            throw unavailable("The provider's statement of %s could not be read: no answer, or not a statement."
                    .formatted(date), ex);
        }
        return validated(body, date);
    }

    /** The statement, if the body is a valid statement of the day. */
    static ProviderStatement validated(@Nullable StatementBody body, LocalDate date) {
        if (body == null || body.complete() == null || body.lines() == null) {
            throw unavailable("The provider's answer is not a statement.", null);
        }
        if (!date.equals(body.date())) {
            throw unavailable("Asked for the statement of %s; the provider sent the one of %s."
                    .formatted(date, body.date()), null);
        }
        List<ProviderStatement.Line> lines = new ArrayList<>();
        int number = 0;
        for (LineBody line : body.lines()) {
            number++;
            String problem = problemOf(line);
            if (problem != null) {
                throw unavailable("Line %d of the provider's statement of %s is not valid: %s."
                        .formatted(number, date, problem), null);
            }
            lines.add(new ProviderStatement.Line(line.paymentId(), line.reference(), line.amount(), line.currency(),
                    line.status(), line.reasonCode(), line.receivedAt()));
        }
        return new ProviderStatement(date, body.complete(), lines);
    }

    private static @Nullable String problemOf(@Nullable LineBody line) {
        if (line == null) {
            return "empty";
        }
        if (!hasText(line.paymentId(), MAX_ID_LENGTH)) {
            return "paymentId";
        }
        if (!hasText(line.reference(), MAX_ID_LENGTH)) {
            return "reference";
        }
        BigDecimal amount = line.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 17) {
            return "amount";
        }
        if (line.currency() == null || !CURRENCY.matcher(line.currency()).matches()) {
            return "currency";
        }
        if (!hasText(line.status(), MAX_STATUS_LENGTH)) {
            return "status";
        }
        if (line.reasonCode() != null && line.reasonCode().length() > MAX_REASON_LENGTH) {
            return "reasonCode";
        }
        if (line.receivedAt() == null) {
            return "receivedAt";
        }
        return null;
    }

    private static boolean hasText(@Nullable String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

    private static ExternalServiceException unavailable(String message, @Nullable Throwable cause) {
        return cause == null
                ? new ExternalServiceException(ReconciliationErrorCode.PROVIDER_STATEMENT_UNAVAILABLE, message)
                : new ExternalServiceException(ReconciliationErrorCode.PROVIDER_STATEMENT_UNAVAILABLE, message, cause);
    }

    /**
     * Built on first use: when no base URL is configured, the provider is the simulator of
     * this same application, whose port is only known once the server has started.
     */
    private RestClient client() {
        RestClient current = client;
        if (current == null) {
            HttpClient httpClient = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(properties.connectTimeout())
                    .build();
            JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
            requestFactory.setReadTimeout(properties.readTimeout());
            current = RestClient.builder()
                    .baseUrl(baseUrl().toString())
                    .requestFactory(requestFactory)
                    .build();
            client = current;
        }
        return current;
    }

    private URI baseUrl() {
        if (properties.baseUrl() != null) {
            return properties.baseUrl();
        }
        String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
        return URI.create("http://localhost:" + port + "/simulator/v1");
    }

    /** The JSON of a statement: {@code {provider, date, complete, generatedAt, lines}}. */
    record StatementBody(@Nullable String provider, @Nullable LocalDate date, @Nullable Boolean complete,
            @Nullable Instant generatedAt, @Nullable List<LineBody> lines) {
    }

    /** One line of the statement, as the provider sends it. */
    record LineBody(@Nullable String paymentId, @Nullable String reference, @Nullable BigDecimal amount,
            @Nullable String currency, @Nullable String status, @Nullable String reasonCode,
            @Nullable Instant receivedAt) {
    }
}
