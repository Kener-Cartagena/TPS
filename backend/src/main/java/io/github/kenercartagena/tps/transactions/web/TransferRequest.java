package io.github.kenercartagena.tps.transactions.web;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.shared.money.Money;
import io.github.kenercartagena.tps.transactions.application.TransactionRequest;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Body of a transfer. Both accounts must be different: moving money from an account to
 * itself is a malformed request ({@code 400}), not an operation to record.
 *
 * @param amount   positive decimal string with at most 2 decimal places
 * @param currency must be the currency of both accounts
 */
@TransferRequest.DifferentAccounts
record TransferRequest(
        @NotNull UUID sourceAccountId,
        @NotNull UUID destinationAccountId,
        @NotNull
        @Pattern(regexp = CashOperationRequest.AMOUNT_FORMAT, message = "must be a decimal number with at most 2 decimal places, e.g. 1250.50")
        @DecimalMin(value = "0.01", message = "must be greater than 0")
        @Schema(example = "1250.50", type = "string")
        String amount,
        @NotNull Currency currency,
        @Nullable
        @Size(max = Transaction.MAX_DESCRIPTION_LENGTH)
        @Pattern(regexp = CashOperationRequest.NOT_BLANK, message = "must not be blank")
        String description) {

    TransactionRequest toTransfer() {
        return TransactionRequest.transfer(sourceAccountId, destinationAccountId,
                Money.of(amount, currency), description);
    }

    /** The destination is not the source; reported on {@code destinationAccountId}. */
    @Documented
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = DifferentAccountsValidator.class)
    @interface DifferentAccounts {

        String message() default "must be different from sourceAccountId";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** Checks {@link DifferentAccounts}; missing accounts are left to {@code @NotNull}. */
    static class DifferentAccountsValidator implements ConstraintValidator<DifferentAccounts, TransferRequest> {

        @Override
        public boolean isValid(TransferRequest request, ConstraintValidatorContext context) {
            if (request == null || request.sourceAccountId() == null
                    || !request.sourceAccountId().equals(request.destinationAccountId())) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                    .addPropertyNode("destinationAccountId")
                    .addConstraintViolation();
            return false;
        }
    }
}
