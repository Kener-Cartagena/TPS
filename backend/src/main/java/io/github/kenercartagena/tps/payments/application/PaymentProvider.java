package io.github.kenercartagena.tps.payments.application;

/**
 * A payment provider, as the payments module needs it (the port of a ports-and-adapters
 * design): the use cases depend on this interface, and an adapter implements it for a
 * concrete provider (today: {@code HttpPaymentProvider}, for the simulated provider).
 *
 * <p>Contract every adapter must keep:
 *
 * <ul>
 *   <li>The provider deduplicates by {@link ProviderPaymentRequest#reference}: sending the
 *       same payment again (a retry) never pays twice, and answers its current state.</li>
 *   <li>{@link #submit} never throws because of the provider: a timeout, a connection
 *       error or an unexpected answer is an {@code UNKNOWN} answer, so the payment is
 *       asked again later instead of being given up.</li>
 *   <li>It is never called inside a database transaction: a slow provider must not keep
 *       locks or a connection.</li>
 * </ul>
 */
public interface PaymentProvider {

    /** Name of the provider, stored with each payment. */
    String name();

    /** Sends the payment, or asks for its state if the provider already has it. */
    ProviderAnswer submit(ProviderPaymentRequest request);
}
