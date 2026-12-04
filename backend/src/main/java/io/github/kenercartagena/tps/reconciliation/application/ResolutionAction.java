package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.reconciliation.domain.Resolution;

/** What a person does with a discrepancy. */
public enum ResolutionAction {

    /** It was looked into and is handled outside TPS; no money moves. Any discrepancy. */
    ACKNOWLEDGE(Resolution.ACKNOWLEDGED),
    /**
     * The provider never processed the payment: fail it and release its money. Only for a
     * {@code MISSING_AT_PROVIDER} payment still pending whose retries ran out, found with
     * a complete statement.
     */
    RELEASE_PAYMENT(Resolution.PAYMENT_RELEASED);

    private final Resolution resolution;

    ResolutionAction(Resolution resolution) {
        this.resolution = resolution;
    }

    /** How the item is recorded once resolved this way. */
    public Resolution resolution() {
        return resolution;
    }
}
