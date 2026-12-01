package io.github.kenercartagena.tps.transactions;

import io.github.kenercartagena.tps.shared.money.Money;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A payment to make: the amount leaves the source account, through a provider, to the
 * beneficiary.
 *
 * @param description optional note, shown on statements and sent to the provider
 */
public record PaymentOrder(
        UUID sourceAccountId,
        Money amount,
        Beneficiary beneficiary,
        @Nullable String description) {

    public PaymentOrder {
        Objects.requireNonNull(sourceAccountId, "sourceAccountId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(beneficiary, "beneficiary");
    }
}
