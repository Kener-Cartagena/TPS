package io.github.kenercartagena.tps.accounts.application;

import io.github.kenercartagena.tps.shared.audit.AuditAction;

/**
 * Administrative events of the accounts module, kept in the audit trail. Part of what
 * auditors filter on: never rename them.
 */
public enum AccountsAuditAction implements AuditAction {

    ACCOUNT_HOLDER_REGISTERED("ACCOUNT_HOLDER"),
    ACCOUNT_OPENED("ACCOUNT"),
    /** Also kept, with its reason, in the account's own status history. */
    ACCOUNT_STATUS_CHANGED("ACCOUNT");

    private final String resourceType;

    AccountsAuditAction(String resourceType) {
        this.resourceType = resourceType;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public String resourceType() {
        return resourceType;
    }
}
