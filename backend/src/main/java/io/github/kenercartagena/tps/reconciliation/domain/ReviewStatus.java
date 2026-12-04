package io.github.kenercartagena.tps.reconciliation.domain;

/** Whether a result needs a person. */
public enum ReviewStatus {

    /** Nothing to do: it matches, was settled by the run, or nothing moved on either side. */
    NOT_REQUIRED,
    /** A discrepancy: a person must look into it and resolve it. */
    OPEN,
    /** A person resolved it. Final. */
    RESOLVED
}
