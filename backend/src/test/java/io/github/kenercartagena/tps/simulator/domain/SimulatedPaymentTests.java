package io.github.kenercartagena.tps.simulator.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.simulator.domain.SimulatedPayment.CallResult;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The scenarios of the simulated provider, call by call. */
class SimulatedPaymentTests {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    @ParameterizedTest
    @CsvSource({
            "HN00BANK00001234, APPROVE",
            "HN00BANK00009001, DECLINE",
            "HN00BANK00009002, PENDING_THEN_APPROVE",
            "HN00BANK00009003, SLOW_FIRST_ANSWER",
            "HN00BANK00009004, UNAVAILABLE_TWICE",
            "HN00BANK00009005, REFUSE_REQUEST",
            "HN00BANK00009006, ALWAYS_UNAVAILABLE",
            "HN00BANK00009007, APPROVED_ANSWER_LOST",
            "HN00BANK00009008, SETTLED_DIFFERENT_AMOUNT",
            "HN00BANK00009009, LISTED_TWICE",
            "HN00BANK00009010, RETURNED_LATER",
            "9001HN00BANK0000, APPROVE"})
    void theLastDigitsOfTheBeneficiaryAccountChooseTheScenario(String account, Scenario expected) {
        assertThat(Scenario.of(account)).isEqualTo(expected);
    }

    @Test
    void anApprovalIsFinalAndRepeatedOnEveryCall() {
        SimulatedPayment payment = payment("HN00BANK00001234");

        assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER);
        assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER);
        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.APPROVED);
        assertThat(payment.getCalls()).isEqualTo(2);
    }

    @Test
    void aDeclineSaysWhy() {
        SimulatedPayment payment = payment("HN00BANK00009001");

        payment.call(NOW);

        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.DECLINED);
        assertThat(payment.getReasonCode()).isEqualTo("BENEFICIARY_ACCOUNT_CLOSED");
    }

    @Test
    void aPendingPaymentIsApprovedWhenAskedAgain() {
        SimulatedPayment payment = payment("HN00BANK00009002");

        payment.call(NOW);
        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.PENDING);
        payment.call(NOW);
        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.APPROVED);
        payment.call(NOW);
        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.APPROVED);
    }

    @Test
    void theSlowScenarioIsProcessedAtOnceButAnsweredLateOnlyTheFirstTime() {
        SimulatedPayment payment = payment("HN00BANK00009003");

        assertThat(payment.call(NOW)).isEqualTo(CallResult.LATE_ANSWER);
        assertThat(payment.getStatus()).as("processed although the answer is late").isEqualTo(SimulatedStatus.APPROVED);
        assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER);
    }

    @Test
    void anUnavailableProviderProcessesNothingUntilItRecovers() {
        SimulatedPayment payment = payment("HN00BANK00009004");

        assertThat(payment.call(NOW)).isEqualTo(CallResult.UNAVAILABLE);
        assertThat(payment.call(NOW)).isEqualTo(CallResult.UNAVAILABLE);
        assertThat(payment.getStatus()).isNull();
        assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER);
        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.APPROVED);
    }

    @Test
    void aRefusedRequestIsRefusedForGood() {
        SimulatedPayment payment = payment("HN00BANK00009005");

        assertThat(payment.call(NOW)).isEqualTo(CallResult.REFUSED);
        assertThat(payment.call(NOW)).isEqualTo(CallResult.REFUSED);
        assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.FAILED);
        assertThat(payment.getReasonCode()).isEqualTo("UNSUPPORTED_BENEFICIARY_BANK");
    }

    @Test
    void aLostAnswerHidesAPaymentTheProviderMade() {
        SimulatedPayment payment = payment("HN00BANK00009007");

        assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER_LOST);
        assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER_LOST);
        assertThat(payment.getStatus()).as("processed although never answered").isEqualTo(SimulatedStatus.APPROVED);
    }

    // ---- The daily statement ---------------------------------------------------------------

    @Test
    void aProcessedPaymentAppearsOnceInTheStatementAsItWasProcessed() {
        SimulatedPayment payment = payment("HN00BANK00009001");
        payment.call(NOW);

        assertThat(payment.statementEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.paymentId()).isEqualTo(payment.getPaymentId());
            assertThat(entry.reference()).isEqualTo("ref-1");
            assertThat(entry.amount()).isEqualByComparingTo("10.00");
            assertThat(entry.currency()).isEqualTo("HNL");
            assertThat(entry.status()).isEqualTo("DECLINED");
            assertThat(entry.reasonCode()).isEqualTo("BENEFICIARY_ACCOUNT_CLOSED");
            assertThat(entry.receivedAt()).isEqualTo(NOW);
        });
    }

    @Test
    void aPaymentNeverProcessedIsNotInTheStatement() {
        SimulatedPayment payment = payment("HN00BANK00009006");
        payment.call(NOW);

        assertThat(payment.statementEntries()).isEmpty();
    }

    @Test
    void aPaymentWhoseAnswerWasLostIsInTheStatementAsApproved() {
        SimulatedPayment payment = payment("HN00BANK00009007");
        payment.call(NOW);

        assertThat(payment.statementEntries()).extracting(StatementEntry::status).containsExactly("APPROVED");
    }

    @Test
    void theStatementCanDisagreeWithWhatTheClientWasTold() {
        SimulatedPayment otherAmount = payment("HN00BANK00009008");
        SimulatedPayment twice = payment("HN00BANK00009009");
        SimulatedPayment returned = payment("HN00BANK00009010");
        for (SimulatedPayment payment : new SimulatedPayment[] {otherAmount, twice, returned}) {
            assertThat(payment.call(NOW)).isEqualTo(CallResult.ANSWER);
            assertThat(payment.getStatus()).isEqualTo(SimulatedStatus.APPROVED);
        }

        assertThat(otherAmount.statementEntries()).singleElement()
                .satisfies(entry -> assertThat(entry.amount()).isEqualByComparingTo("11.00"));
        assertThat(twice.statementEntries()).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.paymentId()).isEqualTo(twice.getPaymentId());
            assertThat(entry.status()).isEqualTo("APPROVED");
        });
        assertThat(returned.statementEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.status()).isEqualTo("RETURNED");
            assertThat(entry.reasonCode()).isEqualTo("FUNDS_RETURNED_BY_BENEFICIARY_BANK");
        });
    }

    @Test
    void theSameReferenceMustAskForTheSamePayment() {
        SimulatedPayment payment = payment("HN00BANK00001234");

        assertThat(payment.isSameRequest(new BigDecimal("10"), "HNL", "HN00BANK00001234")).isTrue();
        assertThat(payment.isSameRequest(new BigDecimal("10.01"), "HNL", "HN00BANK00001234")).isFalse();
        assertThat(payment.isSameRequest(new BigDecimal("10.00"), "USD", "HN00BANK00001234")).isFalse();
        assertThat(payment.isSameRequest(new BigDecimal("10.00"), "HNL", "HN00BANK00005678")).isFalse();
    }

    private static SimulatedPayment payment(String account) {
        return SimulatedPayment.receive("ref-1", new BigDecimal("10.00"), "HNL", "Water Company", account,
                null, NOW);
    }
}
