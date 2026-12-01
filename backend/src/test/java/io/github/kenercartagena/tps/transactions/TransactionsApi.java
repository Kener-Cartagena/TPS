package io.github.kenercartagena.tps.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

/**
 * The transactions API as end-to-end tests use it: through HTTP, with real tokens. Builds
 * accounts and request bodies, sends them, and reads the results back. Public: the tests
 * of the modules above (payments) use it too.
 */
public final class TransactionsApi {

    public static final String DEPOSITS = "/api/v1/deposits";
    public static final String WITHDRAWALS = "/api/v1/withdrawals";
    public static final String TRANSFERS = "/api/v1/transfers";
    public static final String TRANSACTIONS = "/api/v1/transactions";
    public static final String REPLAYED = "Idempotent-Replayed";

    private final RestTestClient client;

    public TransactionsApi(RestTestClient client) {
        this.client = client;
    }

    // ---- Requests ------------------------------------------------------------------

    /** A request that moves money, with its idempotency key. */
    public ResponseSpec post(String token, String path, String key, Map<String, Object> body) {
        return client.post().uri(path)
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Idempotency-Key", key);
                })
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange();
    }

    public ResponseSpec get(String token, String uri) {
        return client.get().uri(uri).headers(h -> h.setBearerAuth(token)).exchange();
    }

    /** The path to reverse (POST) or list the reversals of (GET) a transaction. */
    public static String reversalsOf(UUID transactionId) {
        return TRANSACTIONS + "/" + transactionId + "/reversals";
    }

    // ---- Bodies --------------------------------------------------------------------

    public static Map<String, Object> cash(UUID accountId, String amount, String currency,
            @Nullable String description) {
        Map<String, Object> body = new HashMap<>();
        body.put("accountId", accountId);
        body.put("amount", amount);
        body.put("currency", currency);
        if (description != null) {
            body.put("description", description);
        }
        return body;
    }

    public static Map<String, Object> transfer(UUID sourceAccountId, UUID destinationAccountId,
            String amount, String currency, @Nullable String description) {
        Map<String, Object> body = new HashMap<>();
        body.put("sourceAccountId", sourceAccountId);
        body.put("destinationAccountId", destinationAccountId);
        body.put("amount", amount);
        body.put("currency", currency);
        if (description != null) {
            body.put("description", description);
        }
        return body;
    }

    public static Map<String, Object> reversal(String reason) {
        return Map.of("reason", reason);
    }

    public static String newKey() {
        return UUID.randomUUID().toString();
    }

    // ---- Reading back --------------------------------------------------------------

    public TransactionBody transaction(String token, UUID id) {
        return get(token, TRANSACTIONS + "/" + id).expectStatus().isOk()
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
    }

    /** The statuses the transaction went through, oldest first. */
    public List<String> lifecycleOf(String token, UUID transactionId) {
        StatusChangeBody[] history = get(token, TRANSACTIONS + "/" + transactionId + "/status-history")
                .expectStatus().isOk()
                .expectBody(StatusChangeBody[].class).returnResult().getResponseBody();
        return Arrays.stream(history).map(StatusChangeBody::toStatus).toList();
    }

    /** Both the ledger balance and the available balance are the expected amount. */
    public void assertBalance(String token, AccountRef account, String expected) {
        assertBalances(token, account, expected, expected);
    }

    /** The ledger balance, and the available balance (the ledger balance minus holds). */
    public void assertBalances(String token, AccountRef account, String ledger, String available) {
        get(token, "/api/v1/accounts/" + account.id() + "/balance")
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.ledgerBalance").isEqualTo(ledger)
                .jsonPath("$.availableBalance").isEqualTo(available);
    }

    // ---- Accounts ------------------------------------------------------------------

    /** A new, active account of a new holder, with a zero balance. */
    public AccountRef newAccount(String token, String currency) {
        UUID holderId = client.post().uri("/api/v1/account-holders").headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("holderType", "PERSON", "fullName", "Transactions Test",
                        "documentType", "DNI",
                        "documentNumber", "0801" + ThreadLocalRandom.current().nextLong(100_000_000L, 1_000_000_000L)))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(IdBody.class).returnResult().getResponseBody().id();
        return client.post().uri("/api/v1/accounts").headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("holderId", holderId, "type", "SAVINGS", "currency", currency))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(AccountRef.class).returnResult().getResponseBody();
    }

    public void changeStatus(String token, AccountRef account, String status) {
        client.put().uri("/api/v1/accounts/" + account.id() + "/status").headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", status, "reason", "Integration test"))
                .exchange()
                .expectStatus().isOk();
    }

    // ---- Response bodies -----------------------------------------------------------

    public record IdBody(UUID id) {
    }

    public record AccountRef(UUID id, String currency) {
    }

    public record TransactionBody(UUID id, String type, String status, String amount, String currency,
            @Nullable UUID sourceAccountId, @Nullable UUID destinationAccountId,
            @Nullable UUID reversedTransactionId, @Nullable String description,
            @Nullable UUID journalEntryId, @Nullable String rejectionCode,
            @Nullable String rejectionDetail, UUID createdBy, Instant createdAt,
            @Nullable Instant processedAt) {
    }

    public record ProblemBody(String code, String detail, @Nullable UUID transactionId) {

        /** Asserts the code, and that the rejection was recorded as a transaction. */
        public UUID assertRejectedWith(String expectedCode) {
            assertThat(code).isEqualTo(expectedCode);
            assertThat(transactionId).as("transactionId of the rejection").isNotNull();
            return transactionId;
        }
    }

    public record StatusChangeBody(@Nullable String fromStatus, String toStatus, @Nullable String reason,
            @Nullable UUID changedBy) {
    }
}
