package io.github.kenercartagena.tps;

import static io.github.kenercartagena.tps.payments.PaymentsApi.APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.payment;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.REPLAYED;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.WITHDRAWALS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversal;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversalsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.Ledger;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.payments.PaymentsApi;
import io.github.kenercartagena.tps.payments.PaymentsApi.PaymentBody;
import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import io.github.kenercartagena.tps.transactions.TransactionsApi.TransactionBody;
import java.time.Duration;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * What happens when something breaks in the middle of an operation, and that TPS recovers
 * without losing or duplicating money:
 *
 * <ul>
 *   <li>a failure <em>after</em> the journal entry is posted rolls the whole operation
 *       back: no money moved, nothing recorded, and the idempotency key is free to retry;</li>
 *   <li>a payment the provider approved, whose approval TPS failed to record, stays pending
 *       with its money on hold, and is completed exactly once when the worker asks the
 *       provider again;</li>
 *   <li>while the database is unreachable, requests fail fast with {@code 503} and the
 *       service is reported not ready; once it is back, the same request succeeds.</li>
 * </ul>
 *
 * <p>Failures are injected with Mockito spies on the real beans. This is a Spring context of
 * its own (spies, shorter database timeouts) with its own database, which the last test
 * pauses: keep failure scenarios in this class.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.hikari.connection-timeout=2000",
        "spring.datasource.hikari.validation-timeout=1000",
        "spring.datasource.hikari.data-source-properties.connectTimeout=2",
        "spring.datasource.hikari.data-source-properties.socketTimeout=3"})
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FailureAndRecoveryTests {

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private LedgerVerifier verifier;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentWorker worker;

    @Autowired
    private PostgreSQLContainer database;

    @MockitoSpyBean
    private Ledger ledger;

    @MockitoSpyBean
    private PaymentTransactions paymentTransactions;

    private TransactionsApi api;
    private PaymentsApi payments;
    private String operator;

    @BeforeAll
    void createUsers() {
        api = new TransactionsApi(client);
        payments = new PaymentsApi(client, jdbc, worker);
        operator = new TestUsers(client, securityProperties).tokenFor(Role.OPERATOR);
    }

    @AfterEach
    void ledgerIsStillConsistent() {
        assertThat(verifier.verify().consistent()).as("ledger verification").isTrue();
    }

    // ---- A failure after the money moved in the ledger -----------------------------

    @Test
    void aFailureAfterTheJournalEntryIsPostedLeavesNoTraceAndTheKeyCanBeRetried() {
        AccountRef account = funded("100.00");
        int entriesBefore = journalEntries();
        failAfterEveryPosting();
        String key = newKey();

        api.post(operator, WITHDRAWALS, key, cash(account.id(), "40.00", "HNL", null))
                .expectStatus().isEqualTo(500)
                .expectBody().jsonPath("$.code").isEqualTo("INTERNAL_ERROR");

        api.assertBalance(operator, account, "100.00");
        assertThat(journalEntries()).as("journal entries").isEqualTo(entriesBefore);
        assertThat(transactionsWithKey(key)).as("transactions recorded with the key").isZero();

        stopInjectingFailures();
        api.post(operator, WITHDRAWALS, key, cash(account.id(), "40.00", "HNL", null))
                .expectStatus().isCreated()
                .expectHeader().doesNotExist(REPLAYED);
        api.assertBalance(operator, account, "60.00");
    }

    /** The reversal and the change of the original to REVERSED commit together, or neither. */
    @Test
    void aReversalThatFailsAfterPostingLeavesTheOriginalCompleted() {
        AccountRef account = api.newAccount(operator, "HNL");
        TransactionBody deposit = api.post(operator, DEPOSITS, newKey(), cash(account.id(), "80.00", "HNL", null))
                .expectStatus().isCreated()
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
        failAfterEveryPosting();

        api.post(operator, reversalsOf(deposit.id()), newKey(), reversal("Entered twice"))
                .expectStatus().isEqualTo(500);

        assertThat(api.transaction(operator, deposit.id()).status()).isEqualTo("COMPLETED");
        api.assertBalance(operator, account, "80.00");
        stopInjectingFailures();
        api.post(operator, reversalsOf(deposit.id()), newKey(), reversal("Entered twice"))
                .expectStatus().isCreated();
        assertThat(api.transaction(operator, deposit.id()).status()).isEqualTo("REVERSED");
        api.assertBalance(operator, account, "0.00");
    }

    // ---- A payment approved by the provider, but not recorded by TPS ---------------

    /**
     * The provider approves, then recording the approval fails (the second database
     * transaction of the attempt rolls back). TPS does not know the outcome: the payment
     * stays PENDING with its money on hold. The worker asks the provider again with the
     * same reference; the provider answers with the payment it already made, and TPS
     * completes it, once.
     */
    @Test
    void anApprovalThatCouldNotBeRecordedIsCompletedOnceWhenTheProviderIsAskedAgain() {
        AccountRef account = funded("500.00");
        doThrow(new IllegalStateException("Injected failure while recording the approval"))
                .doCallRealMethod()
                .when(spied(paymentTransactions)).complete(any(), any());

        PaymentBody pending = payments.pay(operator, newKey(), payment(account.id(), "100.00", APPROVES))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody();

        assertThat(pending.status()).isEqualTo("PENDING");
        api.assertBalances(operator, account, "500.00", "400.00");
        assertThat(payments.providerCalls(pending.id())).isEqualTo(1);

        payments.retryNow(pending.id());

        PaymentBody completed = payments.get(operator, pending.id());
        assertThat(completed.status()).isEqualTo("COMPLETED");
        assertThat(payments.providerCalls(pending.id())).as("calls, all with the same reference").isEqualTo(2);
        assertThat(simulatedPaymentsWithReference(pending.id())).as("payments made by the provider").isEqualTo(1);
        assertThat(payments.journalEntriesOf(pending.id())).as("journal entries of the payment").isEqualTo(1);
        api.assertBalance(operator, account, "400.00");
    }

    // ---- The database becomes unreachable ------------------------------------------

    @Test
    void whileTheDatabaseIsUnreachableRequestsFailFastWith503AndTheSameRequestSucceedsLater() {
        AccountRef account = funded("100.00");
        String key = newKey();

        pauseDatabase();
        try {
            client.get().uri("/actuator/health/readiness").exchange().expectStatus().isEqualTo(503);
            client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();

            long start = System.nanoTime();
            api.post(operator, DEPOSITS, key, cash(account.id(), "50.00", "HNL", null))
                    .expectStatus().isEqualTo(503)
                    .expectHeader().valueEquals("Retry-After", "5")
                    .expectBody().jsonPath("$.code").isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).as("time to fail")
                    .isLessThan(Duration.ofSeconds(10));
        } finally {
            resumeDatabase();
        }

        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).untilAsserted(() ->
                client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk());
        api.post(operator, DEPOSITS, key, cash(account.id(), "50.00", "HNL", null))
                .expectStatus().isCreated()
                .expectHeader().doesNotExist(REPLAYED);
        api.assertBalance(operator, account, "150.00");
    }

    // ---- Helpers -------------------------------------------------------------------

    private AccountRef funded(String amount) {
        AccountRef account = api.newAccount(operator, "HNL");
        api.post(operator, DEPOSITS, newKey(), cash(account.id(), amount, "HNL", null)).expectStatus().isCreated();
        return account;
    }

    /** Every journal entry is posted for real, then the operation fails. */
    private void failAfterEveryPosting() {
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("Injected failure after the journal entry was posted");
        }).when(spied(ledger)).post(any());
    }

    private void stopInjectingFailures() {
        doCallRealMethod().when(spied(ledger)).post(any());
    }

    /**
     * The spy behind the bean's transactional proxy. Stubbing through the proxy would go
     * through its transaction rules (e.g. MANDATORY: "a transaction must be running").
     */
    private static <T> T spied(T bean) {
        return AopTestUtils.getUltimateTargetObject(bean);
    }

    private int journalEntries() {
        return jdbc.queryForObject("select count(*) from journal_entries", Integer.class);
    }

    private int transactionsWithKey(String key) {
        return jdbc.queryForObject("select count(*) from transactions where idempotency_key = ?", Integer.class, key);
    }

    private int simulatedPaymentsWithReference(UUID paymentId) {
        return jdbc.queryForObject("select count(*) from simulator_payments where reference = ?", Integer.class,
                paymentId.toString());
    }

    private void pauseDatabase() {
        DockerClientFactory.lazyClient().pauseContainerCmd(database.getContainerId()).exec();
    }

    private void resumeDatabase() {
        DockerClientFactory.lazyClient().unpauseContainerCmd(database.getContainerId()).exec();
    }
}
