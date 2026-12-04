package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.shared.audit.AuditAction;

/**
 * Events of the reconciliation module, kept in the audit trail. Part of what auditors
 * filter on: never rename them.
 */
public enum ReconciliationAuditAction implements AuditAction {

    RECONCILIATION_RUN_COMPLETED("RECONCILIATION_RUN"),
    RECONCILIATION_RUN_FAILED("RECONCILIATION_RUN"),
    /** A person resolved a discrepancy (and, for a release, failed the payment). */
    RECONCILIATION_ITEM_RESOLVED("RECONCILIATION_ITEM");

    private final String resourceType;

    ReconciliationAuditAction(String resourceType) {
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
