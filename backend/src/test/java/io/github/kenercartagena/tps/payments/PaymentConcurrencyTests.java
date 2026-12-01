package io.github.kenercartagena.tps.payments;

import static io.github.kenercartagena.tps.payments.PaymentsApi.APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.PENDING_THEN_APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.payment;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.WITHDRAWALS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.TestcontainersConfiguration;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.payments.PaymentsApi.PaymentBody;
import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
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
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Payments at the same time as other operations on the same money, and the same payment
 * applied by several workers at once, against a real PostgreSQL database. Each test
 * releases all threads at once to maximize contention, then checks:
 *
 * <ul>
 *   <li>held money is never spent twice: payments and withdrawals racing for the same
 *       funds never overdraw the account;</li>
 *   <li>a provider answer applied by several workers at once moves the money once;</li>
 *   <li>the whole ledger still verifies as consistent.</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentConcurrencyTests {

    /** Below the connection pool size (10): a payment's request and its provider call each use one. */
    private static final int THREADS = 4;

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

    @BeforeAll
    void createUsers() {
        api = new PaymentsApi(client, jdbc, worker);
        transactions = api.transactions();
        operator = new TestUsers(client, securityProperties).tokenFor(Role.OPERATOR);
    }

    @AfterEach
    void ledgerIsStillConsistent() {
        assertThat(verifier.verify().consistent()).as("ledger verification").isTrue();
    }

    /**
     * 100 in the account; half of the threads pay 60 (held, pending at the provider), half
     * withdraw 60. Only one of them can have the money.
     */
    @Test
    void heldMoneyIsNeverSpentTwice() throws Exception {
        AccountRef account = accountWith("100.00");

        List<Integer> statuses = race(i -> () -> i % 2 == 0
                ? api.pay(operator, newKey(), payment(account.id(), "60.00", PENDING_THEN_APPROVES))
                        .returnResult(String.class).getStatus().value()
                : transactions.post(operator, WITHDRAWALS, newKey(), cash(account.id(), "60.00", "HNL", null))
                        .returnResult(String.class).getStatus().value());

        assertThat(statuses).filteredOn(status -> status == 201 || status == 202).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 422).hasSize(THREADS - 1);
        String ledger = statuses.contains(201) ? "40.00" : "100.00";
        transactions.assertBalances(operator, account, ledger, "40.00");
    }

    /** Several workers race for the same due payment: one takes it, the answer is applied once. */
    @Test
    void aPaymentDueForSeveralWorkersAtOnceIsPaidOnce() throws Exception {
        AccountRef account = accountWith("100.00");
        UUID id = api.pay(operator, newKey(), payment(account.id(), "40.00", PENDING_THEN_APPROVES))
                .expectStatus().isAccepted()
                .expectBody(PaymentBody.class).returnResult().getResponseBody().id();
        api.makeDue(id);

        race(i -> worker::runOnce);

        PaymentBody payment = api.get(operator, id);
        assertThat(payment.status()).isEqualTo("COMPLETED");
        assertThat(payment.attempts()).as("the first call, then one worker").isEqualTo(2);
        assertThat(api.providerCalls(id)).isEqualTo(2);
        assertThat(api.journalEntriesOf(id)).isEqualTo(1);
        transactions.assertBalance(operator, account, "60.00");
    }

    /** Payments from the same account at once never overdraw it, and each completes or is refused. */
    @Test
    void racingPaymentsNeverOverdrawTheAccount() throws Exception {
        AccountRef account = accountWith("100.00");

        List<Integer> statuses = race(i -> () -> api.pay(operator, newKey(),
                        payment(account.id(), "30.00", APPROVES))
                .returnResult(String.class).getStatus().value());

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(3);
        assertThat(statuses).filteredOn(status -> status == 422).hasSize(THREADS - 3);
        transactions.assertBalance(operator, account, "10.00");
    }

    // ---- Helpers ---------------------------------------------------------------------------

    private AccountRef accountWith(String balance) {
        AccountRef account = transactions.newAccount(operator, "HNL");
        transactions.post(operator, DEPOSITS, newKey(), cash(account.id(), balance, "HNL", null))
                .expectStatus().isCreated();
        return account;
    }

    /** Runs the tasks in parallel, released at the same instant, and returns their results. */
    private <T> List<T> race(IntFunction<Callable<T>> task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Callable<T> callable = task.apply(i);
                futures.add(executor.submit(() -> {
                    start.await();
                    return callable.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }
}
