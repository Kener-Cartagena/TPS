package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.transactions.Beneficiary;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A payment as it is sent to the provider.
 *
 * @param reference   TPS's id of the payment (its transaction id); the provider
 *                    deduplicates by it, so every retry sends the same one
 * @param amount      decimal string, e.g. {@code "1250.50"}
 * @param description the client's note, if any
 */
public record ProviderPaymentRequest(
        String reference,
        String amount,
        Currency currency,
        Beneficiary beneficiary,
        @Nullable String description) {

    public ProviderPaymentRequest {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(beneficiary, "beneficiary");
    }
}
