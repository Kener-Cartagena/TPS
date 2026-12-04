package io.github.kenercartagena.tps;

import static io.github.kenercartagena.tps.payments.PaymentsApi.APPROVES;
import static io.github.kenercartagena.tps.payments.PaymentsApi.DECLINES;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.TRANSFERS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.WITHDRAWALS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversal;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversalsOf;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.transfer;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.payments.PaymentsApi;
import io.github.kenercartagena.tps.payments.application.PaymentWorker;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import io.github.kenercartagena.tps.transactions.TransactionsApi.ProblemBody;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;
import tools.jackson.databind.json.JsonMapper;

/**
 * Model-based test of the whole money flow: a random sequence of deposits, withdrawals,
 * transfers, reversals and payments, sent through the real API against PostgreSQL,
 * checked step by step against a small model written independently of TPS (balances in
 * cents and the rules in plain Java).
 *
 * <p>After every step, the outcome (completed, or rejected with which code) must be the
 * one the model predicts. At the end, every balance, available balance and transaction
 * status must match the model, and the ledger must verify as consistent.
 *
 * <p>Each run draws a new seed and prints it when it fails. To replay a failure, run with
 * {@code -Dtps.test.seed=<seed>}.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RandomOperationsTests {

    private static final int STEPS = 80;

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

    /** Responses are read with the application's mapper, which ignores unknown members. */
    @Autowired
    private JsonMapper json;

    private TransactionsApi api;
    private PaymentsApi payments;
    private String operator;

    @BeforeAll
    void createUsers() {
        api = new TransactionsApi(client);
        payments = new PaymentsApi(client, jdbc, worker);
        operator = new TestUsers(client, securityProperties).tokenFor(Role.OPERATOR);
    }

    @RepeatedTest(3)
    void everyOutcomeAndEveryBalanceIsTheOneTheModelPredicts() {
        long seed = Long.getLong("tps.test.seed", new SecureRandom().nextLong());
        Random random = new Random(seed);
        Model model = new Model();
        for (String currency : List.of("HNL", "HNL", "HNL", "USD", "USD")) {
            model.open(api.newAccount(operator, currency));
        }

        for (int step = 1; step <= STEPS; step++) {
            String description = "seed %d, step %d".formatted(seed, step);
            Operation operation = model.next(random);
            Outcome expected = model.predict(operation);
            Outcome actual = send(operation);

            assertThat(actual.code()).as("%s: %s", description, operation).isEqualTo(expected.code());
            model.apply(operation, expected, actual.transactionId());
        }

        for (Account account : model.accounts.values()) {
            String balance = BigDecimal.valueOf(account.cents, 2).toPlainString();
            api.assertBalance(operator, account.ref, balance);
        }
        for (Recorded transaction : model.history) {
            assertThat(api.transaction(operator, transaction.id).status())
                    .as("seed %d: status of %s", seed, transaction).isEqualTo(transaction.status);
        }
        assertThat(verifier.verify().consistent()).as("seed %d: ledger verification", seed).isTrue();
        // A run where nothing was ever refused (or nothing completed) would prove little.
        assertThat(model.history).extracting(recorded -> recorded.status)
                .as("seed %d: outcomes", seed).contains(Outcome.COMPLETED, "REJECTED");
    }

    // ---- Sending an operation ------------------------------------------------------

    private Outcome send(Operation operation) {
        String amount = BigDecimal.valueOf(operation.cents(), 2).toPlainString();
        String currency = operation.currency();
        ResponseSpec response = switch (operation.kind()) {
            case DEPOSIT -> api.post(operator, DEPOSITS, newKey(), cash(operation.to(), amount, currency, null));
            case WITHDRAWAL -> api.post(operator, WITHDRAWALS, newKey(), cash(operation.from(), amount, currency, null));
            case TRANSFER -> api.post(operator, TRANSFERS, newKey(),
                    transfer(operation.from(), operation.to(), amount, currency, null));
            case REVERSAL -> api.post(operator, reversalsOf(operation.original()), newKey(), reversal("Random reversal"));
            case PAYMENT_APPROVED, PAYMENT_DECLINED -> payments.pay(operator, newKey(), PaymentsApi.payment(
                    operation.from(), amount, currency,
                    operation.kind() == Kind.PAYMENT_APPROVED ? APPROVES : DECLINES, null));
        };
        EntityExchangeResult<String> result = response.expectBody(String.class).returnResult();
        int status = result.getStatus().value();
        if (status == 201) {
            return new Outcome(Outcome.COMPLETED, json.readValue(result.getResponseBody(), IdOnly.class).id());
        }
        assertThat(status).as("status of %s: %s", operation, result.getResponseBody()).isEqualTo(422);
        ProblemBody problem = json.readValue(result.getResponseBody(), ProblemBody.class);
        return new Outcome(problem.code(), problem.transactionId());
    }

    /** Responses have more members; only the id is read. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record IdOnly(UUID id) {
    }

    // ---- The model -----------------------------------------------------------------

    enum Kind { DEPOSIT, WITHDRAWAL, TRANSFER, REVERSAL, PAYMENT_APPROVED, PAYMENT_DECLINED }

    /** One operation; accounts not involved are {@code null}, amounts in cents. */
    record Operation(Kind kind, @Nullable UUID from, @Nullable UUID to, long cents, String currency,
            @Nullable UUID original) {
    }

    /** {@code COMPLETED}, or the code of the rejection; the id of the recorded transaction. */
    record Outcome(String code, @Nullable UUID transactionId) {
        static final String COMPLETED = "COMPLETED";
    }

    private static final class Account {
        final AccountRef ref;
        long cents;

        Account(AccountRef ref) {
            this.ref = ref;
        }
    }

    /** A transaction TPS recorded, as the model sees it. */
    private static final class Recorded {
        final UUID id;
        final Kind kind;
        @Nullable final UUID from;
        @Nullable final UUID to;
        final long cents;
        String status;

        Recorded(UUID id, Kind kind, @Nullable UUID from, @Nullable UUID to, long cents, String status) {
            this.id = id;
            this.kind = kind;
            this.from = from;
            this.to = to;
            this.cents = cents;
            this.status = status;
        }

        @Override
        public String toString() {
            return "%s %s %s".formatted(kind, id, status);
        }
    }

    private static final class Model {

        final Map<UUID, Account> accounts = new HashMap<>();
        final List<UUID> accountIds = new ArrayList<>();
        final List<Recorded> history = new ArrayList<>();

        void open(AccountRef ref) {
            accounts.put(ref.id(), new Account(ref));
            accountIds.add(ref.id());
        }

        /** Mostly deposits early on, so there is money to move; amounts up to 600.00. */
        Operation next(Random random) {
            UUID account = accountIds.get(random.nextInt(accountIds.size()));
            String currency = accounts.get(account).ref.currency();
            long cents = 1 + random.nextInt(60_000);
            int dice = random.nextInt(100);
            if (dice < 30) {
                return new Operation(Kind.DEPOSIT, null, account, cents, currency, null);
            }
            if (dice < 45) {
                return new Operation(Kind.WITHDRAWAL, account, null, cents, currency, null);
            }
            if (dice < 65) {
                List<UUID> others = accountIds.stream()
                        .filter(id -> !id.equals(account) && accounts.get(id).ref.currency().equals(currency))
                        .toList();
                UUID other = others.get(random.nextInt(others.size()));
                return new Operation(Kind.TRANSFER, account, other, cents, currency, null);
            }
            if (dice < 85 && !history.isEmpty()) {
                Recorded original = history.get(random.nextInt(history.size()));
                return new Operation(Kind.REVERSAL, original.to, original.from, original.cents,
                        currency, original.id);
            }
            Kind kind = random.nextInt(10) < 7 ? Kind.PAYMENT_APPROVED : Kind.PAYMENT_DECLINED;
            return new Operation(kind, account, null, cents, currency, null);
        }

        /** The rules, written again: what TPS must answer. */
        Outcome predict(Operation operation) {
            if (operation.kind() == Kind.REVERSAL) {
                Recorded original = find(operation.original());
                if (original.kind == Kind.REVERSAL || original.kind == Kind.PAYMENT_APPROVED
                        || original.kind == Kind.PAYMENT_DECLINED) {
                    return rejected("TRANSACTION_NOT_REVERSIBLE");
                }
                if (original.status.equals("REVERSED")) {
                    return rejected("TRANSACTION_ALREADY_REVERSED");
                }
                if (!original.status.equals(Outcome.COMPLETED)) {
                    return rejected("TRANSACTION_NOT_REVERSIBLE");
                }
            }
            if (operation.from() != null && accounts.get(operation.from()).cents < operation.cents()) {
                return rejected("INSUFFICIENT_FUNDS");
            }
            if (operation.kind() == Kind.PAYMENT_DECLINED) {
                return rejected("PAYMENT_DECLINED");
            }
            return new Outcome(Outcome.COMPLETED, null);
        }

        void apply(Operation operation, Outcome outcome, @Nullable UUID transactionId) {
            assertThat(transactionId).as("id of the recorded transaction of %s", operation).isNotNull();
            boolean completed = outcome.code().equals(Outcome.COMPLETED);
            if (completed) {
                if (operation.from() != null) {
                    accounts.get(operation.from()).cents -= operation.cents();
                }
                if (operation.to() != null) {
                    accounts.get(operation.to()).cents += operation.cents();
                }
                if (operation.kind() == Kind.REVERSAL) {
                    find(operation.original()).status = "REVERSED";
                }
            }
            history.add(new Recorded(transactionId, operation.kind(), operation.from(), operation.to(), operation.cents(),
                    completed ? Outcome.COMPLETED : "REJECTED"));
        }

        private Recorded find(@Nullable UUID id) {
            return history.stream().filter(recorded -> recorded.id.equals(id)).findFirst().orElseThrow();
        }

        private static Outcome rejected(String code) {
            return new Outcome(code, null);
        }
    }
}
