package io.github.kenercartagena.tps.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.shared.money.Money;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The Transaction aggregate: what it accepts at creation and how its status moves. */
class TransactionTests {

    private static final UUID ACCOUNT = UUID.randomUUID();
    private static final UUID OTHER_ACCOUNT = UUID.randomUUID();
    private static final UUID ORIGINAL = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-11-25T15:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(1);

    @Test
    void aNewTransactionIsCreatedWithWhatWasRequested() {
        Transaction deposit = deposit("1250.50");

        assertThat(deposit.getStatus()).isEqualTo(TransactionStatus.CREATED);
        assertThat(deposit.getAmount()).isEqualTo(Money.of("1250.50", Currency.HNL));
        assertThat(deposit.getDestinationAccountId()).isEqualTo(ACCOUNT);
        assertThat(deposit.getSourceAccountId()).isNull();
        assertThat(deposit.getReversedTransactionId()).isNull();
        assertThat(deposit.getCreatedBy()).isEqualTo(ACTOR);
        assertThat(deposit.getProcessedAt()).isNull();
    }

    @Test
    void theAmountMustBePositive() {
        assertThatThrownBy(() -> deposit("0.00")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> deposit("-5.00")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eachTypeUsesItsOwnAccounts() {
        assertThatThrownBy(() -> create(TransactionType.DEPOSIT, ACCOUNT, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(TransactionType.WITHDRAWAL, null, ACCOUNT, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(TransactionType.TRANSFER, ACCOUNT, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(TransactionType.TRANSFER, ACCOUNT, ACCOUNT, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTransferMovesMoneyBetweenTwoDifferentAccounts() {
        Transaction transfer = create(TransactionType.TRANSFER, ACCOUNT, OTHER_ACCOUNT, null, "Rent");

        assertThat(transfer.getSourceAccountId()).isEqualTo(ACCOUNT);
        assertThat(transfer.getDestinationAccountId()).isEqualTo(OTHER_ACCOUNT);
    }

    @Test
    void everyReversalAndOnlyAReversalPointsToItsOriginalAndGivesItsReason() {
        Transaction reversal = create(TransactionType.REVERSAL, ACCOUNT, null, ORIGINAL, "Duplicated");
        assertThat(reversal.getReversedTransactionId()).isEqualTo(ORIGINAL);
        assertThat(reversal.getDescription()).isEqualTo("Duplicated");

        assertThatThrownBy(() -> create(TransactionType.REVERSAL, ACCOUNT, null, null, "Duplicated"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(TransactionType.REVERSAL, ACCOUNT, null, ORIGINAL, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> create(TransactionType.DEPOSIT, null, ACCOUNT, ORIGINAL, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void completingRecordsTheJournalEntryAndEachStep() {
        Transaction deposit = saved(deposit("10.00"));
        UUID entry = UUID.randomUUID();

        TransactionStatusChange started = deposit.start(ACTOR, NOW);
        TransactionStatusChange completed = deposit.complete(entry, ACTOR, LATER);

        assertThat(started.getFromStatus()).isEqualTo(TransactionStatus.CREATED);
        assertThat(started.getToStatus()).isEqualTo(TransactionStatus.PROCESSING);
        assertThat(completed.getFromStatus()).isEqualTo(TransactionStatus.PROCESSING);
        assertThat(completed.getToStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(completed.getChangedBy()).isEqualTo(ACTOR);
        assertThat(deposit.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(deposit.getJournalEntryId()).isEqualTo(entry);
        assertThat(deposit.getProcessedAt()).isEqualTo(LATER);
        assertThat(deposit.getRejectionCode()).isNull();
    }

    @Test
    void rejectingRecordsTheRuleAndMovesNoMoney() {
        Transaction withdrawal = saved(withdrawal("10.00"));
        withdrawal.start(ACTOR, NOW);

        TransactionStatusChange rejected = withdrawal.reject("INSUFFICIENT_FUNDS",
                "The account does not have enough funds.", ACTOR, LATER);

        assertThat(rejected.getToStatus()).isEqualTo(TransactionStatus.REJECTED);
        assertThat(rejected.getReason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(withdrawal.getRejectionCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(withdrawal.getRejectionDetail()).isEqualTo("The account does not have enough funds.");
        assertThat(withdrawal.getJournalEntryId()).isNull();
        assertThat(withdrawal.getProcessedAt()).isEqualTo(LATER);
    }

    @Test
    void aCompletedTransactionCanBeMarkedReversedAndKeepsItsJournalEntry() {
        Transaction deposit = saved(deposit("10.00"));
        UUID entry = UUID.randomUUID();
        deposit.start(ACTOR, NOW);
        deposit.complete(entry, ACTOR, NOW);

        TransactionStatusChange reversed = deposit.markReversed(ACTOR, LATER);

        assertThat(reversed.getFromStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(reversed.getToStatus()).isEqualTo(TransactionStatus.REVERSED);
        assertThat(deposit.getStatus()).isEqualTo(TransactionStatus.REVERSED);
        assertThat(deposit.getJournalEntryId()).isEqualTo(entry);
        assertThat(deposit.getProcessedAt()).isEqualTo(NOW);
        assertThat(deposit.getUpdatedAt()).isEqualTo(LATER);
        assertThatThrownBy(() -> deposit.markReversed(ACTOR, LATER))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void onlyACompletedTransactionCanBeMarkedReversed() {
        Transaction rejected = saved(withdrawal("10.00"));
        rejected.start(ACTOR, NOW);
        rejected.reject("INSUFFICIENT_FUNDS", "No funds.", ACTOR, NOW);

        assertThatThrownBy(() -> rejected.markReversed(ACTOR, LATER))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aReversalCannotBeReversed() {
        Transaction reversal = saved(create(TransactionType.REVERSAL, ACCOUNT, null, ORIGINAL, "Error"));
        reversal.start(ACTOR, NOW);
        reversal.complete(UUID.randomUUID(), ACTOR, NOW);

        assertThatThrownBy(() -> reversal.markReversed(ACTOR, LATER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("REVERSAL cannot change from COMPLETED to REVERSED");
    }

    @Test
    void anOutcomeIsFinal() {
        Transaction deposit = saved(deposit("10.00"));
        deposit.start(ACTOR, NOW);
        deposit.reject("ACCOUNT_SUSPENDED", "Suspended.", ACTOR, NOW);

        assertThatThrownBy(() -> deposit.complete(UUID.randomUUID(), ACTOR, LATER))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> deposit.reject("X", "Again.", ACTOR, LATER))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTransactionCannotCompleteWithoutBeingProcessed() {
        Transaction deposit = saved(deposit("10.00"));

        assertThatThrownBy(() -> deposit.complete(UUID.randomUUID(), ACTOR, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CREATED to COMPLETED");
    }

    @Test
    void aPaymentWaitsForItsProviderThenCompletes() {
        Transaction payment = saved(payment("10.00"));
        UUID entry = UUID.randomUUID();

        TransactionStatusChange pending = payment.awaitSettlement(ACTOR, NOW);
        TransactionStatusChange started = payment.start(null, LATER);
        payment.complete(entry, null, LATER);

        assertThat(pending.getFromStatus()).isEqualTo(TransactionStatus.CREATED);
        assertThat(pending.getToStatus()).isEqualTo(TransactionStatus.PENDING);
        assertThat(started.getFromStatus()).isEqualTo(TransactionStatus.PENDING);
        assertThat(started.getChangedBy()).as("applied by TPS itself, in the background").isNull();
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(payment.getJournalEntryId()).isEqualTo(entry);
    }

    @Test
    void aPendingPaymentCanBeDeclinedOrFailAndMovesNoMoney() {
        Transaction declined = saved(payment("10.00"));
        declined.awaitSettlement(ACTOR, NOW);
        Transaction failed = saved(payment("10.00"));
        failed.awaitSettlement(ACTOR, NOW);

        declined.reject("PAYMENT_DECLINED", "The provider declined the payment.", null, LATER);
        TransactionStatusChange failure = failed.fail("PAYMENT_PROVIDER_FAILED", "Not supported.", null, LATER);

        assertThat(declined.getStatus()).isEqualTo(TransactionStatus.REJECTED);
        assertThat(failed.getStatus()).isEqualTo(TransactionStatus.FAILED);
        assertThat(failure.getReason()).isEqualTo("PAYMENT_PROVIDER_FAILED");
        assertThat(failed.getRejectionCode()).isEqualTo("PAYMENT_PROVIDER_FAILED");
        assertThat(failed.getRejectionDetail()).isEqualTo("Not supported.");
        assertThat(failed.getProcessedAt()).isEqualTo(LATER);
        assertThat(failed.getJournalEntryId()).isNull();
    }

    @Test
    void onlyAPaymentWaitsOrFailsAndAPaymentIsNeverReversed() {
        Transaction withdrawal = saved(withdrawal("10.00"));
        Transaction payment = saved(payment("10.00"));
        payment.awaitSettlement(ACTOR, NOW);
        payment.start(null, NOW);
        payment.complete(UUID.randomUUID(), null, NOW);

        assertThatThrownBy(() -> withdrawal.awaitSettlement(ACTOR, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WITHDRAWAL cannot change from CREATED to PENDING");
        assertThatThrownBy(() -> payment.markReversed(ACTOR, LATER))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aLongRejectionDetailIsShortenedToFitItsColumn() {
        Transaction deposit = saved(deposit("10.00"));
        deposit.start(ACTOR, NOW);

        deposit.reject("SOME_RULE", "x".repeat(400), ACTOR, NOW);

        assertThat(deposit.getRejectionDetail()).hasSize(Transaction.MAX_REJECTION_DETAIL_LENGTH);
    }

    /** Exactly at the limit is accepted, one more character is not (it fits its column). */
    @Test
    void aDescriptionHasAtMost200Characters() {
        String longest = "d".repeat(Transaction.MAX_DESCRIPTION_LENGTH);

        assertThat(create(TransactionType.DEPOSIT, null, ACCOUNT, null, longest).getDescription())
                .isEqualTo(longest);
        assertThatThrownBy(() -> create(TransactionType.DEPOSIT, null, ACCOUNT, null, longest + "d"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRejectionCodeHasAtMost50Characters() {
        String longest = "C".repeat(Transaction.MAX_REJECTION_CODE_LENGTH);
        Transaction accepted = saved(deposit("10.00"));
        accepted.start(ACTOR, NOW);
        Transaction refused = saved(deposit("10.00"));
        refused.start(ACTOR, NOW);

        accepted.reject(longest, "Refused", ACTOR, NOW);

        assertThat(accepted.getRejectionCode()).isEqualTo(longest);
        assertThatThrownBy(() -> refused.reject(longest + "C", "Refused", ACTOR, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- Helpers -------------------------------------------------------------------

    private static Transaction deposit(String amount) {
        return Transaction.create(TransactionType.DEPOSIT, hnl(amount), null, ACCOUNT, null, null,
                key(), fingerprint(), ACTOR, NOW);
    }

    private static Transaction withdrawal(String amount) {
        return Transaction.create(TransactionType.WITHDRAWAL, hnl(amount), ACCOUNT, null, null, null,
                key(), fingerprint(), ACTOR, NOW);
    }

    private static Transaction payment(String amount) {
        return Transaction.create(TransactionType.PAYMENT, hnl(amount), ACCOUNT, null, null, null,
                key(), fingerprint(), ACTOR, NOW);
    }

    private static Transaction create(TransactionType type, @Nullable UUID source,
            @Nullable UUID destination, @Nullable UUID reversed, @Nullable String description) {
        return Transaction.create(type, hnl("1.00"), source, destination, reversed, description, key(),
                fingerprint(), ACTOR, NOW);
    }

    /** The id JPA assigns on save, which every history record needs. */
    private static Transaction saved(Transaction transaction) {
        ReflectionTestUtils.setField(transaction, "id", UUID.randomUUID());
        return transaction;
    }

    private static Money hnl(String amount) {
        return Money.of(amount, Currency.HNL);
    }

    private static IdempotencyKey key() {
        return new IdempotencyKey(UUID.randomUUID().toString());
    }

    private static RequestFingerprint fingerprint() {
        return RequestFingerprint.of("test");
    }
}
