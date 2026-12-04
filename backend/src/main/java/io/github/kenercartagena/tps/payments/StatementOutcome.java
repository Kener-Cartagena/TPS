package io.github.kenercartagena.tps.payments;

/** A final status of a payment in the provider's statement, which settles it. */
public enum StatementOutcome {

    /** The provider paid it. */
    APPROVED,
    /** The provider refused it, for a business reason. */
    DECLINED,
    /** The provider will not process it, for a technical reason. */
    FAILED
}
