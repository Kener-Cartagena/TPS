package io.github.kenercartagena.tps;

import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Requests written to break the API: injection attempts in filters, amounts that are not
 * amounts, characters a database cannot store, fields a client must not set, bodies built
 * to exhaust the parser. Each one must be refused with a {@code 4xx} problem that reveals
 * nothing about the inside of TPS (no stack trace, no SQL, no class names), never a
 * {@code 500}; and the books must stay consistent.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HostileInputTests {

    /** Words that only show up in a response when internal details leak. */
    private static final String[] INTERNAL_DETAILS = {"Exception", "exception", "at io.", "at org.",
            "org.hibernate", "org.springframework", "tools.jackson", "SQL", "select ", "postgres",
            "PSQL", "io.github.kenercartagena"};

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private LedgerVerifier verifier;

    private TransactionsApi api;
    private String operator;
    private String auditor;
    private AccountRef account;

    @BeforeAll
    void setUp() {
        api = new TransactionsApi(client);
        TestUsers users = new TestUsers(client, securityProperties);
        operator = users.tokenFor(Role.OPERATOR);
        auditor = users.tokenFor(Role.AUDITOR);
        account = api.newAccount(operator, "HNL");
    }

    @AfterEach
    void booksStayConsistent() {
        assertThat(verifier.verify().consistent()).as("ledger verification").isTrue();
    }

    // ---- Injection attempts in query parameters ------------------------------------

    /** Typed filters (UUIDs, statuses) refuse anything that is not one of their values. */
    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/transactions?status=' OR '1'='1",
            "/api/v1/transactions?accountId=1; DROP TABLE transactions; --",
            "/api/v1/transactions?type=DEPOSIT' --",
            "/api/v1/accounts?status=ACTIVE) OR (1=1",
            "/api/v1/payments?status=PENDING';SELECT pg_sleep(5);--",
            "/api/v1/audit-events?action=' UNION SELECT * FROM users --",
            "/api/v1/transactions/not-a-uuid",
            "/api/v1/transactions?page=-1",
            "/api/v1/transactions?size=100000"})
    void injectionInATypedFilterIsABadRequest(String uri) {
        String token = uri.startsWith("/api/v1/audit") ? auditor : operator;

        EntityExchangeResult<String> result = client.get().uri(encoded(uri)).headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
    }

    /** Free-text filters are bound as parameters: an injection attempt finds nothing. */
    @Test
    void injectionInAFreeTextFilterFindsNothing() {
        client.get().uri(encoded("/api/v1/account-holders?documentNumber=' OR '1'='1"))
                .headers(h -> h.setBearerAuth(operator))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.content.length()").isEqualTo(0);
    }

    // ---- Bodies --------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"1e400", "NaN", "Infinity", "-5.00", "0", "0.001", "123456789012345678.00",
            "1,000.00", "0x10", " 5", "５"})
    void anAmountThatIsNotAnAmountIsRefused(String amount) {
        EntityExchangeResult<String> result = api.post(operator, DEPOSITS, newKey(), cash(account.id(), amount, "HNL", null))
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
        api.assertBalance(operator, account, "0.00");
    }

    /**
     * PostgreSQL cannot store the NUL character in text: such a value must be refused as
     * invalid input, not reach the database and fail there.
     */
    @Test
    void textWithANulCharacterIsRefused() {
        EntityExchangeResult<String> result = api.post(operator, DEPOSITS, newKey(),
                        cash(account.id(), "10.00", "HNL", "Cash\u0000deposit"))
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
        assertThat(result.getResponseBody()).contains("\"field\":\"description\"")
                .contains("must not contain the NUL character");
        api.assertBalance(operator, account, "0.00");
    }

    @Test
    void aNulCharacterInAFilterIsRefused() {
        EntityExchangeResult<String> result = client.get()
                .uri(encoded("/api/v1/account-holders?documentNumber=0801\u0000"))
                .headers(h -> h.setBearerAuth(operator))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
    }

    /** A query parameter without a name cannot be parsed. Found by the ZAP scan: it was a 500. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/account-holders?=&page=0", "/api/v1/transactions?status=COMPLETED&=",
            "/api/v1/accounts?page=0&=&size=20"})
    void aQueryStringThatCannotBeParsedIsABadRequest(String uri) {
        EntityExchangeResult<String> result = client.get().uri(URI.create(uri)).headers(h -> h.setBearerAuth(operator))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
    }

    /** Text from other scripts, emoji and right-to-left marks are ordinary text. */
    @Test
    void unicodeTextIsStoredAsItWasSent() {
        String description = "Depósito 💰 ñandú — مرحبا ‮txet";

        api.post(operator, DEPOSITS, newKey(), cash(account.id(), "1.00", "HNL", description))
                .expectStatus().isCreated()
                .expectBody().jsonPath("$.description").isEqualTo(description);
        api.post(operator, "/api/v1/withdrawals", newKey(), cash(account.id(), "1.00", "HNL", null))
                .expectStatus().isCreated();
    }

    /** A client cannot set what TPS decides: an account's balance, status or id. */
    @Test
    void fieldsAClientMustNotSetAreRefused() {
        String holderId = client.post().uri("/api/v1/account-holders").headers(h -> h.setBearerAuth(operator))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("holderType", "PERSON", "fullName", "Hostile Input", "documentType", "DNI",
                        "documentNumber", "0801199912345"))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(TransactionsApi.IdBody.class).returnResult().getResponseBody().id().toString();

        client.post().uri("/api/v1/accounts").headers(h -> h.setBearerAuth(operator))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("holderId", holderId, "type", "SAVINGS", "currency", "HNL",
                        "balance", "1000000.00", "status", "ACTIVE"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].message").isEqualTo("is not a known field");
    }

    /** Deeply nested JSON exhausts naive parsers; it is refused, the server keeps working. */
    @Test
    void deeplyNestedJsonIsRefused() {
        String nested = "[".repeat(20_000) + "]".repeat(20_000);

        EntityExchangeResult<String> result = client.post().uri(DEPOSITS)
                .headers(h -> {
                    h.setBearerAuth(operator);
                    h.set("Idempotency-Key", newKey());
                })
                .contentType(MediaType.APPLICATION_JSON).body("{\"description\": " + nested + "}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"",
            "an-idempotency-key-that-is-longer-than-the-sixty-four-characters-allowed",
            "contains spaces", "key;with,separators", "../../etc/passwd", "<script>"})
    void anInvalidIdempotencyKeyIsRefused(String key) {
        EntityExchangeResult<String> result = api.post(operator, DEPOSITS, key, cash(account.id(), "1.00", "HNL", null))
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult();

        assertRevealsNothing(result);
    }

    // ---- Helpers -------------------------------------------------------------------

    private static void assertRevealsNothing(EntityExchangeResult<String> result) {
        String body = result.getResponseBody();
        assertThat(body).as("error body").isNotBlank().contains("\"requestId\"");
        for (String detail : INTERNAL_DETAILS) {
            assertThat(body).as("error body must not contain '%s'", detail).doesNotContain(detail);
        }
    }

    /** The URI as a client would send it: every unsafe character percent-encoded. */
    private static URI encoded(String uri) {
        return UriComponentsBuilder.fromUriString(uri).encode().build().toUri();
    }
}
