package io.github.kenercartagena.tps.payments;

import static io.github.kenercartagena.tps.payments.PaymentsApi.ALWAYS_UNAVAILABLE;
import static io.github.kenercartagena.tps.payments.PaymentsApi.ANSWERS_LATE;
import static io.github.kenercartagena.tps.payments.PaymentsApi.ANSWER_LOST;
import static io.github.kenercartagena.tps.payments.PaymentsApi.APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.DECLINES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.PAYMENTS;
import static io.github.kenercartagena.tps.payments.PaymentsApi.PENDING_THEN_APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.REFUSES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.UNAVAILABLE_TWICE;
import static io.github.kenercartagena.tps.payments.PaymentsApi.payment;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.REPLAYED;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.WITHDRAWALS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversal;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversalsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.kenercartagena.tps.TestcontainersConfiguration;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.payments.PaymentsApi.AttemptBody;
import io.github.kenercartagena.tps.payments.PaymentsApi.PaymentBody;
import io.github.kenercartagena.tps.payments.PaymentsApi.PaymentProblem;
import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import io.github.kenercartagena.tps.transactions.TransactionsApi.ProblemBody;
import io.github.kenercartagena.tps.transactions.TransactionsApi.TransactionBody;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

/**
 * End-to-end payments against a running server, a real PostgreSQL database and the
 * simulated provider, called over HTTP exactly as a real provider would be. Each test
 * picks a scenario of the simulator (by the beneficiary account) and checks the payment,
 * the money (ledger and available balances) and the trace of calls. After every test the
 * whole ledger must still verify as consistent.
 *
 * <p>The background worker is off in tests: a test runs it by hand, after bringing the
 * payment's next attempt forward, so every step is deterministic.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentsIntegrationTests {

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentWorker worker;

    @Autowired
    private LedgerVerifier verifier;

    private PaymentsApi api;
    private TransactionsApi transactions;
    private String operator;
    private String auditor;

    @BeforeAll
    void createUsers() {
        api = new PaymentsApi(client, jdbc, worker);
        transactions = api.transactions();
        TestUsers users = new TestUsers(client, securityProperties);
        operator = users.tokenFor(Role.OPERATOR);
        auditor = users.tokenFor(Role.AUDITOR);
    }

    @AfterEach
    void ledgerIsStillConsistent() {
        assertThat(verifier.verify().consistent()).as("ledger verification").isTrue();
    }

    // ---- The provider's final answers ----------------------------------------------------

    @Test
    void anApprovedPaymentMovesTheMoneyOnceThroughTheSettlementAccount() {
        AccountRef account = accountWith("100.00");

        ResponseSpec response = api.pay(operator, newKey(), payment(account.id(), "40.00", APPROVES));

        PaymentBody created = response.expectStatus().isCreated()
                .expectHeader().exists("Location")
                .expectBody(PaymentBody.class).returnResult().getResponseBody();
        assertThat(created.status()).isEqualTo("COMPLETED");
        assertThat(created.journalEntryId()).isNotNull();
        assertThat(created.providerReference()).isNotNull();
        assertThat(created.provider()).isEqualTo("SIMULATOR");
        assertThat(created.attempts()).isEqualTo(1);
        assertThat(created.nextAttemptAt()).isNull();
        assertThat(created.beneficiary().accountNumber()).isEqualTo(APPROVES);
        transactions.assertBalance(operator, account, "60.00");
        assertThat(transactions.lifecycleOf(operator, created.id()))
                .containsExactly("CREATED", "PENDING", "PROCESSING", "COMPLETED");
        assertThat(api.attempts(operator, created.id())).extracting(AttemptBody::outcome, AttemptBody::httpStatus)
                .containsExactly(tuple("APPROVED", 200));
        TransactionBody transaction = transactions.transaction(auditor, created.id());
        assertThat(transaction.type()).isEqualTo("PAYMENT");
        assertThat(transaction.sourceAccountId()).isEqualTo(account.id());
        assertThat(api.journalEntriesOf(created.id())).isEqualTo(1);
    }

    @Test
    void aDeclinedPaymentIsRejectedAndReleasesItsMoney() {
        AccountRef account = accountWith("100.00");

        PaymentProblem problem = api.pay(operator, newKey(), payment(account.id(), "40.00", DECLINES))
                .expectStatus().isEqualTo(422)
                .expectBody(PaymentProblem.class).returnResult().getResponseBody();

        assertThat(problem.code()).isEqualTo("PAYMENT_DECLINED");
        assertThat(problem.providerCode()).isEqualTo("BENEFICIARY_ACCOUNT_CLOSED");
        assertThat(problem.transactionId()).isNotNull();
        transactions.assertBalance(operator, account, "100.00");
        assertThat(transactions.lifecycleOf(operator, problem.transactionId()))
                .containsExactly("CREATED", "PENDING", "REJECTED");
        PaymentBody payment = api.get(auditor, problem.transactionId());
        assertThat(payment.status()).isEqualTo("REJECTED");
        assertThat(payment.rejectionCode()).isEqualTo("PAYMENT_DECLINED");
        assertThat(payment.journalEntryId()).isNull();
    }

    @Test
    void aRequestTheProviderRefusesFailsWith502AndReleasesItsMoney() {
        AccountRef account = accountWith("100.00");

        PaymentProblem problem = api.pay(operator, newKey(), payment(account.id(), "40.00", REFUSES))
                .expectStatus().isEqualTo(502)
                .expectBody(PaymentProblem.class).returnResult().getResponseBody();

        assertThat(problem.code()).isEqualTo("PAYMENT_PROVIDER_FAILED");
        assertThat(problem.providerCode()).isEqualTo("UNSUPPORTED_BENEFICIARY_BANK");
        transactions.assertBalance(operator, account, "100.00");
        assertThat(api.get(operator, problem.transactionId()).status()).isEqualTo("FAILED");
        assertThat(api.attempts(operator, problem.transactionId())).extracting(AttemptBody::outcome)
                .containsExactly("FAILED");
    }

    // ---- Pending, unknown and retried ------------------------------------------------------

    @Test
    void aPendingPaymentHoldsItsMoneyUntilTheProviderConfirms() {
        AccountRef account = accountWith("100.00");

        PaymentBody pending = api.pay(operator, newKey(), payment(account.id(), "40.00", PENDING_THEN_APPROVES))
                .expectStatus().isAccepted()
                .expectHeader().exists("Location")
                .expectBody(PaymentBody.class).returnResult().getResponseBody();

        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(pending.nextAttemptAt()).isNotNull();
        transactions.assertBalances(operator, account, "100.00", "60.00");
        // The held money cannot be spent: 70 is more than the 60 available...
        ProblemBody refused = transactions.post(operator, WITHDRAWALS, newKey(), cash(account.id(), "70.00", "HNL", null))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody();
        refused.assertRejectedWith("INSUFFICIENT_FUNDS");
        // ...but what is available can.
        transactions.post(operator, WITHDRAWALS, newKey(), cash(account.id(), "60.00", "HNL", null))
                .expectStatus().isCreated();
        transactions.assertBalances(operator, account, "40.00", "0.00");

        api.retryNow(pending.id());

        PaymentBody completed = api.get(operator, pending.id());
        assertThat(completed.status()).isEqualTo("COMPLETED");
        assertThat(completed.attempts()).isEqualTo(2);
        assertThat(completed.nextAttemptAt()).isNull();
        transactions.assertBalance(operator, account, "0.00");
        assertThat(api.attempts(operator, pending.id())).extracting(AttemptBody::outcome)
                .containsExactly("PENDING", "APPROVED");
    }

    /**
     * The provider pays but its answer arrives after the client gave up: the outcome is
     * unknown, so the money stays on hold. Asked again with the same reference, the
     * provider answers that it is paid; it never pays twice.
     */
    @Test
    void aTimeoutNeverReleasesTheMoneyAndTheRetryFindsThePaymentPaidOnce() {
        AccountRef account = accountWith("100.00");

        PaymentBody pending = api.pay(operator, newKey(), payment(account.id(), "40.00", ANSWERS_LATE))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody();

        AttemptBody timeout = api.attempts(operator, pending.id()).getFirst();
        assertThat(timeout.outcome()).isEqualTo("UNKNOWN");
        assertThat(timeout.code()).isEqualTo("TIMEOUT");
        assertThat(timeout.httpStatus()).isNull();
        transactions.assertBalances(operator, account, "100.00", "60.00");

        api.retryNow(pending.id());

        assertThat(api.get(operator, pending.id()).status()).isEqualTo("COMPLETED");
        assertThat(api.providerCalls(pending.id())).isEqualTo(2);
        assertThat(api.journalEntriesOf(pending.id())).as("paid once").isEqualTo(1);
        transactions.assertBalance(operator, account, "60.00");
    }

    @Test
    void providerErrorsAreRetriedUntilItAnswers() {
        AccountRef account = accountWith("100.00");
        UUID id = api.pay(operator, newKey(), payment(account.id(), "40.00", UNAVAILABLE_TWICE))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();

        api.retryNow(id);
        PaymentBody afterSecond = api.get(operator, id);
        assertThat(afterSecond.status()).isEqualTo("PENDING");
        assertThat(afterSecond.attempts()).isEqualTo(2);
        assertThat(afterSecond.nextAttemptAt()).isNotNull();
        api.retryNow(id);

        assertThat(api.get(operator, id).status()).isEqualTo("COMPLETED");
        assertThat(api.attempts(operator, id)).extracting(AttemptBody::outcome, AttemptBody::httpStatus)
                .containsExactly(tuple("UNKNOWN", 503),
                        tuple("UNKNOWN", 503),
                        tuple("APPROVED", 200));
        transactions.assertBalance(operator, account, "60.00");
    }

    /** The provider paid, but TPS never hears it: only reconciliation can tell (Phase 7). */
    @Test
    void aLostAnswerIsUnknownAndKeepsTheMoneyOnHold() {
        AccountRef account = accountWith("100.00");
        UUID id = api.pay(operator, newKey(), payment(account.id(), "40.00", ANSWER_LOST))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();

        api.retryNow(id);

        PaymentBody payment = api.get(operator, id);
        assertThat(payment.status()).isEqualTo("PENDING");
        assertThat(api.attempts(operator, id)).extracting(AttemptBody::outcome, AttemptBody::httpStatus,
                        AttemptBody::code)
                .containsExactly(tuple("UNKNOWN", 504, "GATEWAY_TIMEOUT"), tuple("UNKNOWN", 504, "GATEWAY_TIMEOUT"));
        assertThat(api.providerCalls(id)).isEqualTo(2);
        transactions.assertBalances(operator, account, "100.00", "60.00");
    }

    /** Giving up must never release money that may have been paid. */
    @Test
    void whenTheRetriesRunOutTheMoneyStaysOnHoldAndThePaymentIsFlagged() {
        AccountRef account = accountWith("100.00");
        UUID id = api.pay(operator, newKey(), payment(account.id(), "40.00", ALWAYS_UNAVAILABLE))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();

        for (int attempt = 2; attempt <= 8; attempt++) {
            api.retryNow(id);
        }
        api.retryNow(id);

        PaymentBody exhausted = api.get(operator, id);
        assertThat(exhausted.status()).isEqualTo("PENDING");
        assertThat(exhausted.attempts()).isEqualTo(8);
        assertThat(exhausted.retriesExhausted()).isTrue();
        assertThat(exhausted.nextAttemptAt()).isNull();
        assertThat(api.providerCalls(id)).isEqualTo(8);
        transactions.assertBalances(operator, account, "100.00", "60.00");
    }

    // ---- Idempotency -----------------------------------------------------------------------

    @Test
    void aRetryWithTheSameKeyReturnsThePaymentAndNeverPaysTwice() {
        AccountRef account = accountWith("100.00");
        String key = newKey();
        Map<String, Object> body = payment(account.id(), "40.00", APPROVES);
        UUID id = api.pay(operator, key, body).expectStatus().isCreated()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();

        PaymentBody retried = api.pay(operator, key, body)
                .expectStatus().isCreated()
                .expectHeader().valueEquals(REPLAYED, "true")
                .expectBody(PaymentBody.class).returnResult().getResponseBody();

        assertThat(retried.id()).isEqualTo(id);
        assertThat(api.providerCalls(id)).isEqualTo(1);
        transactions.assertBalance(operator, account, "60.00");
        ProblemBody reused = api.pay(operator, key, payment(account.id(), "40.00", DECLINES))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody();
        assertThat(reused.code()).as("same key, another beneficiary").isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void aRetryOfAPendingPaymentShowsItsCurrentStateWithoutCallingTheProvider() {
        AccountRef account = accountWith("100.00");
        String key = newKey();
        Map<String, Object> body = payment(account.id(), "40.00", PENDING_THEN_APPROVES);
        UUID id = api.pay(operator, key, body).expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();

        api.pay(operator, key, body).expectStatus().isAccepted().expectHeader().valueEquals(REPLAYED, "true");
        assertThat(api.providerCalls(id)).isEqualTo(1);

        api.retryNow(id);
        api.pay(operator, key, body).expectStatus().isCreated().expectHeader().valueEquals(REPLAYED, "true");
    }

    // ---- Rules -----------------------------------------------------------------------------

    @Test
    void aPaymentRefusedByARuleIsRecordedAndNeverReachesTheProvider() {
        AccountRef account = accountWith("30.00");

        ProblemBody problem = api.pay(operator, newKey(), payment(account.id(), "40.00", APPROVES))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody();

        UUID id = problem.assertRejectedWith("INSUFFICIENT_FUNDS");
        PaymentBody payment = api.get(operator, id);
        assertThat(payment.status()).isEqualTo("REJECTED");
        assertThat(payment.attempts()).isZero();
        assertThat(payment.nextAttemptAt()).isNull();
        assertThat(api.providerCalls(id)).isZero();
        assertThat(transactions.lifecycleOf(operator, id)).containsExactly("CREATED", "REJECTED");
        transactions.assertBalance(operator, account, "30.00");
    }

    @Test
    void theAccountMustBeActiveAndInTheCurrencyOfThePayment() {
        AccountRef suspended = accountWith("100.00");
        transactions.changeStatus(operator, suspended, "SUSPENDED");

        api.pay(operator, newKey(), payment(suspended.id(), "10.00", APPROVES))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody()
                .assertRejectedWith("ACCOUNT_SUSPENDED");
        api.pay(operator, newKey(), payment(accountWith("100.00").id(), "10.00", "USD", APPROVES, null))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody()
                .assertRejectedWith("CURRENCY_MISMATCH");
    }

    /** The provider already paid: the money left, whatever happened to the account meanwhile. */
    @Test
    void aPendingPaymentCompletesEvenIfItsAccountWasSuspendedMeanwhile() {
        AccountRef account = accountWith("100.00");
        UUID id = api.pay(operator, newKey(), payment(account.id(), "40.00", PENDING_THEN_APPROVES))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();
        transactions.changeStatus(operator, account, "SUSPENDED");

        api.retryNow(id);

        assertThat(api.get(operator, id).status()).isEqualTo("COMPLETED");
        transactions.assertBalance(operator, account, "60.00");
    }

    @Test
    void anAccountWithMoneyOnHoldCannotBeClosed() {
        AccountRef account = accountWith("40.00");
        api.pay(operator, newKey(), payment(account.id(), "40.00", PENDING_THEN_APPROVES)).expectStatus().isAccepted();
        transactions.assertBalances(operator, account, "40.00", "0.00");

        client.put().uri("/api/v1/accounts/" + account.id() + "/status").headers(h -> h.setBearerAuth(operator))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", "CLOSED", "reason", "Integration test"))
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_HAS_BALANCE");
    }

    @Test
    void aPaymentCannotBeReversed() {
        AccountRef account = accountWith("100.00");
        UUID id = api.pay(operator, newKey(), payment(account.id(), "40.00", APPROVES))
                .expectStatus().isCreated()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();

        transactions.post(operator, reversalsOf(id), newKey(), reversal("Paid to the wrong beneficiary"))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody()
                .assertRejectedWith("TRANSACTION_NOT_REVERSIBLE");
        transactions.assertBalance(operator, account, "60.00");
    }

    // ---- Validation and reading ------------------------------------------------------------

    @Test
    void malformedPaymentsAreRefusedWithoutRecordingAnything() {
        UUID account = accountWith("100.00").id();

        api.pay(operator, newKey(), payment(account, "40.00", "hn00bank1234")).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("beneficiary.accountNumber");
        api.pay(operator, newKey(), payment(account, "0.00", APPROVES)).expectStatus().isBadRequest();
        api.pay(operator, newKey(), Map.of("sourceAccountId", account, "amount", "40.00", "currency", "HNL"))
                .expectStatus().isBadRequest();
        client.post().uri(PAYMENTS).headers(h -> h.setBearerAuth(operator))
                .contentType(MediaType.APPLICATION_JSON).body(payment(account, "40.00", APPROVES))
                .exchange()
                .expectStatus().isBadRequest();
        api.pay(operator, newKey(), payment(UUID.randomUUID(), "40.00", APPROVES)).expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_NOT_FOUND");
    }

    @Test
    void paymentsAreListedByAccountAndStatus() {
        AccountRef account = accountWith("100.00");
        UUID completed = api.pay(operator, newKey(), payment(account.id(), "10.00", APPROVES))
                .expectStatus().isCreated()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();
        api.pay(operator, newKey(), payment(account.id(), "10.00", DECLINES)).expectStatus().isEqualTo(422);

        transactions.get(auditor, PAYMENTS + "?accountId=" + account.id())
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.page.totalElements").isEqualTo(2)
                .jsonPath("$.content[0].status").isEqualTo("REJECTED")
                .jsonPath("$.content[0].beneficiary.accountNumber").isEqualTo(DECLINES);
        transactions.get(auditor, PAYMENTS + "?accountId=" + account.id() + "&status=COMPLETED")
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.page.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(completed.toString());
    }

    @Test
    void anythingThatIsNotAPaymentIsNotFound() {
        AccountRef account = accountWith("100.00");
        UUID deposit = transactions.post(operator, DEPOSITS, newKey(), cash(account.id(), "1.00", "HNL", null))
                .expectStatus().isCreated()
                .expectBody(TransactionBody.class).returnResult().getResponseBody().id();

        transactions.get(operator, PAYMENTS + "/" + deposit).expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("PAYMENT_NOT_FOUND");
        transactions.get(operator, PAYMENTS + "/" + UUID.randomUUID() + "/attempts").expectStatus().isNotFound();
    }

    // ---- The simulated provider itself ------------------------------------------------------

    @Test
    void theSimulatedProviderRequiresItsApiKey() {
        Map<String, Object> body = Map.of("reference", newKey(), "amount", "10.00", "currency", "HNL",
                "beneficiaryName", "Water Company", "beneficiaryAccount", APPROVES);

        client.post().uri("/simulator/v1/payments").contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_API_KEY");
        client.post().uri("/simulator/v1/payments").header("X-Api-Key", "wrong-key")
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange()
                .expectStatus().isUnauthorized();
        client.post().uri("/simulator/v1/payments").headers(h -> h.setBearerAuth(operator))
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void theSimulatedProviderRefusesAReferenceReusedForAnotherPayment() {
        String reference = newKey();
        Map<String, Object> body = Map.of("reference", reference, "amount", "10.00", "currency", "HNL",
                "beneficiaryName", "Water Company", "beneficiaryAccount", APPROVES);

        provider(body).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("APPROVED");
        provider(body).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("APPROVED");
        provider(Map.of("reference", reference, "amount", "99.00", "currency", "HNL",
                "beneficiaryName", "Water Company", "beneficiaryAccount", APPROVES))
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("REFERENCE_ALREADY_USED");
    }

    // ---- Helpers ---------------------------------------------------------------------------

    private ResponseSpec provider(Map<String, Object> body) {
        return client.post().uri("/simulator/v1/payments").header("X-Api-Key", "local-simulator-key")
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange();
    }

    /** A new HNL account with this balance, deposited through the API. */
    private AccountRef accountWith(String balance) {
        AccountRef account = transactions.newAccount(operator, "HNL");
        transactions.post(operator, DEPOSITS, newKey(), cash(account.id(), balance, "HNL", null))
                .expectStatus().isCreated();
        return account;
    }
}
