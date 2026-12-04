package io.github.kenercartagena.tps.reconciliation.domain;

/** Status of a reconciliation run. */
public enum RunStatus {

    /** Reading the statement and comparing it; one at a time per provider and day. */
    RUNNING,
    /** Every reference has its result. */
    COMPLETED,
    /** It could not finish (e.g. the statement could not be read); nothing was compared. */
    FAILED
}
