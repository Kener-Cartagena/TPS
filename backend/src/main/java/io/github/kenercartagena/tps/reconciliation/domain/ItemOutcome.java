package io.github.kenercartagena.tps.reconciliation.domain;

/**
 * The result of comparing one payment reference: what TPS has against what the provider's
 * statement says. Part of the API contract: never rename them.
 */
public enum ItemOutcome {

    /** Both agree: same amount and currency, and the same final (or pending) status. */
    MATCHED,
    /**
     * TPS had it {@code PENDING} (no final answer to its calls) and the statement shows
     * its final status: the run applied it, as if the provider had answered.
     */
    SETTLED_FROM_STATEMENT,
    /** Pending on both sides: the provider has not decided yet. */
    PENDING_AT_PROVIDER,
    /** TPS sent it, but the statement does not list it. */
    MISSING_AT_PROVIDER,
    /** The statement lists a reference TPS never sent: a payment made outside TPS. */
    MISSING_IN_TPS,
    /** The statement shows another amount or currency than TPS sent. */
    AMOUNT_MISMATCH,
    /**
     * The statement shows a final status that contradicts TPS's (e.g. paid by the provider
     * but rejected in TPS, or {@code RETURNED} after TPS completed it).
     */
    STATUS_MISMATCH,
    /** The statement lists the reference more than once. */
    DUPLICATE_AT_PROVIDER
}
