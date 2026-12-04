package io.github.kenercartagena.tps.simulator.domain;

import org.jspecify.annotations.Nullable;

/**
 * How the simulated provider behaves with a payment, chosen by the last four digits of the
 * beneficiary's account number: how it answers each call ({@code 9001}-{@code 9007}) and
 * how the payment appears in its daily statement ({@code 9008}-{@code 9010}). Any other
 * account number is approved at once.
 */
public enum Scenario {

    /** Any other account: approved at once. */
    APPROVE(null),
    /** {@code ...9001}: declined, the beneficiary account is closed. */
    DECLINE("9001"),
    /** {@code ...9002}: pending on the first call, approved when asked again. */
    PENDING_THEN_APPROVE("9002"),
    /**
     * {@code ...9003}: approved on the first call, but the answer arrives too late (after
     * the client's timeout); asked again, it answers at once that it is approved.
     */
    SLOW_FIRST_ANSWER("9003"),
    /** {@code ...9004}: unavailable ({@code 503}) on the first two calls, then approved. */
    UNAVAILABLE_TWICE("9004"),
    /** {@code ...9005}: the request itself is refused ({@code 422}): never processed. */
    REFUSE_REQUEST("9005"),
    /** {@code ...9006}: always unavailable ({@code 503}): the client never gets an answer. */
    ALWAYS_UNAVAILABLE("9006"),
    /**
     * {@code ...9007}: approved on the first call, but every answer is lost ({@code 504}):
     * the client never learns it was paid; only the statement tells.
     */
    APPROVED_ANSWER_LOST("9007"),
    /** {@code ...9008}: approved at once, but the statement reports 1.00 more than was sent. */
    SETTLED_DIFFERENT_AMOUNT("9008"),
    /** {@code ...9009}: approved at once, but the statement lists it twice. */
    LISTED_TWICE("9009"),
    /**
     * {@code ...9010}: approved at once, but the beneficiary's bank returned the money
     * afterwards: the statement shows it {@code RETURNED}.
     */
    RETURNED_LATER("9010");

    private final @Nullable String accountSuffix;

    Scenario(@Nullable String accountSuffix) {
        this.accountSuffix = accountSuffix;
    }

    /** The scenario of a beneficiary account number. */
    public static Scenario of(String beneficiaryAccount) {
        for (Scenario scenario : values()) {
            if (scenario.accountSuffix != null && beneficiaryAccount.endsWith(scenario.accountSuffix)) {
                return scenario;
            }
        }
        return APPROVE;
    }
}
