package io.github.kenercartagena.tps.reconciliation.domain;

/** How a person resolved a discrepancy. */
public enum Resolution {

    /**
     * Looked into and handled outside TPS (e.g. a claim to the provider); no money moves
     * in TPS. Any discrepancy can be acknowledged.
     */
    ACKNOWLEDGED,
    /**
     * The provider never processed the payment: it failed and its money was released.
     * Only for a {@code MISSING_AT_PROVIDER} payment still pending whose retries ran out,
     * found by a run whose statement was complete.
     */
    PAYMENT_RELEASED
}
