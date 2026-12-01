package io.github.kenercartagena.tps.accounts.domain;

/**
 * Status of a hold. A hold is placed {@code ACTIVE} and ends exactly once: {@code CAPTURED}
 * when the operation completed (the money left the account with its journal entry), or
 * {@code RELEASED} when it did not (the money is available again).
 */
public enum HoldStatus {

    /** The money is reserved: it is still in the ledger balance, but not available. */
    ACTIVE,
    /** The operation completed: the money left the account. */
    CAPTURED,
    /** The operation did not complete: the money is available again. */
    RELEASED
}
