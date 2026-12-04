package io.github.kenercartagena.tps.reconciliation.domain;

import io.github.kenercartagena.tps.shared.error.ErrorCode;

/** Error codes of the reconciliation module. Part of the API contract: never rename them. */
public enum ReconciliationErrorCode implements ErrorCode {

    /** 404: no reconciliation run with the given id. */
    RECONCILIATION_RUN_NOT_FOUND,
    /** 404: no reconciliation item with the given id. */
    RECONCILIATION_ITEM_NOT_FOUND,
    /** 409: the same day of the same provider is being reconciled right now. */
    RECONCILIATION_IN_PROGRESS,
    /** 422: a day that has not started yet cannot be reconciled. */
    RECONCILIATION_DATE_INVALID,
    /** 502: the provider's statement could not be read; the run failed. */
    PROVIDER_STATEMENT_UNAVAILABLE,
    /** 409: the item needs no review, or was already resolved. */
    RECONCILIATION_ITEM_NOT_OPEN,
    /** 409: a newer run of the same day replaced this item's run: resolve the item there. */
    RECONCILIATION_RUN_SUPERSEDED,
    /** 422: this resolution does not apply to this item (e.g. releasing a completed payment). */
    RESOLUTION_NOT_ALLOWED;

    @Override
    public String code() {
        return name();
    }
}
