package io.github.kenercartagena.tps.reconciliation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.kenercartagena.tps.payments.ReconcilablePayment;
import io.github.kenercartagena.tps.payments.StatementOutcome;
import io.github.kenercartagena.tps.reconciliation.application.ProviderStatement.Line;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationMatcher.Match;
import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The matching rules, reference by reference, without a database or a provider. */
class ReconciliationMatcherTests {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    // ---- Both sides agree ----------------------------------------------------------------

    @ParameterizedTest(name = "{0} at the provider matches {1} in TPS")
    @CsvSource({"APPROVED, COMPLETED", "DECLINED, REJECTED", "FAILED, FAILED"})
    void theSameFinalStatusOnBothSidesMatches(String providerStatus, TransactionStatus tpsStatus) {
        ReconcilablePayment payment = payment(tpsStatus, "40.00");

        Match match = only(List.of(line(payment, "40.00", providerStatus)), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.MATCHED);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.NOT_REQUIRED);
        assertThat(match.settle()).isNull();
        assertThat(match.result().paymentId()).isEqualTo(payment.id());
        assertThat(match.result().tpsStatus()).isEqualTo(tpsStatus.name());
        assertThat(match.result().providerStatus()).isEqualTo(providerStatus);
        assertThat(match.result().statementLines()).isEqualTo(1);
    }

    @Test
    void amountsAreComparedByValueNotByScale() {
        ReconcilablePayment payment = payment(TransactionStatus.COMPLETED, "40.00");

        Match match = only(List.of(line(payment, "40.0", "APPROVED")), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.MATCHED);
    }

    @Test
    void pendingOnBothSidesNeedsNoReview() {
        ReconcilablePayment payment = payment(TransactionStatus.PENDING, "40.00");

        Match match = only(List.of(line(payment, "40.00", "PENDING")), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.PENDING_AT_PROVIDER);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.NOT_REQUIRED);
        assertThat(match.settle()).isNull();
    }

    // ---- The statement settles what TPS never learned --------------------------------------

    @ParameterizedTest(name = "{0} at the provider settles a pending payment as {1}")
    @CsvSource({"APPROVED, APPROVED", "DECLINED, DECLINED", "FAILED, FAILED"})
    void aFinalStatusSettlesAPendingPayment(String providerStatus, StatementOutcome settle) {
        ReconcilablePayment payment = payment(TransactionStatus.PENDING, "40.00");

        Match match = only(List.of(line(payment, "40.00", providerStatus)), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.SETTLED_FROM_STATEMENT);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.NOT_REQUIRED);
        assertThat(match.settle()).isEqualTo(settle);
    }

    @Test
    void aPaymentSettledByTheRunKeepsItsNewStatus() {
        ReconcilablePayment pending = payment(TransactionStatus.PENDING, "40.00");
        Match match = only(List.of(line(pending, "40.00", "APPROVED")), pending);

        Match settled = ReconciliationMatcher.settled(match, withStatus(pending, TransactionStatus.COMPLETED));

        assertThat(settled.result().outcome()).isEqualTo(ItemOutcome.SETTLED_FROM_STATEMENT);
        assertThat(settled.result().tpsStatus()).isEqualTo("COMPLETED");
        assertThat(settled.settle()).isNull();
    }

    @Test
    void aPaymentThatCouldNotBeSettledIsADiscrepancy() {
        ReconcilablePayment pending = payment(TransactionStatus.PENDING, "40.00");
        Match match = only(List.of(line(pending, "40.00", "APPROVED")), pending);

        Match unsettled = ReconciliationMatcher.unsettled(match);

        assertThat(unsettled.result().outcome()).isEqualTo(ItemOutcome.STATUS_MISMATCH);
        assertThat(unsettled.result().review()).isEqualTo(ReviewStatus.OPEN);
        assertThat(unsettled.result().paymentId()).isEqualTo(pending.id());
        assertThat(unsettled.result().tpsStatus()).isEqualTo("PENDING");
        assertThat(unsettled.settle()).isNull();
    }

    // ---- Discrepancies --------------------------------------------------------------------

    @ParameterizedTest(name = "TPS {0}, provider {1}: status mismatch")
    @CsvSource({
            "COMPLETED, DECLINED", "COMPLETED, FAILED", "COMPLETED, PENDING", "COMPLETED, RETURNED",
            "REJECTED, APPROVED", "FAILED, APPROVED", "PENDING, RETURNED", "COMPLETED, SOMETHING_NEW"})
    void contradictingStatusesAreADiscrepancy(TransactionStatus tpsStatus, String providerStatus) {
        ReconcilablePayment payment = payment(tpsStatus, "40.00");

        Match match = only(List.of(line(payment, "40.00", providerStatus)), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.STATUS_MISMATCH);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.OPEN);
        assertThat(match.settle()).as("never settled from a contradiction").isNull();
    }

    @Test
    void anotherAmountIsADiscrepancyEvenIfTheStatusesAgree() {
        ReconcilablePayment payment = payment(TransactionStatus.COMPLETED, "40.00");

        Match match = only(List.of(line(payment, "41.00", "APPROVED")), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.AMOUNT_MISMATCH);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.OPEN);
        assertThat(match.result().tpsAmount()).isEqualByComparingTo("40.00");
        assertThat(match.result().providerAmount()).isEqualByComparingTo("41.00");
        assertThat(match.result().detail()).isEqualTo("TPS sent 40.00 HNL; the statement shows 41.00 HNL.");
    }

    @Test
    void anotherCurrencyIsADiscrepancy() {
        ReconcilablePayment payment = payment(TransactionStatus.COMPLETED, "40.00");
        Line usd = new Line("p-1", payment.id().toString(), new BigDecimal("40.00"), "USD", "APPROVED", null, NOW);

        Match match = only(List.of(usd), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.AMOUNT_MISMATCH);
    }

    @Test
    void anAmountMismatchIsNeverSettled() {
        ReconcilablePayment payment = payment(TransactionStatus.PENDING, "40.00");

        Match match = only(List.of(line(payment, "41.00", "APPROVED")), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.AMOUNT_MISMATCH);
        assertThat(match.settle()).isNull();
    }

    @Test
    void aReferenceListedTwiceIsADuplicateAndNeverSettled() {
        ReconcilablePayment payment = payment(TransactionStatus.PENDING, "40.00");
        Line line = line(payment, "40.00", "APPROVED");

        Match match = only(List.of(line, line), payment);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.DUPLICATE_AT_PROVIDER);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.OPEN);
        assertThat(match.result().statementLines()).isEqualTo(2);
        assertThat(match.settle()).isNull();
    }

    @ParameterizedTest(name = "reference \"{0}\"")
    @CsvSource({"0193a1b2-0000-7000-8000-000000000099", "an-order-of-another-system"})
    void aReferenceTpsDoesNotKnowIsMissingInTps(String reference) {
        Line line = new Line("p-1", reference, new BigDecimal("40.00"), "HNL", "APPROVED", null, NOW);

        List<Match> matches = ReconciliationMatcher.match(List.of(line), Map.of(), List.of());

        assertThat(matches).singleElement().satisfies(match -> {
            assertThat(match.result().outcome()).isEqualTo(ItemOutcome.MISSING_IN_TPS);
            assertThat(match.result().review()).isEqualTo(ReviewStatus.OPEN);
            assertThat(match.result().paymentId()).isNull();
            assertThat(match.result().reference()).isEqualTo(reference);
        });
    }

    // ---- Payments the statement does not list ---------------------------------------------

    @Test
    void aCompletedPaymentMissingAtTheProviderIsADiscrepancy() {
        Match match = missing(payment(TransactionStatus.COMPLETED, "40.00"));

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.MISSING_AT_PROVIDER);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.OPEN);
        assertThat(match.result().statementLines()).isZero();
        assertThat(match.result().providerStatus()).isNull();
    }

    @Test
    void aPendingPaymentWhoseRetriesRanOutMissingAtTheProviderIsADiscrepancy() {
        ReconcilablePayment exhausted = new ReconcilablePayment(UUID.randomUUID(), "SIMULATOR",
                TransactionStatus.PENDING, new BigDecimal("40.00"), Currency.HNL, null, null, 8, true, NOW);

        Match match = missing(exhausted);

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.MISSING_AT_PROVIDER);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.OPEN);
    }

    @ParameterizedTest(name = "{0} in TPS and not in the statement: no review")
    @CsvSource({"PENDING", "REJECTED", "FAILED"})
    void aPaymentStillBeingSentOrThatMovedNothingNeedsNoReview(TransactionStatus status) {
        Match match = missing(payment(status, "40.00"));

        assertThat(match.result().outcome()).isEqualTo(ItemOutcome.MISSING_AT_PROVIDER);
        assertThat(match.result().review()).isEqualTo(ReviewStatus.NOT_REQUIRED);
    }

    // ---- A whole statement -------------------------------------------------------------------

    @Test
    void everyReferenceGetsOneResultInTheOrderOfTheStatementThenTheMissingOnes() {
        ReconcilablePayment matched = payment(TransactionStatus.COMPLETED, "10.00");
        ReconcilablePayment settled = payment(TransactionStatus.PENDING, "20.00");
        ReconcilablePayment duplicated = payment(TransactionStatus.COMPLETED, "30.00");
        ReconcilablePayment missing = payment(TransactionStatus.COMPLETED, "40.00");
        ReconcilablePayment fromAnotherDay = payment(TransactionStatus.COMPLETED, "50.00");
        List<Line> lines = List.of(
                line(duplicated, "30.00", "APPROVED"),
                line(matched, "10.00", "APPROVED"),
                line(fromAnotherDay, "50.00", "APPROVED"),
                line(settled, "20.00", "APPROVED"),
                line(duplicated, "30.00", "APPROVED"),
                new Line("p-x", "not-tps", new BigDecimal("1.00"), "HNL", "APPROVED", null, NOW));
        List<ReconcilablePayment> sentThatDay = List.of(matched, settled, duplicated, missing);

        List<Match> matches = ReconciliationMatcher.match(lines,
                byId(matched, settled, duplicated, missing, fromAnotherDay), sentThatDay);

        assertThat(matches).extracting(match -> match.result().reference(), match -> match.result().outcome())
                .containsExactly(
                        tuple(duplicated.id().toString(),
                                ItemOutcome.DUPLICATE_AT_PROVIDER),
                        tuple(matched.id().toString(), ItemOutcome.MATCHED),
                        tuple(fromAnotherDay.id().toString(), ItemOutcome.MATCHED),
                        tuple(settled.id().toString(),
                                ItemOutcome.SETTLED_FROM_STATEMENT),
                        tuple("not-tps", ItemOutcome.MISSING_IN_TPS),
                        tuple(missing.id().toString(),
                                ItemOutcome.MISSING_AT_PROVIDER));
    }

    // ---- Helpers --------------------------------------------------------------------------------

    private static Match only(List<Line> lines, ReconcilablePayment payment) {
        List<Match> matches = ReconciliationMatcher.match(lines, byId(payment), List.of(payment));
        assertThat(matches).hasSize(1);
        return matches.getFirst();
    }

    private static Match missing(ReconcilablePayment payment) {
        List<Match> matches = ReconciliationMatcher.match(List.of(), byId(payment), List.of(payment));
        assertThat(matches).hasSize(1);
        return matches.getFirst();
    }

    private static Map<UUID, ReconcilablePayment> byId(ReconcilablePayment... payments) {
        return List.of(payments).stream().collect(Collectors.toMap(ReconcilablePayment::id, Function.identity()));
    }

    private static ReconcilablePayment payment(TransactionStatus status, String amount) {
        return new ReconcilablePayment(UUID.randomUUID(), "SIMULATOR", status, new BigDecimal(amount), Currency.HNL,
                null, null, 1, false, NOW);
    }

    private static ReconcilablePayment withStatus(ReconcilablePayment payment, TransactionStatus status) {
        return new ReconcilablePayment(payment.id(), payment.provider(), status, payment.amount(), payment.currency(),
                null, payment.providerReference(), payment.attempts(), payment.retriesExhausted(), payment.createdAt());
    }

    private static Line line(ReconcilablePayment payment, String amount, String status) {
        return line(payment.id().toString(), amount, status, null);
    }

    private static Line line(String reference, String amount, String status, @Nullable String reasonCode) {
        return new Line("p-" + reference.substring(0, 8), reference, new BigDecimal(amount), "HNL", status,
                reasonCode, NOW);
    }
}
