package io.github.kenercartagena.tps.payments;

import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

/**
 * The payments API as end-to-end tests use it, plus what a test needs to drive time: the
 * worker runs only when a test calls it, and {@link #makeDue} brings a payment's next
 * attempt forward instead of waiting for its backoff.
 */
final class PaymentsApi {

    static final String PAYMENTS = "/api/v1/payments";

    /** Beneficiary accounts whose last digits choose the simulator's scenario. */
    static final String APPROVES = "HN00BANK00001234";
    static final String DECLINES = "HN00BANK00009001";
    static final String PENDING_THEN_APPROVES = "HN00BANK00009002";
    static final String ANSWERS_LATE = "HN00BANK00009003";
    static final String UNAVAILABLE_TWICE = "HN00BANK00009004";
    static final String REFUSES = "HN00BANK00009005";
    static final String ALWAYS_UNAVAILABLE = "HN00BANK00009006";

    private final TransactionsApi transactions;
    private final JdbcTemplate jdbc;
    private final PaymentWorker worker;

    PaymentsApi(RestTestClient client, JdbcTemplate jdbc, PaymentWorker worker) {
        this.transactions = new TransactionsApi(client);
        this.jdbc = jdbc;
        this.worker = worker;
    }

    TransactionsApi transactions() {
        return transactions;
    }

    ResponseSpec pay(String token, String key, Map<String, Object> body) {
        return transactions.post(token, PAYMENTS, key, body);
    }

    static Map<String, Object> payment(UUID sourceAccountId, String amount, String beneficiaryAccount) {
        return payment(sourceAccountId, amount, "HNL", beneficiaryAccount, "Water bill");
    }

    static Map<String, Object> payment(UUID sourceAccountId, String amount, String currency,
            String beneficiaryAccount, @Nullable String description) {
        Map<String, Object> body = new HashMap<>();
        body.put("sourceAccountId", sourceAccountId);
        body.put("amount", amount);
        body.put("currency", currency);
        body.put("beneficiary", Map.of("name", "Water Company", "accountNumber", beneficiaryAccount));
        if (description != null) {
            body.put("description", description);
        }
        return body;
    }

    PaymentBody get(String token, UUID paymentId) {
        return transactions.get(token, PAYMENTS + "/" + paymentId).expectStatus().isOk()
                .expectBody(PaymentBody.class).returnResult().getResponseBody();
    }

    List<AttemptBody> attempts(String token, UUID paymentId) {
        return Arrays.asList(transactions.get(token, PAYMENTS + "/" + paymentId + "/attempts")
                .expectStatus().isOk()
                .expectBody(AttemptBody[].class).returnResult().getResponseBody());
    }

    /** The next attempt of the payment is due now, as if its backoff had passed. */
    void makeDue(UUID paymentId) {
        jdbc.update("update payments set next_attempt_at = now() - interval '1 second' "
                + "where transaction_id = ? and next_attempt_at is not null", paymentId);
    }

    /** Brings the payment's next attempt forward and runs one round of the worker. */
    void retryNow(UUID paymentId) {
        makeDue(paymentId);
        worker.runOnce();
    }

    /** How many times the simulated provider was called for the payment (0 if never). */
    int providerCalls(UUID paymentId) {
        List<Integer> calls = jdbc.queryForList("select calls from simulator_payments where reference = ?",
                Integer.class, paymentId.toString());
        return calls.isEmpty() ? 0 : calls.getFirst();
    }

    /** How many journal entries moved the payment's money. */
    int journalEntriesOf(UUID paymentId) {
        return jdbc.queryForObject("select count(*) from journal_entries where reference = ?", Integer.class,
                paymentId.toString());
    }

    record BeneficiaryBody(String name, String accountNumber) {
    }

    record PaymentBody(UUID id, String status, String amount, String currency, UUID sourceAccountId,
            BeneficiaryBody beneficiary, @Nullable String description, String provider,
            @Nullable String providerReference, @Nullable String providerCode, int attempts,
            @Nullable Instant nextAttemptAt, boolean retriesExhausted, @Nullable UUID journalEntryId,
            @Nullable String rejectionCode, @Nullable String rejectionDetail, UUID createdBy) {
    }

    record AttemptBody(int attemptNumber, String outcome, @Nullable Integer httpStatus, @Nullable String code,
            long durationMs) {
    }

    record PaymentProblem(String code, String detail, @Nullable UUID transactionId,
            @Nullable String providerCode) {
    }
}
