package io.github.kenercartagena.tps.reconciliation;

import static io.github.kenercartagena.tps.payments.PaymentsApi.ALWAYS_UNAVAILABLE;
import static io.github.kenercartagena.tps.payments.PaymentsApi.ANSWER_LOST;
import static io.github.kenercartagena.tps.payments.PaymentsApi.APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.DECLINES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.LISTED_TWICE;
import static io.github.kenercartagena.tps.payments.PaymentsApi.PENDING_THEN_APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.RETURNED_LATER;
import static io.github.kenercartagena.tps.payments.PaymentsApi.SETTLES_ANOTHER_AMOUNT;
import static io.github.kenercartagena.tps.payments.PaymentsApi.payment;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.MutableClock;
import io.github.kenercartagena.tps.TestcontainersConfiguration;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.payments.PaymentsApi;
import io.github.kenercartagena.tps.payments.PaymentsApi.PaymentBody;
import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.simulator.application.SimulatorProperties;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

/**
 * Reconciliation end to end: real payments through the simulated provider, its real
 * statement over HTTP, a real database. The provider's scenarios make every discrepancy
 * happen on purpose; the clock can move to tomorrow, when a day's statement is complete.
 *
 * <p>A context of its own (its own clock and database), where a payment gives up after
 * two calls instead of eight. All tests reconcile the same day, so each one finds its
 * payments by their reference.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "tps.payments.retry.max-attempts=2")
@AutoConfigureRestTestClient
@Import({TestcontainersConfiguration.class, MutableClock.Configuration.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReconciliationIntegrationTests {

    private static final String RUNS = "/api/v1/reconciliation/runs";
    private static final String ITEMS = "/api/v1/reconciliation/items/";

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private SimulatorProperties simulatorProperties;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentWorker worker;

    @Autowired
    private LedgerVerifier verifier;

    @Autowired
    private MutableClock clock;

    private TestUsers users;
    private PaymentsApi payments;
    private TransactionsApi transactions;
    private String operator;
    private String auditor;

    @BeforeAll
    void createUsers() {
        users = new TestUsers(client, securityProperties);
        payments = new PaymentsApi(client, jdbc, worker);
        transactions = payments.transactions();
        operator = users.tokenFor(Role.OPERATOR);
        auditor = users.tokenFor(Role.AUDITOR);
    }

    @AfterEach
    void backToTodayAndTheLedgerIsStillConsistent() {
        clock.reset();
        assertThat(verifier.verify().consistent()).as("ledger verification").isTrue();
    }

    // ---- One run, every outcome -------------------------------------------------------------

    @Test
    void aRunSettlesWhatTpsNeverLearnedAndReportsEveryDiscrepancy() {
        AccountRef account = accountWith("1000.00");
        // First, and retried at once: no other payment of this test is due for the worker.
        UUID neverProcessed = paid(account, "80.00", ALWAYS_UNAVAILABLE, 202);
        payments.retryNow(neverProcessed);
        assertThat(payments.get(operator, neverProcessed).retriesExhausted()).isTrue();
        UUID matched = paid(account, "10.00", APPROVES, 201);
        UUID answerLost = paid(account, "20.00", ANSWER_LOST, 202);
        UUID otherAmount = paid(account, "30.00", SETTLES_ANOTHER_AMOUNT, 201);
        UUID listedTwice = paid(account, "40.00", LISTED_TWICE, 201);
        UUID returned = paid(account, "50.00", RETURNED_LATER, 201);
        UUID declined = paid(account, "60.00", DECLINES, 422);
        UUID pending = paid(account, "70.00", PENDING_THEN_APPROVES, 202);
        String outsideTps = "outside-tps-" + UUID.randomUUID().toString().substring(0, 8);
        payDirectlyAtTheProvider(outsideTps, "15.00");

        RunBody run = reconcile(operator, today()).expectStatus().isCreated()
                .expectHeader().exists("Location")
                .expectBody(RunBody.class).returnResult().getResponseBody();

        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.statementComplete()).as("today is not over").isFalse();
        assertThat(run.businessDate()).isEqualTo(today());
        assertThat(run.startedBy()).isNotNull();
        Map<String, ItemBody> items = itemsOf(run.id());
        assertItem(items, matched, "MATCHED", "NOT_REQUIRED", "COMPLETED");
        assertItem(items, answerLost, "SETTLED_FROM_STATEMENT", "NOT_REQUIRED", "COMPLETED");
        assertItem(items, otherAmount, "AMOUNT_MISMATCH", "OPEN", "COMPLETED");
        assertItem(items, listedTwice, "DUPLICATE_AT_PROVIDER", "OPEN", "COMPLETED");
        assertItem(items, returned, "STATUS_MISMATCH", "OPEN", "COMPLETED");
        assertItem(items, declined, "MATCHED", "NOT_REQUIRED", "REJECTED");
        assertItem(items, pending, "PENDING_AT_PROVIDER", "NOT_REQUIRED", "PENDING");
        assertItem(items, neverProcessed, "MISSING_AT_PROVIDER", "OPEN", "PENDING");
        assertThat(items.get(outsideTps)).satisfies(item -> {
            assertThat(item.outcome()).isEqualTo("MISSING_IN_TPS");
            assertThat(item.reviewStatus()).isEqualTo("OPEN");
            assertThat(item.paymentId()).isNull();
            assertThat(item.providerAmount()).isEqualTo("15.00");
        });
        assertThat(items.get(otherAmount.toString()).tpsAmount()).isEqualTo("30.00");
        assertThat(items.get(otherAmount.toString()).providerAmount()).isEqualTo("31.00");
        assertThat(items.get(listedTwice.toString()).statementLines()).isEqualTo(2);
        assertThat(items.get(returned.toString()).providerStatus()).isEqualTo("RETURNED");
        // Discrepancies: open, or keeping the resolution of an earlier run of the day.
        assertThat(run.discrepancies()).isEqualTo(items.values().stream()
                .filter(item -> !item.reviewStatus().equals("NOT_REQUIRED")).count());
        assertThat(run.openDiscrepancies()).isEqualTo(items.values().stream()
                .filter(item -> item.reviewStatus().equals("OPEN")).count());

        // The payment whose answer was lost is now paid, once, without calling the provider again.
        PaymentBody settled = payments.get(operator, answerLost);
        assertThat(settled.status()).isEqualTo("COMPLETED");
        assertThat(settled.attempts()).isEqualTo(1);
        assertThat(settled.providerReference()).isNotNull();
        assertThat(payments.journalEntriesOf(answerLost)).isEqualTo(1);
        assertThat(transactions.lifecycleOf(operator, answerLost))
                .containsExactly("CREATED", "PENDING", "PROCESSING", "COMPLETED");
        // 1000 - 10 - 20 - 30 - 40 - 50 paid; 70 and 80 still on hold; the 60 declined.
        transactions.assertBalances(operator, account, "850.00", "700.00");

        // Today's statement is not complete: it does not prove the provider never had it.
        problemOf(resolve(operator, items.get(neverProcessed.toString()).id(), "RELEASE_PAYMENT", "Never received"),
                422, "RESOLUTION_NOT_ALLOWED");
        // Releasing is only for a payment missing at the provider.
        problemOf(resolve(operator, items.get(otherAmount.toString()).id(), "RELEASE_PAYMENT", "Release it"),
                422, "RESOLUTION_NOT_ALLOWED");
        // Nothing to review.
        problemOf(resolve(operator, items.get(matched.toString()).id(), "ACKNOWLEDGE", "Fine"),
                409, "RECONCILIATION_ITEM_NOT_OPEN");

        // The statement is kept as it was read, and the run is in the audit trail.
        List<LineBody> statement = get(auditor, RUNS + "/" + run.id() + "/statement?size=500").expectStatus().isOk()
                .expectBody(LinePage.class).returnResult().getResponseBody().content();
        assertThat(statement).filteredOn(line -> line.reference().equals(listedTwice.toString())).hasSize(2);
        assertThat(statement).extracting(LineBody::reference).doesNotContain(neverProcessed.toString());
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_events
                where action = 'RECONCILIATION_RUN_COMPLETED' and resource_id = ?""", Integer.class,
                run.id().toString())).isEqualTo(1);
    }

    // ---- The next day: a complete statement -------------------------------------------------

    @Test
    void aCompleteStatementProvesThatThePaymentNeverReachedTheProviderSoItsMoneyCanBeReleased() {
        AccountRef account = accountWith("100.00");
        UUID neverProcessed = paid(account, "40.00", ALWAYS_UNAVAILABLE, 202);
        payments.retryNow(neverProcessed);
        LocalDate day = today();
        RunBody partial = reconcile(operator, day).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();
        UUID partialItem = itemsOf(partial.id()).get(neverProcessed.toString()).id();

        clock.advance(Duration.ofDays(1));
        String tomorrowsOperator = users.tokenFor(Role.OPERATOR);
        RunBody complete = reconcile(tomorrowsOperator, day).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();

        assertThat(complete.statementComplete()).isTrue();
        assertThat(run(tomorrowsOperator, partial.id()).supersededBy()).isEqualTo(complete.id());
        ItemBody missing = itemsOf(complete.id(), tomorrowsOperator).get(neverProcessed.toString());
        assertThat(missing.outcome()).isEqualTo("MISSING_AT_PROVIDER");
        problemOf(resolve(tomorrowsOperator, partialItem, "RELEASE_PAYMENT", "Never received"),
                409, "RECONCILIATION_RUN_SUPERSEDED");

        ItemBody released = resolve(tomorrowsOperator, missing.id(), "RELEASE_PAYMENT",
                "The provider's complete statement does not list it; ticket 77.")
                .expectStatus().isOk()
                .expectBody(ItemBody.class).returnResult().getResponseBody();

        assertThat(released.reviewStatus()).isEqualTo("RESOLVED");
        assertThat(released.resolution()).isEqualTo("PAYMENT_RELEASED");
        assertThat(released.resolutionNote()).contains("ticket 77");
        assertThat(released.resolvedBy()).isNotNull();
        PaymentBody failed = payments.get(tomorrowsOperator, neverProcessed);
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.rejectionCode()).isEqualTo("PAYMENT_NOT_PROCESSED");
        assertThat(failed.rejectionDetail()).contains("ticket 77");
        transactions.assertBalance(tomorrowsOperator, account, "100.00");
        problemOf(resolve(tomorrowsOperator, missing.id(), "ACKNOWLEDGE", "Again"),
                409, "RECONCILIATION_ITEM_NOT_OPEN");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_events
                where action = 'RECONCILIATION_ITEM_RESOLVED' and resource_id = ?""", Integer.class,
                missing.id().toString())).isEqualTo(1);
    }

    @Test
    void aCompletedPaymentCannotBeReleased() {
        AccountRef account = accountWith("100.00");
        UUID approved = paid(account, "40.00", APPROVES, 201);
        LocalDate day = today();
        clock.advance(Duration.ofDays(1));
        String tomorrowsOperator = users.tokenFor(Role.OPERATOR);
        jdbc.update("update simulator_payments set created_at = created_at - interval '2 days' where reference = ?",
                approved.toString());
        RunBody run = reconcile(tomorrowsOperator, day).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();
        ItemBody missing = itemsOf(run.id(), tomorrowsOperator).get(approved.toString());
        assertThat(missing.outcome()).as("the provider listed it on another day").isEqualTo("MISSING_AT_PROVIDER");
        assertThat(missing.reviewStatus()).isEqualTo("OPEN");

        problemOf(resolve(tomorrowsOperator, missing.id(), "RELEASE_PAYMENT", "Release it"),
                422, "PAYMENT_NOT_RELEASABLE");

        assertThat(payments.get(tomorrowsOperator, approved).status()).isEqualTo("COMPLETED");
        transactions.assertBalance(tomorrowsOperator, account, "60.00");
        assertThat(item(tomorrowsOperator, missing.id()).reviewStatus()).as("rolled back").isEqualTo("OPEN");
    }

    // ---- Reconciling a day again ----------------------------------------------------------------

    @Test
    void anAcknowledgedDiscrepancyStaysResolvedWhenTheDayIsReconciledAgain() {
        AccountRef account = accountWith("100.00");
        UUID otherAmount = paid(account, "30.00", SETTLES_ANOTHER_AMOUNT, 201);
        RunBody first = reconcile(operator, today()).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();
        ItemBody discrepancy = itemsOf(first.id()).get(otherAmount.toString());

        ItemBody acknowledged = resolve(operator, discrepancy.id(), "ACKNOWLEDGE",
                "The provider charged its 1.00 fee on top; claim 4411.")
                .expectStatus().isOk()
                .expectBody(ItemBody.class).returnResult().getResponseBody();
        assertThat(acknowledged.resolution()).isEqualTo("ACKNOWLEDGED");
        assertThat(openDiscrepancies()).extracting(ItemBody::reference).doesNotContain(otherAmount.toString());

        RunBody second = reconcile(operator, today()).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();

        ItemBody again = itemsOf(second.id()).get(otherAmount.toString());
        assertThat(again.outcome()).isEqualTo("AMOUNT_MISMATCH");
        assertThat(again.reviewStatus()).isEqualTo("RESOLVED");
        assertThat(again.resolutionCarriedFrom()).isEqualTo(discrepancy.id());
        assertThat(again.resolutionNote()).contains("claim 4411");
        assertThat(run(operator, first.id()).supersededBy()).isEqualTo(second.id());
        assertThat(items(get(auditor, "/api/v1/reconciliation/discrepancies?reviewStatus=RESOLVED&size=100")))
                .extracting(ItemBody::id).contains(again.id()).doesNotContain(acknowledged.id());
        assertThat(openDiscrepancies()).allSatisfy(item -> assertThat(item.runId()).isNotEqualTo(first.id()));
    }

    // ---- Runs that cannot happen ----------------------------------------------------------------

    @Test
    void aDayIsReconciledOnceAtATimeUnlessTheRunningOneWasAbandoned() {
        LocalDate busy = today().minusDays(40);
        LocalDate abandonedDay = today().minusDays(41);
        insertRunningRun(busy, Instant.now());
        UUID abandoned = insertRunningRun(abandonedDay, Instant.now().minus(Duration.ofHours(1)));

        problemOf(reconcile(operator, busy), 409, "RECONCILIATION_IN_PROGRESS");
        RunBody run = reconcile(operator, abandonedDay).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();

        assertThat(run.status()).isEqualTo("COMPLETED");
        RunBody old = run(operator, abandoned);
        assertThat(old.status()).isEqualTo("FAILED");
        assertThat(old.failureReason()).startsWith("Abandoned");
        // The history of the day, newest first, and filtered by status.
        assertThat(runs("?date=" + abandonedDay)).extracting(RunBody::id).containsExactly(run.id(), abandoned);
        assertThat(runs("?date=" + abandonedDay + "&status=FAILED")).extracting(RunBody::id).containsExactly(abandoned);
        assertThat(runs("?status=RUNNING")).extracting(RunBody::businessDate).contains(busy)
                .doesNotContain(abandonedDay);
        assertThat(runs("")).extracting(RunBody::id).contains(run.id(), abandoned);
    }

    @Test
    void aDayToComeCannotBeReconciledAndOnlyOperatorsReconcile() {
        problemOf(reconcile(operator, today().plusDays(1)), 422, "RECONCILIATION_DATE_INVALID");
        reconcile(auditor, today()).expectStatus().isForbidden();
        client.post().uri(RUNS).headers(h -> h.setBearerAuth(operator)).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of()).exchange().expectStatus().isBadRequest();
        get(auditor, RUNS + "/" + UUID.randomUUID()).expectStatus().isNotFound();
        get(auditor, ITEMS + UUID.randomUUID()).expectStatus().isNotFound();
    }

    // ---- The provider's statement API -------------------------------------------------------------

    @Test
    void theProviderPublishesItsStatementOnlyToWhoeverHasTheKey() {
        String path = "/simulator/v1/statements/" + today();
        client.get().uri(path).exchange().expectStatus().isUnauthorized();
        client.get().uri(path).header("X-Api-Key", "a-wrong-key").exchange().expectStatus().isUnauthorized();

        client.get().uri(path).header("X-Api-Key", simulatorProperties.apiKey()).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.date").isEqualTo(today().toString())
                .jsonPath("$.complete").isEqualTo(false)
                .jsonPath("$.lines").isArray();
        client.get().uri("/simulator/v1/statements/" + today().minusDays(1)).header("X-Api-Key",
                        simulatorProperties.apiKey()).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.complete").isEqualTo(true);
        client.get().uri("/simulator/v1/statements/" + today().plusDays(1)).header("X-Api-Key",
                        simulatorProperties.apiKey()).exchange()
                .expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("STATEMENT_NOT_AVAILABLE");
    }

    // ---- Database guarantees -------------------------------------------------------------------------

    @Test
    void resultsAndStatementsCannotBeRewritten() {
        AccountRef account = accountWith("100.00");
        UUID otherAmount = paid(account, "30.00", SETTLES_ANOTHER_AMOUNT, 201);
        RunBody run = reconcile(operator, today()).expectStatus().isCreated()
                .expectBody(RunBody.class).returnResult().getResponseBody();
        ItemBody item = itemsOf(run.id()).get(otherAmount.toString());

        assertRefused("update reconciliation_items set outcome = 'MATCHED' where id = ?", item.id());
        assertRefused("update reconciliation_items set review_status = 'NOT_REQUIRED' where id = ?", item.id());
        assertRefused("""
                update reconciliation_items set review_status = 'RESOLVED', resolution = 'PAYMENT_RELEASED',
                       resolution_note = 'x', resolved_by = gen_random_uuid(), resolved_at = now()
                where id = ?""", item.id());
        assertRefused("delete from reconciliation_items where id = ?", item.id());
        assertRefused("update reconciliation_statement_lines set amount = 30.00 where run_id = ?", run.id());
        assertRefused("delete from reconciliation_statement_lines where run_id = ?", run.id());
        assertRefused("update reconciliation_runs set discrepancies = 0 where id = ?", run.id());
        assertRefused("update reconciliation_runs set status = 'RUNNING', finished_at = null where id = ?",
                run.id());
        assertRefused("delete from reconciliation_runs where id = ?", run.id());

        resolve(operator, item.id(), "ACKNOWLEDGE", "Handled with the provider.").expectStatus().isOk();
        assertRefused("update reconciliation_items set resolution_note = 'Something else' where id = ?", item.id());
    }

    // ---- Helpers ---------------------------------------------------------------------------------------

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private AccountRef accountWith(String balance) {
        AccountRef account = transactions.newAccount(operator, "HNL");
        transactions.post(operator, DEPOSITS, newKey(), cash(account.id(), balance, "HNL", null))
                .expectStatus().isCreated();
        return account;
    }

    /** Pays through TPS and returns the payment's id (also in a 422 or 502 problem). */
    private UUID paid(AccountRef account, String amount, String beneficiaryAccount, int expectedStatus) {
        return payments.pay(operator, newKey(), payment(account.id(), amount, beneficiaryAccount))
                .expectStatus().isEqualTo(expectedStatus)
                .expectBody(IdOrTransaction.class).returnResult().getResponseBody().paymentId();
    }

    /** A payment someone sent to the provider without TPS. */
    private void payDirectlyAtTheProvider(String reference, String amount) {
        client.post().uri("/simulator/v1/payments").header("X-Api-Key", simulatorProperties.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("reference", reference, "amount", amount, "currency", "HNL",
                        "beneficiaryName", "Someone Else", "beneficiaryAccount", "HN00OTHER0001234"))
                .exchange()
                .expectStatus().isOk();
    }

    private ResponseSpec reconcile(String token, LocalDate date) {
        return client.post().uri(RUNS).headers(h -> h.setBearerAuth(token)).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("date", date.toString())).exchange();
    }

    private ResponseSpec resolve(String token, UUID itemId, String action, String note) {
        return client.post().uri(ITEMS + itemId + "/resolution").headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("action", action, "note", note)).exchange();
    }

    private ResponseSpec get(String token, String uri) {
        return client.get().uri(uri).headers(h -> h.setBearerAuth(token)).exchange();
    }

    private RunBody run(String token, UUID runId) {
        return get(token, RUNS + "/" + runId).expectStatus().isOk()
                .expectBody(RunBody.class).returnResult().getResponseBody();
    }

    private List<RunBody> runs(String query) {
        return get(auditor, RUNS + query + (query.isEmpty() ? "?" : "&") + "size=100").expectStatus().isOk()
                .expectBody(RunPage.class).returnResult().getResponseBody().content();
    }

    private ItemBody item(String token, UUID itemId) {
        return get(token, ITEMS + itemId).expectStatus().isOk()
                .expectBody(ItemBody.class).returnResult().getResponseBody();
    }

    private Map<String, ItemBody> itemsOf(UUID runId) {
        return itemsOf(runId, operator);
    }

    /** The results of a run, by reference. */
    private Map<String, ItemBody> itemsOf(UUID runId, String token) {
        return items(get(token, RUNS + "/" + runId + "/items?size=100")).stream()
                .collect(Collectors.toMap(ItemBody::reference, Function.identity()));
    }

    private List<ItemBody> openDiscrepancies() {
        return items(get(auditor, "/api/v1/reconciliation/discrepancies?size=100"));
    }

    /** The items of a page that must hold them all. */
    private static List<ItemBody> items(ResponseSpec response) {
        ItemPage page = response.expectStatus().isOk().expectBody(ItemPage.class).returnResult().getResponseBody();
        assertThat(page.page().totalPages()).as("everything fits in one page").isLessThanOrEqualTo(1);
        return page.content();
    }

    private static void problemOf(ResponseSpec response, int status, String code) {
        response.expectStatus().isEqualTo(status).expectBody().jsonPath("$.code").isEqualTo(code);
    }

    private UUID insertRunningRun(LocalDate date, Instant startedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into reconciliation_runs (id, provider, business_date, status, started_at)
                values (?, 'SIMULATOR', ?, 'RUNNING', ?)""", id, date, Timestamp.from(startedAt));
        return id;
    }

    private void assertRefused(String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).as(sql).isInstanceOf(DataAccessException.class);
    }

    private static void assertItem(Map<String, ItemBody> items, UUID paymentId, String outcome, String review,
            String tpsStatus) {
        assertThat(items.get(paymentId.toString())).as("result of %s", paymentId).isNotNull().satisfies(item -> {
            assertThat(item.outcome()).as("outcome of %s", paymentId).isEqualTo(outcome);
            assertThat(item.reviewStatus()).as("review of %s", paymentId).isEqualTo(review);
            assertThat(item.tpsStatus()).as("TPS status of %s", paymentId).isEqualTo(tpsStatus);
            assertThat(item.paymentId()).isEqualTo(paymentId);
            assertThat(item.detail()).isNotBlank();
        });
    }

    /** The id of a payment: {@code id} when it is returned, {@code transactionId} in a problem. */
    record IdOrTransaction(@Nullable UUID id, @Nullable UUID transactionId) {

        UUID paymentId() {
            return id != null ? id : Objects.requireNonNull(transactionId);
        }
    }

    record RunBody(UUID id, String provider, LocalDate businessDate, String status, @Nullable Boolean statementComplete,
            int statementLines, int tpsPayments, int matched, int settled, int discrepancies, long openDiscrepancies,
            @Nullable String failureReason, @Nullable UUID supersededBy, @Nullable UUID startedBy) {
    }

    record ItemBody(UUID id, UUID runId, LocalDate businessDate, String reference, @Nullable UUID paymentId,
            String outcome, String reviewStatus, @Nullable String tpsStatus, @Nullable String tpsAmount,
            @Nullable String providerStatus, @Nullable String providerAmount, int statementLines, String detail,
            @Nullable String resolution, @Nullable String resolutionNote, @Nullable UUID resolvedBy,
            @Nullable UUID resolutionCarriedFrom) {
    }

    record LineBody(int lineNumber, String reference, String amount, String status) {
    }

    record ItemPage(List<ItemBody> content, PageMetadata page) {
    }

    record RunPage(List<RunBody> content, PageMetadata page) {
    }

    record LinePage(List<LineBody> content, PageMetadata page) {
    }

    record PageMetadata(long size, long number, long totalElements, long totalPages) {
    }
}
