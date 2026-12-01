package io.github.kenercartagena.tps.payments;

import static io.github.kenercartagena.tps.payments.PaymentsApi.PENDING_THEN_APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.payment;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.TestcontainersConfiguration;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.payments.PaymentsApi.PaymentBody;
import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Payment rules that PostgreSQL enforces by itself (migration {@code V8}), checked with SQL
 * that bypasses the application: holds, the {@code PAYMENT} type, payments and their
 * attempts. Each statement runs in a transaction that is rolled back. CHECK constraints
 * are evaluated before foreign keys, so inserted rows may reference ids that do not exist:
 * the rule under test is what rejects them. Rules about changing a row use a real pending
 * payment, made through the API.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentsDatabaseConstraintsTests {

    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    /** {@code restrict_violation}, raised by the guard triggers. */
    private static final String RESTRICT_VIOLATION = "23001";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentWorker worker;

    /** A pending payment: its transaction, its payment, its active hold and one attempt. */
    private UUID pending;

    @BeforeAll
    void createPendingPayment() {
        PaymentsApi api = new PaymentsApi(client, jdbc, worker);
        TransactionsApi transactions = api.transactions();
        String operator = new TestUsers(client, securityProperties).tokenFor(Role.OPERATOR);
        AccountRef account = transactions.newAccount(operator, "HNL");
        transactions.post(operator, DEPOSITS, newKey(), cash(account.id(), "100.00", "HNL", null))
                .expectStatus().isCreated();
        pending = api.pay(operator, newKey(), payment(account.id(), "40.00", PENDING_THEN_APPROVES))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();
    }

    // ---- Holds -----------------------------------------------------------------------------

    @Test
    void aHoldIsPositiveAndItsStatusSaysWhetherItEnded() {
        assertRejected(CHECK_VIOLATION, hold("0.00", "ACTIVE", "NULL"));
        assertRejected(CHECK_VIOLATION, hold("10.00", "SPENT", "NULL"));
        assertRejected(CHECK_VIOLATION, hold("10.00", "CAPTURED", "NULL"));
        assertRejected(CHECK_VIOLATION, hold("10.00", "ACTIVE", "now()"));
    }

    @Test
    void anOperationHoldsMoneyOnlyOnce() {
        UUID account = jdbc.queryForObject("select account_id from account_holds where transaction_id = ?",
                UUID.class, pending);
        assertRejected(UNIQUE_VIOLATION, """
                INSERT INTO account_holds (id, account_id, transaction_id, amount, currency, status, created_at)
                VALUES ('%s', '%s', '%s', 10, 'HNL', 'ACTIVE', now())""".formatted(UUID.randomUUID(), account, pending));
    }

    @Test
    void aHoldEndsOnceAndNothingElseChanges() {
        String hold = "(select id from account_holds where transaction_id = '%s')".formatted(pending);

        assertAccepted("UPDATE account_holds SET status = 'CAPTURED', resolved_at = now() WHERE id = " + hold);
        assertRejected(RESTRICT_VIOLATION, "UPDATE account_holds SET amount = 1 WHERE id = " + hold);
        assertRejected(RESTRICT_VIOLATION, """
                UPDATE account_holds SET status = 'CAPTURED', resolved_at = now() WHERE id = %s;
                UPDATE account_holds SET status = 'RELEASED' WHERE id = %s""".formatted(hold, hold));
        assertRejected(RESTRICT_VIOLATION, "DELETE FROM account_holds WHERE id = " + hold);
    }

    // ---- The PAYMENT type ------------------------------------------------------------------

    @Test
    void aPaymentOnlyDebitsItsSourceAccount() {
        assertRejected(CHECK_VIOLATION, transaction("PAYMENT", "PENDING", "NULL", "'%s'".formatted(UUID.randomUUID())));
        assertRejected(CHECK_VIOLATION, transaction("PAYMENT", "PENDING", "'%s'".formatted(UUID.randomUUID()),
                "'%s'".formatted(UUID.randomUUID())));
    }

    @Test
    void onlyAPaymentWaitsOrFailsAndAPaymentIsNeverReversed() {
        String account = "'%s'".formatted(UUID.randomUUID());
        assertRejected(CHECK_VIOLATION, transaction("WITHDRAWAL", "PENDING", account, "NULL"));
        assertRejected(CHECK_VIOLATION, """
                INSERT INTO transactions (id, type, status, amount, currency, source_account_id,
                                          idempotency_key, request_hash, journal_entry_id, created_by,
                                          created_at, updated_at, processed_at)
                VALUES ('%s', 'PAYMENT', 'REVERSED', 10, 'HNL', %s, '%s', '%s', '%s', '%s', now(), now(),
                        now())""".formatted(UUID.randomUUID(), account, UUID.randomUUID(), "a".repeat(64),
                UUID.randomUUID(), UUID.randomUUID()));
    }

    // ---- Payments and their attempts ---------------------------------------------------------

    @Test
    void aBeneficiaryAccountHasItsFormat() {
        assertRejected(CHECK_VIOLATION, paymentRow("hn00bank1234", "NULL", "FALSE"));
        assertRejected(CHECK_VIOLATION, paymentRow("HN-00", "NULL", "FALSE"));
    }

    @Test
    void aPaymentWhoseRetriesRanOutIsNotScheduled() {
        assertRejected(CHECK_VIOLATION, paymentRow("HN00BANK1234", "now()", "TRUE"));
    }

    @Test
    void whoIsPaidNeverChangesAndPaymentsAreNeverDeleted() {
        assertRejected(RESTRICT_VIOLATION,
                "UPDATE payments SET beneficiary_account = 'HN00BANK9999' WHERE transaction_id = '%s'".formatted(pending));
        assertRejected(RESTRICT_VIOLATION,
                "UPDATE payments SET attempts = 0 WHERE transaction_id = '%s'".formatted(pending));
        assertRejected(RESTRICT_VIOLATION, "DELETE FROM payments WHERE transaction_id = '%s'".formatted(pending));
        assertAccepted("UPDATE payments SET next_attempt_at = now() WHERE transaction_id = '%s'".formatted(pending));
    }

    @Test
    void anAttemptIsImmutableAndAnUnfinishedAnswerSaysWhy() {
        assertRejected(RESTRICT_VIOLATION,
                "UPDATE payment_attempts SET outcome = 'APPROVED' WHERE transaction_id = '%s'".formatted(pending));
        assertRejected(RESTRICT_VIOLATION,
                "DELETE FROM payment_attempts WHERE transaction_id = '%s'".formatted(pending));
        assertRejected(CHECK_VIOLATION, """
                INSERT INTO payment_attempts (id, transaction_id, attempt_number, started_at, duration_ms, outcome)
                VALUES ('%s', '%s', 99, now(), 5, 'UNKNOWN')""".formatted(UUID.randomUUID(), pending));
        assertRejected(UNIQUE_VIOLATION, """
                INSERT INTO payment_attempts (id, transaction_id, attempt_number, started_at, duration_ms, outcome)
                VALUES ('%s', '%s', 1, now(), 5, 'PENDING')""".formatted(UUID.randomUUID(), pending));
    }

    // ---- Helpers -----------------------------------------------------------------------------

    private static String hold(String amount, String status, String resolvedAt) {
        return """
                INSERT INTO account_holds (id, account_id, transaction_id, amount, currency, status,
                                           created_at, resolved_at)
                VALUES ('%s', '%s', '%s', %s, 'HNL', '%s', now(), %s)"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), amount, status, resolvedAt);
    }

    private static String transaction(String type, String status, String source, String destination) {
        return """
                INSERT INTO transactions (id, type, status, amount, currency, source_account_id,
                                          destination_account_id, idempotency_key, request_hash,
                                          created_by, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 10, 'HNL', %s, %s, '%s', '%s', '%s', now(), now())"""
                .formatted(UUID.randomUUID(), type, status, source, destination, UUID.randomUUID(),
                        "a".repeat(64), UUID.randomUUID());
    }

    private static String paymentRow(String beneficiaryAccount, String nextAttemptAt, String exhausted) {
        return """
                INSERT INTO payments (transaction_id, beneficiary_name, beneficiary_account, provider,
                                      next_attempt_at, retries_exhausted, created_at, updated_at)
                VALUES ('%s', 'Water Company', '%s', 'SIMULATOR', %s, %s, now(), now())"""
                .formatted(UUID.randomUUID(), beneficiaryAccount, nextAttemptAt, exhausted);
    }

    private void assertAccepted(String sql) {
        execute(sql, statement -> statement.execute(sql));
    }

    private void assertRejected(String sqlState, String sql) {
        execute(sql, statement -> assertThatThrownBy(() -> statement.execute(sql))
                .isInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).as(sql).isEqualTo(sqlState)));
    }

    /** Runs the check in a transaction that is always rolled back. */
    private void execute(String sql, SqlCheck check) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                check.run(statement);
            } finally {
                connection.rollback();
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(sql, ex);
        }
    }

    @FunctionalInterface
    private interface SqlCheck {
        void run(Statement statement) throws SQLException;
    }
}
