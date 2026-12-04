package io.github.kenercartagena.tps.identity;

/**
 * Permissions of the TPS authorization model: the public API of the identity module.
 *
 * <p>Each role is granted a fixed set of permissions (see {@code docs/security.md}), and
 * every protected operation checks a permission, never a role:
 *
 * <pre>{@code
 * @PreAuthorize("hasAuthority('" + Permissions.USER_MANAGE + "')")
 * }</pre>
 *
 * <p>Checking permissions keeps operations independent of how roles are defined: a
 * role can gain or lose a permission without touching the protected code.
 *
 * <p>A permission is added in the phase that introduces the operation it protects.
 * Values are part of the authorization contract: never rename them.
 */
public final class Permissions {

    /** View users and their roles. */
    public static final String USER_READ = "USER_READ";

    /** Create users and change their role or status. */
    public static final String USER_MANAGE = "USER_MANAGE";

    /** View account holders, accounts, balances, movements and status history. */
    public static final String ACCOUNT_READ = "ACCOUNT_READ";

    /** Register account holders, open accounts and change their status. */
    public static final String ACCOUNT_MANAGE = "ACCOUNT_MANAGE";

    /** View the general ledger: internal accounts, journal entries and its verification. */
    public static final String LEDGER_READ = "LEDGER_READ";

    /** View transactions and their status history. */
    public static final String TRANSACTION_READ = "TRANSACTION_READ";

    /** Deposit money into a customer account (cash at a branch). */
    public static final String DEPOSIT_EXECUTE = "DEPOSIT_EXECUTE";

    /** Withdraw money from a customer account (cash at a branch). */
    public static final String WITHDRAWAL_EXECUTE = "WITHDRAWAL_EXECUTE";

    /** Move money from one customer account to another. */
    public static final String TRANSFER_EXECUTE = "TRANSFER_EXECUTE";

    /** Reverse a completed deposit, withdrawal or transfer. */
    public static final String REVERSAL_EXECUTE = "REVERSAL_EXECUTE";

    /** Pay an external beneficiary from a customer account, through a payment provider. */
    public static final String PAYMENT_EXECUTE = "PAYMENT_EXECUTE";

    /** Reconcile payments with the provider's statements, and resolve what does not match. */
    public static final String RECONCILIATION_RUN = "RECONCILIATION_RUN";

    /** View reconciliations: their runs, statements, results and open discrepancies. */
    public static final String RECONCILIATION_READ = "RECONCILIATION_READ";

    /** View the audit trail: logins, access denied, changes to users and accounts. */
    public static final String AUDIT_READ = "AUDIT_READ";

    private Permissions() {
    }
}
