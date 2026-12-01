package io.github.kenercartagena.tps.transactions;

/**
 * Status of a transaction and the transitions between statuses:
 *
 * <pre>
 *   CREATED ──→ PROCESSING ──→ COMPLETED ──→ REVERSED
 *     │  │          │  └─────→ REJECTED
 *     │  │          └────────→ FAILED
 *     │  └─→ PENDING ──→ PROCESSING, REJECTED, FAILED
 *     └────→ REJECTED
 * </pre>
 *
 * <p>Which of them a transaction actually goes through depends on its type: deposits,
 * withdrawals, transfers and reversals are processed at once, so they are never
 * {@code PENDING} or {@code FAILED}; a payment waits for its provider
 * ({@code CREATED → PENDING → PROCESSING → COMPLETED}) and cannot be reversed; a
 * reversal cannot be reversed either.
 *
 * <p>{@code REJECTED} and {@code FAILED} both mean "no money moved", for different
 * reasons: a rejection is a business rule that refused the operation (insufficient funds,
 * a suspended account, a payment the provider declined); a failure is a technical
 * problem: the provider answered that it will not process the payment.
 *
 * <p>Part of the module's API: other modules read the status of the transactions they
 * started (e.g. payments).
 */
public enum TransactionStatus {

    /** Recorded and accepted for processing. */
    CREATED,
    /** Waiting for something outside TPS: a payment provider. Its amount is on hold. */
    PENDING,
    /** Being executed: accounts locked, rules being checked. */
    PROCESSING,
    /** Executed: the money moved and its journal entry is posted. */
    COMPLETED,
    /** Could not be processed for a technical reason; no money moved. */
    FAILED,
    /** Refused by a business rule; no money moved. */
    REJECTED,
    /** Undone by a reversal (a transaction of its own), which moved the money back. */
    REVERSED;

    /** Whether a transaction in this status may change to the target status. */
    public boolean canChangeTo(TransactionStatus target) {
        return switch (this) {
            case CREATED -> target == PENDING || target == PROCESSING || target == REJECTED;
            case PENDING -> target == PROCESSING || target == REJECTED || target == FAILED;
            case PROCESSING -> target == COMPLETED || target == REJECTED || target == FAILED;
            case COMPLETED -> target == REVERSED;
            case FAILED, REJECTED, REVERSED -> false;
        };
    }

    /** Whether the transaction has reached its outcome: it is no longer being processed. */
    public boolean isProcessed() {
        return this == COMPLETED || this == FAILED || this == REJECTED || this == REVERSED;
    }
}
