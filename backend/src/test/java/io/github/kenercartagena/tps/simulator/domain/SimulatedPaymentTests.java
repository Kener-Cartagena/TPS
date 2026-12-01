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
