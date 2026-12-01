package io.github.kenercartagena.tps.payments.web;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.shared.money.Money;
import io.github.kenercartagena.tps.transactions.Beneficiary;
import io.github.kenercartagena.tps.transactions.PaymentOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Body of a payment.
 *
 * @param amount      positive decimal string with at most 2 decimal places
 * @param currency    must be the currency of the source account
 * @param description optional note, shown on statements and sent to the provider
 */
record PaymentRequest(
        @NotNull UUID sourceAccountId,
        @NotNull
        @Pattern(regexp = AMOUNT_FORMAT, message = "must be a decimal number with at most 2 decimal places, e.g. 1250.50")
        @DecimalMin(value = "0.01", message = "must be greater than 0")
        @Schema(example = "1250.50", type = "string")
        String amount,
        @NotNull Currency currency,
        @NotNull @Valid BeneficiaryRequest beneficiary,
        @Nullable
        @Size(max = 200)
        @Pattern(regexp = NOT_BLANK, message = "must not be blank")
        String description) {

    /** Same format as every other operation: up to 17 integer digits and 2 decimals. */
    static final String AMOUNT_FORMAT = "^[0-9]{1,17}(\\.[0-9]{1,2})?$";

    /** At least one character that is not a space. */
    static final String NOT_BLANK = "(?s).*\\S.*";

    /**
     * Who receives the payment.
     *
     * @param accountNumber the beneficiary's account at its own institution: 4 to 34
     *                      uppercase letters and digits (an IBAN fits)
     */
    record BeneficiaryRequest(
            @NotBlank @Size(max = Beneficiary.MAX_NAME_LENGTH) String name,
            @NotNull
            @Pattern(regexp = Beneficiary.ACCOUNT_NUMBER_FORMAT, message = "must be 4 to 34 uppercase letters and digits")
            @Schema(example = "HN00BANK0000001234")
            String accountNumber) {
    }

    PaymentOrder toOrder() {
        return new PaymentOrder(sourceAccountId, Money.of(amount, currency),
                new Beneficiary(beneficiary.name(), beneficiary.accountNumber()), description);
    }
}
