package io.github.kenercartagena.tps.payments.domain;

import io.github.kenercartagena.tps.shared.error.ErrorCode;

/**
 * Error codes of the payments module. Part of the API contract: never rename them. A
 * payment refused before reaching the provider is rejected with the code of the rule
 * instead (e.g. {@code INSUFFICIENT_FUNDS}, {@code ACCOUNT_SUSPENDED}).
 */
public enum PaymentsErrorCode implements ErrorCode {

    /** 404: no payment with the given id. */
    PAYMENT_NOT_FOUND,
    /** 422: the provider declined the payment; the reason is in {@code providerCode}. */
    PAYMENT_DECLINED,
    /** 502: the provider will not process the payment, for a technical reason. */
    PAYMENT_PROVIDER_FAILED,
    /**
     * Why a payment failed when reconciliation confirmed that the provider never received
     * it: its money was released (never returned by the API as an error).
     */
    PAYMENT_NOT_PROCESSED,
    /**
     * 422: the money of the payment cannot be released: it is not pending, or the provider
     * is still being asked about it.
     */
    PAYMENT_NOT_RELEASABLE;

    @Override
    public String code() {
        return name();
    }
}
