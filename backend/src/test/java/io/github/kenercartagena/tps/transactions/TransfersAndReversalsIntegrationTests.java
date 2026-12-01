package io.github.kenercartagena.tps.transactions;

import static io.github.kenercartagena.tps.transactions.TransactionsApi.DEPOSITS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.REPLAYED;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.TRANSACTIONS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.TRANSFERS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.WITHDRAWALS;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.cash;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.newKey;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversal;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.reversalsOf;
import static io.github.kenercartagena.tps.transactions.TransactionsApi.transfer;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.TestcontainersConfiguration;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.ledger.application.LedgerVerifier;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import io.github.kenercartagena.tps.transactions.TransactionsApi.ProblemBody;
import io.github.kenercartagena.tps.transactions.TransactionsApi.StatusChangeBody;
import io.github.kenercartagena.tps.transactions.TransactionsApi.TransactionBody;
import java.util.List;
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
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

/**
 * End-to-end transfers and reversals against a running server and a real PostgreSQL
 * database, with real tokens: money moves between accounts atomically, a completed
 * operation is reversed exactly once with a new journal entry, the original entry is kept,
 * and every refusal is recorded. After every test the whole ledger must still verify as
 * consistent.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TransfersAndReversalsIntegrationTests {

    private static final String REASON = "Registered twice by mistake";

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private LedgerVerifier verifier;

    private TransactionsApi api;
    private String operator;
    private String otherOperator;
    private String auditor;

    @BeforeAll
    void createUsers() {
        api = new TransactionsApi(client);
        TestUsers users = new TestUsers(client, securityProperties);
        operator = users.tokenFor(Role.OPERATOR);
        otherOperator = users.tokenFor(Role.OPERATOR);
        auditor = users.tokenFor(Role.AUDITOR);
    }

    @AfterEach
    void ledgerIsStillConsistent() {
        assertThat(verifier.verify().consistent()).as("ledger verification").isTrue();
    }

    // ---- Transfers -------------------------------------------------------------------

    @Test
    void aTransferMovesTheMoneyBetweenTheAccountsInOneJournalEntry() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("HNL", "0");

        TransactionBody transfer = api.post(operator, TRANSFERS, newKey(),
                        transfer(source.id(), destination.id(), "40.00", "HNL", "Rent"))
                .expectStatus().isCreated()
                .expectHeader().valueMatches("Location", ".*/api/v1/transactions/[0-9a-f-]{36}$")
                .expectBody(TransactionBody.class).returnResult().getResponseBody();

        assertThat(transfer.type()).isEqualTo("TRANSFER");
        assertThat(transfer.status()).isEqualTo("COMPLETED");
        assertThat(transfer.sourceAccountId()).isEqualTo(source.id());
        assertThat(transfer.destinationAccountId()).isEqualTo(destination.id());
        assertThat(transfer.reversedTransactionId()).isNull();
        api.assertBalance(operator, source, "60.00");
        api.assertBalance(operator, destination, "40.00");
        assertThat(api.lifecycleOf(auditor, transfer.id())).containsExactly("CREATED", "PROCESSING", "COMPLETED");
        // Customer to customer: two lines, no settlement account involved.
        api.get(auditor, "/api/v1/ledger/journal-entries/" + transfer.journalEntryId())
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.reference").isEqualTo(transfer.id().toString())
                .jsonPath("$.description").isEqualTo("Transfer: Rent")
                .jsonPath("$.lines.length()").isEqualTo(2);
    }

    @Test
    void aTransferAppearsInTheHistoryOfBothAccounts() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("HNL", "0");
        TransactionBody transfer = completedTransfer(source, destination, "25.00");

        for (AccountRef account : new AccountRef[] {source, destination}) {
            api.get(auditor, TRANSACTIONS + "?type=TRANSFER&accountId=" + account.id())
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.page.totalElements").isEqualTo(1)
                    .jsonPath("$.content[0].id").isEqualTo(transfer.id().toString());
        }
    }

    @Test
    void aTransferBeyondTheFundsIsRejectedAndNothingMoves() {
        AccountRef source = accountWith("HNL", "50.00");
        AccountRef destination = accountWith("HNL", "0");

        UUID rejected = rejectedTransfer(source, destination, "50.01", "INSUFFICIENT_FUNDS");

        assertThat(api.transaction(auditor, rejected).journalEntryId()).isNull();
        api.assertBalance(operator, source, "50.00");
        api.assertBalance(operator, destination, "0.00");
    }

    @Test
    void neitherSideOfATransferMayBeBlocked() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("HNL", "0");

        api.changeStatus(operator, destination, "SUSPENDED");
        rejectedTransfer(source, destination, "10.00", "ACCOUNT_SUSPENDED");
        api.changeStatus(operator, destination, "CLOSED");
        rejectedTransfer(source, destination, "10.00", "ACCOUNT_CLOSED");
        api.changeStatus(operator, source, "SUSPENDED");
        rejectedTransfer(source, accountWith("HNL", "0"), "10.00", "ACCOUNT_SUSPENDED");

        api.assertBalance(operator, source, "100.00");
    }

    @Test
    void bothAccountsMustBeInTheTransferCurrency() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("USD", "0");

        rejectedTransfer(source, destination, "10.00", "CURRENCY_MISMATCH");

        api.assertBalance(operator, source, "100.00");
    }

    @Test
    void aTransferToTheSameAccountIsAMalformedRequestAndNothingIsRecorded() {
        AccountRef account = accountWith("HNL", "100.00");

        api.post(operator, TRANSFERS, newKey(), transfer(account.id(), account.id(), "10.00", "HNL", null))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("destinationAccountId");
        api.get(auditor, TRANSACTIONS + "?type=TRANSFER&accountId=" + account.id())
                .expectStatus().isOk()
                .expectBody().jsonPath("$.page.totalElements").isEqualTo(0);
    }

    @Test
    void aTransferToAnUnknownAccountIsNotFoundAndNothingIsRecorded() {
        AccountRef source = accountWith("HNL", "100.00");

        api.post(operator, TRANSFERS, newKey(), transfer(source.id(), UUID.randomUUID(), "10.00", "HNL", null))
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_NOT_FOUND");
        api.assertBalance(operator, source, "100.00");
    }

    @Test
    void aRetriedTransferMovesTheMoneyOnce() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("HNL", "0");
        String key = newKey();
        Map<String, Object> body = transfer(source.id(), destination.id(), "30.00", "HNL", null);

        TransactionBody first = api.post(operator, TRANSFERS, key, body)
                .expectStatus().isCreated()
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
        TransactionBody retry = api.post(operator, TRANSFERS, key, body)
                .expectStatus().isCreated()
                .expectHeader().valueEquals(REPLAYED, "true")
                .expectBody(TransactionBody.class).returnResult().getResponseBody();

        assertThat(retry).isEqualTo(first);
        api.assertBalance(operator, source, "70.00");
        api.assertBalance(operator, destination, "30.00");
    }

    // ---- Reversals -------------------------------------------------------------------

    @Test
    void aReversedDepositTakesTheMoneyBackAndKeepsBothJournalEntries() {
        AccountRef account = accountWith("HNL", "0");
        TransactionBody deposit = completedCash(DEPOSITS, account, "100.00");

        TransactionBody reversal = api.post(otherOperator, reversalsOf(deposit.id()), newKey(), reversal(REASON))
                .expectStatus().isCreated()
                .expectHeader().valueMatches("Location", ".*/api/v1/transactions/[0-9a-f-]{36}$")
                .expectBody(TransactionBody.class).returnResult().getResponseBody();

        assertThat(reversal.type()).isEqualTo("REVERSAL");
        assertThat(reversal.status()).isEqualTo("COMPLETED");
        assertThat(reversal.amount()).isEqualTo("100.00");
        assertThat(reversal.reversedTransactionId()).isEqualTo(deposit.id());
        assertThat(reversal.sourceAccountId()).isEqualTo(account.id());
        assertThat(reversal.destinationAccountId()).isNull();
        assertThat(reversal.description()).isEqualTo(REASON);
        assertThat(reversal.journalEntryId()).isNotNull().isNotEqualTo(deposit.journalEntryId());
        api.assertBalance(operator, account, "0.00");

        TransactionBody original = api.transaction(auditor, deposit.id());
        assertThat(original.status()).isEqualTo("REVERSED");
        assertThat(original.journalEntryId()).isEqualTo(deposit.journalEntryId());
        assertThat(original.processedAt()).isEqualTo(deposit.processedAt());

        // Who reversed it, in the history of the original.
        StatusChangeBody[] history = api.get(auditor, TRANSACTIONS + "/" + deposit.id() + "/status-history")
                .expectStatus().isOk()
                .expectBody(StatusChangeBody[].class).returnResult().getResponseBody();
        assertThat(history).extracting(StatusChangeBody::toStatus)
                .containsExactly("CREATED", "PROCESSING", "COMPLETED", "REVERSED");
        assertThat(history[3].changedBy()).isEqualTo(reversal.createdBy());

        api.get(auditor, "/api/v1/ledger/journal-entries/" + reversal.journalEntryId())
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.reference").isEqualTo(reversal.id().toString())
                .jsonPath("$.description").isEqualTo("Reversal of " + deposit.id() + ": " + REASON);
        api.get(auditor, "/api/v1/ledger/journal-entries/" + deposit.journalEntryId())
                .expectStatus().isOk();
        api.get(auditor, reversalsOf(deposit.id()))
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].id").isEqualTo(reversal.id().toString());
    }

    @Test
    void aReversedWithdrawalGivesTheMoneyBack() {
        AccountRef account = accountWith("USD", "100.00");
        TransactionBody withdrawal = completedCash(WITHDRAWALS, account, "30.00");

        TransactionBody reversal = completedReversal(withdrawal);

        assertThat(reversal.sourceAccountId()).isNull();
        assertThat(reversal.destinationAccountId()).isEqualTo(account.id());
        assertThat(reversal.currency()).isEqualTo("USD");
        api.assertBalance(operator, account, "100.00");
    }

    @Test
    void aReversedTransferMovesTheMoneyBackBetweenTheSameAccounts() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("HNL", "0");
        TransactionBody transfer = completedTransfer(source, destination, "40.00");

        TransactionBody reversal = completedReversal(transfer);

        assertThat(reversal.sourceAccountId()).isEqualTo(destination.id());
        assertThat(reversal.destinationAccountId()).isEqualTo(source.id());
        api.assertBalance(operator, source, "100.00");
        api.assertBalance(operator, destination, "0.00");
    }

    @Test
    void aTransactionIsReversedOnlyOnceAndEveryAttemptIsRecorded() {
        AccountRef account = accountWith("HNL", "0");
        TransactionBody deposit = completedCash(DEPOSITS, account, "100.00");
        TransactionBody reversal = completedReversal(deposit);

        UUID second = rejectedReversal(otherOperator, deposit.id(), "TRANSACTION_ALREADY_REVERSED");

        api.assertBalance(operator, account, "0.00");
        api.get(auditor, reversalsOf(deposit.id()))
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(2)
                .jsonPath("$[0].id").isEqualTo(reversal.id().toString())
                .jsonPath("$[0].status").isEqualTo("COMPLETED")
                .jsonPath("$[1].id").isEqualTo(second.toString())
                .jsonPath("$[1].status").isEqualTo("REJECTED");
    }

    @Test
    void onlyACompletedDepositWithdrawalOrTransferCanBeReversed() {
        AccountRef account = accountWith("HNL", "0");
        UUID rejectedWithdrawal = api.post(operator, WITHDRAWALS, newKey(), cash(account.id(), "10.00", "HNL", null))
                .expectStatus().isEqualTo(422)
                .expectBody(ProblemBody.class).returnResult().getResponseBody()
                .assertRejectedWith("INSUFFICIENT_FUNDS");
        rejectedReversal(operator, rejectedWithdrawal, "TRANSACTION_NOT_REVERSIBLE");

        TransactionBody reversal = completedReversal(completedCash(DEPOSITS, account, "5.00"));
        rejectedReversal(operator, reversal.id(), "TRANSACTION_NOT_REVERSIBLE");
        assertThat(api.transaction(auditor, reversal.id()).status()).isEqualTo("COMPLETED");
    }

    /** The money of a deposit may be spent already: a reversal never overdraws. */
    @Test
    void aSpentDepositCanBeReversedOnlyOnceTheFundsAreBack() {
        AccountRef account = accountWith("HNL", "0");
        TransactionBody deposit = completedCash(DEPOSITS, account, "100.00");
        completedCash(WITHDRAWALS, account, "80.00");

        UUID refused = rejectedReversal(operator, deposit.id(), "INSUFFICIENT_FUNDS");
        api.assertBalance(operator, account, "20.00");
        assertThat(api.transaction(auditor, deposit.id()).status()).isEqualTo("COMPLETED");

        completedCash(DEPOSITS, account, "80.00");
        TransactionBody reversal = completedReversal(deposit);

        api.assertBalance(operator, account, "0.00");
        api.get(auditor, reversalsOf(deposit.id()))
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].id").isEqualTo(refused.toString())
                .jsonPath("$[1].id").isEqualTo(reversal.id().toString());
    }

    @Test
    void aReversalOnASuspendedAccountIsRejected() {
        AccountRef account = accountWith("HNL", "0");
        TransactionBody deposit = completedCash(DEPOSITS, account, "100.00");
        api.changeStatus(operator, account, "SUSPENDED");

        rejectedReversal(operator, deposit.id(), "ACCOUNT_SUSPENDED");

        api.changeStatus(operator, account, "ACTIVE");
        completedReversal(deposit);
        api.assertBalance(operator, account, "0.00");
    }

    @Test
    void anUnknownTransactionCannotBeReversedAndNothingIsRecorded() {
        UUID unknown = UUID.randomUUID();

        api.post(operator, reversalsOf(unknown), newKey(), reversal(REASON))
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("TRANSACTION_NOT_FOUND");
        api.get(auditor, reversalsOf(unknown))
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("TRANSACTION_NOT_FOUND");
    }

    @Test
    void aReversalMustGiveItsReason() {
        AccountRef account = accountWith("HNL", "0");
        TransactionBody deposit = completedCash(DEPOSITS, account, "10.00");

        for (Map<String, Object> body : List.<Map<String, Object>>of(reversal("   "), Map.of())) {
            api.post(operator, reversalsOf(deposit.id()), newKey(), body)
                    .expectStatus().isBadRequest()
                    .expectBody()
                    .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                    .jsonPath("$.errors[0].field").isEqualTo("reason");
        }
        assertThat(api.transaction(auditor, deposit.id()).status()).isEqualTo("COMPLETED");
    }

    @Test
    void aRetriedReversalMovesTheMoneyOnceAndItsKeyCannotBeReused() {
        AccountRef account = accountWith("HNL", "0");
        TransactionBody deposit = completedCash(DEPOSITS, account, "100.00");
        String key = newKey();

        TransactionBody first = api.post(operator, reversalsOf(deposit.id()), key, reversal(REASON))
                .expectStatus().isCreated()
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
        TransactionBody retry = api.post(operator, reversalsOf(deposit.id()), key, reversal(REASON))
                .expectStatus().isCreated()
                .expectHeader().valueEquals(REPLAYED, "true")
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
        api.post(operator, reversalsOf(deposit.id()), key, reversal("Another reason"))
                .expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");

        assertThat(retry).isEqualTo(first);
        api.assertBalance(operator, account, "0.00");
    }

    /** A retry answers with the transaction as it is now. */
    @Test
    void aRetryOfAReversedDepositShowsItReversedAndMovesNothing() {
        AccountRef account = accountWith("HNL", "0");
        String key = newKey();
        Map<String, Object> body = cash(account.id(), "100.00", "HNL", null);
        TransactionBody deposit = api.post(operator, DEPOSITS, key, body)
                .expectStatus().isCreated()
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
        completedReversal(deposit);

        api.post(operator, DEPOSITS, key, body)
                .expectStatus().isCreated()
                .expectHeader().valueEquals(REPLAYED, "true")
                .expectBody()
                .jsonPath("$.id").isEqualTo(deposit.id().toString())
                .jsonPath("$.status").isEqualTo("REVERSED");
        api.assertBalance(operator, account, "0.00");
    }

    @Test
    void theAuditorCannotTransferNorReverse() {
        AccountRef source = accountWith("HNL", "100.00");
        AccountRef destination = accountWith("HNL", "0");
        TransactionBody transfer = completedTransfer(source, destination, "10.00");

        api.post(auditor, TRANSFERS, newKey(), transfer(source.id(), destination.id(), "10.00", "HNL", null))
                .expectStatus().isForbidden();
        api.post(auditor, reversalsOf(transfer.id()), newKey(), reversal(REASON))
                .expectStatus().isForbidden();
        api.assertBalance(operator, destination, "10.00");
    }

    // ---- Helpers -------------------------------------------------------------------

    /** A new active account, with this balance deposited. */
    private AccountRef accountWith(String currency, String balance) {
        AccountRef account = api.newAccount(operator, currency);
        if (!balance.equals("0")) {
            completedCash(DEPOSITS, account, balance);
        }
        return account;
    }

    private TransactionBody completedCash(String path, AccountRef account, String amount) {
        return expectCompleted(api.post(operator, path, newKey(),
                cash(account.id(), amount, account.currency(), null)));
    }

    private TransactionBody completedTransfer(AccountRef source, AccountRef destination, String amount) {
        return expectCompleted(api.post(operator, TRANSFERS, newKey(),
                transfer(source.id(), destination.id(), amount, source.currency(), null)));
    }

    private UUID rejectedTransfer(AccountRef source, AccountRef destination, String amount, String code) {
        return expectRejected(api.post(operator, TRANSFERS, newKey(),
                transfer(source.id(), destination.id(), amount, source.currency(), null)), code);
    }

    private TransactionBody completedReversal(TransactionBody original) {
        return expectCompleted(api.post(operator, reversalsOf(original.id()), newKey(), reversal(REASON)));
    }

    private UUID rejectedReversal(String token, UUID originalId, String code) {
        UUID rejected = expectRejected(api.post(token, reversalsOf(originalId), newKey(), reversal(REASON)), code);
        assertThat(api.transaction(auditor, rejected).reversedTransactionId()).isEqualTo(originalId);
        return rejected;
    }

    private static TransactionBody expectCompleted(ResponseSpec response) {
        TransactionBody body = response.expectStatus().isCreated()
                .expectBody(TransactionBody.class).returnResult().getResponseBody();
        assertThat(body.status()).isEqualTo("COMPLETED");
        return body;
    }

    /** @return the id of the rejected transaction, from the error response */
    private static UUID expectRejected(ResponseSpec response, String code) {
        return response.expectStatus().isEqualTo(422)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemBody.class).returnResult().getResponseBody()
                .assertRejectedWith(code);
    }
}
