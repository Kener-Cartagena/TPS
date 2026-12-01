package io.github.kenercartagena.tps.payments.provider;

import io.github.kenercartagena.tps.payments.application.PaymentProperties;
import io.github.kenercartagena.tps.payments.application.PaymentProvider;
import io.github.kenercartagena.tps.payments.application.ProviderAnswer;
import io.github.kenercartagena.tps.payments.application.ProviderPaymentRequest;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The adapter of the payment provider's HTTP API (today the simulated provider,
 * {@code POST <base-url>/payments}): sends a payment, and classifies whatever happens into
 * a {@link ProviderAnswer}, never an exception.
 *
 * <table>
 *   <caption>How an answer is classified</caption>
 *   <tr><th>The provider answered</th><th>Outcome</th><th>Why</th></tr>
 *   <tr><td>2xx with {@code APPROVED}, {@code DECLINED} or {@code PENDING}</td><td>the same</td>
 *       <td>The provider's own answer about the payment.</td></tr>
 *   <tr><td>4xx (except below)</td><td>{@code FAILED}</td>
 *       <td>It refused the request itself: it did not, and will not, process it.</td></tr>
 *   <tr><td>401, 403</td><td>{@code UNKNOWN}</td>
 *       <td>Our credentials were refused: a configuration problem to fix, after which the
 *       same payment can still go through.</td></tr>
 *   <tr><td>408, 409, 425, 429, 5xx</td><td>{@code UNKNOWN}</td>
 *       <td>Temporary, or a conflict to look into: ask again later.</td></tr>
 *   <tr><td>No answer: timeout, connection error, unreadable body</td><td>{@code UNKNOWN}</td>
 *       <td>The provider may have processed it: never assume it did not.</td></tr>
 * </table>
 *
 * <p>Timeouts are explicit (connect and read): without them, a provider that never answers
 * would block the caller forever.
 */
@Component
class HttpPaymentProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(HttpPaymentProvider.class);

    static final String NAME = "SIMULATOR";
    static final String API_KEY_HEADER = "X-Api-Key";

    private final PaymentProperties.Provider properties;
    private final Environment environment;
    private volatile @Nullable RestClient client;

    HttpPaymentProvider(PaymentProperties properties, Environment environment) {
        this.properties = properties.provider();
        this.environment = environment;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ProviderAnswer submit(ProviderPaymentRequest request) {
        ProviderPaymentBody body = new ProviderPaymentBody(request.reference(), request.amount(),
                request.currency().name(), request.beneficiary().name(), request.beneficiary().accountNumber(),
                request.description());
        try {
            return client().post().uri("/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(API_KEY_HEADER, Objects.requireNonNull(properties.apiKey()))
                    .body(body)
                    .exchange((httpRequest, response) -> classify(response.getStatusCode(),
                            response.bodyTo(ProviderResponseBody.class)), true);
        } catch (ResourceAccessException ex) {
            boolean timeout = isTimeout(ex);
            log.warn("No answer from the payment provider for {}: {}", request.reference(), ex.getMessage());
            return ProviderAnswer.unknown(timeout ? "TIMEOUT" : "CONNECTION_ERROR",
                    timeout ? "The provider did not answer in time." : "The provider could not be reached.", null);
        } catch (RestClientException ex) {
            log.warn("Unreadable answer from the payment provider for {}: {}", request.reference(),
                    ex.getMessage());
            return ProviderAnswer.unknown("UNREADABLE_RESPONSE", "The provider's answer could not be read.", null);
        }
    }

    static ProviderAnswer classify(HttpStatusCode status, @Nullable ProviderResponseBody body) {
        int code = status.value();
        if (status.is2xxSuccessful()) {
            if (body == null || body.status() == null) {
                return ProviderAnswer.unknown("UNEXPECTED_RESPONSE", "The provider's answer had no status.", code);
            }
            return switch (body.status()) {
                case "APPROVED" -> body.paymentId() == null
                        ? ProviderAnswer.unknown("UNEXPECTED_RESPONSE", "An approval without the provider's id.", code)
                        : ProviderAnswer.approved(body.paymentId(), code);
                case "DECLINED" -> ProviderAnswer.declined(body.paymentId(),
                        body.reasonCode() != null ? body.reasonCode() : "DECLINED", body.message(), code);
                case "PENDING" -> ProviderAnswer.pending(body.paymentId(), code);
                default -> ProviderAnswer.unknown("UNEXPECTED_RESPONSE",
                        "Unknown status from the provider: " + body.status(), code);
            };
        }
        String reason = body != null && body.code() != null ? body.code() : "HTTP_" + code;
        String message = body != null ? body.message() : null;
        if (code == 401 || code == 403) {
            log.error("The payment provider refused TPS's credentials (HTTP {}): check "
                    + "tps.payments.provider.api-key", code);
            return ProviderAnswer.unknown(reason, message, code);
        }
        if (status.is5xxServerError() || code == 408 || code == 409 || code == 425 || code == 429) {
            return ProviderAnswer.unknown(reason, message, code);
        }
        if (status.is4xxClientError()) {
            return ProviderAnswer.failed(reason, message, code);
        }
        return ProviderAnswer.unknown(reason, message, code);
    }

    private static boolean isTimeout(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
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

    /** The JSON the provider receives. */
    record ProviderPaymentBody(String reference, String amount, String currency, String beneficiaryName,
            String beneficiaryAccount, @Nullable String description) {
    }

    /**
     * The JSON the provider answers: the payment ({@code paymentId}, {@code status},
     * {@code reasonCode}, {@code message}) or an error ({@code code}, {@code message}).
     */
    record ProviderResponseBody(@Nullable String paymentId, @Nullable String status,
            @Nullable String reasonCode, @Nullable String code, @Nullable String message) {
    }
}
