package io.github.kenercartagena.tps.reconciliation.application;

import java.time.LocalDate;

/**
 * Where the provider's daily statements come from (the port of a ports-and-adapters
 * design): reconciliation depends on this interface, and an adapter implements it for a
 * concrete provider (today: {@code HttpProviderStatements}, for the simulated provider's
 * statement API). Another adapter could read files the provider drops (SFTP, CSV) without
 * changing the reconciliation.
 *
 * <p>It is never called inside a database transaction: a slow provider must not keep
 * locks or a connection.
 */
public interface ProviderStatements {

    /**
     * The statement of a day (UTC).
     *
     * @throws io.github.kenercartagena.tps.shared.error.ExternalServiceException
     *         {@code PROVIDER_STATEMENT_UNAVAILABLE} if it cannot be read: no answer, an
     *         error, or an answer that is not a valid statement of that day
     */
    ProviderStatement fetch(LocalDate date);
}
