package io.github.kenercartagena.tps.payments.web;

import io.github.kenercartagena.tps.identity.CurrentUser;
import io.github.kenercartagena.tps.identity.Permissions;
import io.github.kenercartagena.tps.payments.application.PaymentAttemptView;
import io.github.kenercartagena.tps.payments.application.PaymentQueries;
import io.github.kenercartagena.tps.payments.application.PaymentService;
import io.github.kenercartagena.tps.payments.application.PaymentView;
import io.github.kenercartagena.tps.shared.web.ApiPaths;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Payments to beneficiaries outside TPS, through a payment provider. */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/payments")
@Tag(name = "Payments")
class PaymentController {

    private static final String KEY_DESCRIPTION = """
            Unique per operation: generate one (a UUID is recommended) and send it again, \
            unchanged, when retrying. A retry returns the payment instead of paying twice.""";

    private static final String INVALID_KEY = "must be 1 to 64 letters, digits, '.', '_', ':' or '-'";

    private final PaymentService payments;
    private final PaymentQueries queries;

    PaymentController(PaymentService payments, PaymentQueries queries) {
        this.payments = payments;
        this.queries = queries;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.PAYMENT_EXECUTE + "')")
    @Operation(summary = "Pay a beneficiary outside TPS", description = """
            The source account must be ACTIVE, in the given currency, and have the \
            available funds; the amount is held while the provider processes it. \
            Responses: 201 with the payment when the provider paid; 202 when it is \
            pending (the amount stays on hold and TPS asks the provider again; follow the \
            Location); 422 Problem Details with the code and the transactionId when it is \
            rejected, by a rule (INSUFFICIENT_FUNDS, ACCOUNT_SUSPENDED, ACCOUNT_CLOSED, \
            CURRENCY_MISMATCH) or by the provider (PAYMENT_DECLINED, with its \
            providerCode); 502 PAYMENT_PROVIDER_FAILED when the provider will not process \
            it. A retry with the same Idempotency-Key gets the payment in its current state \
            plus `Idempotent-Replayed: true`, and never pays twice; the same key with a \
            different body is 422 IDEMPOTENCY_KEY_REUSED. Requires PAYMENT_EXECUTE.""")
    @ApiResponse(responseCode = "201", description = "The provider paid: the payment, COMPLETED.",
            useReturnTypeSchema = true)
    @ApiResponse(responseCode = "202", description = "Pending at the provider: the payment, PENDING, "
            + "with its amount on hold; Location points to it.", useReturnTypeSchema = true)
    public ResponseEntity<PaymentView> pay(@AuthenticationPrincipal Jwt token,
            @RequestHeader(IdempotencyKey.HEADER) @Parameter(description = KEY_DESCRIPTION)
            @Pattern(regexp = IdempotencyKey.FORMAT, message = INVALID_KEY)
            String idempotencyKey,
            @Valid @RequestBody PaymentRequest request, HttpServletResponse response) {
        return PaymentResponses.of(payments.pay(request.toOrder(), new IdempotencyKey(idempotencyKey),
                CurrentUser.id(token)), response);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.TRANSACTION_READ + "')")
    @Operation(summary = "List payments", description = """
            Newest first, whatever their outcome. Optional filters: accountId (the source \
            account), status (e.g. PENDING). Requires TRANSACTION_READ.""")
    public PagedModel<PaymentView> list(
            @RequestParam(required = false) @Nullable UUID accountId,
            @RequestParam(required = false) @Nullable TransactionStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(queries.list(accountId, status, page, size));
    }

    @GetMapping("/{paymentId}")
    @PreAuthorize("hasAuthority('" + Permissions.TRANSACTION_READ + "')")
    @Operation(summary = "Get a payment", description = """
            With what the provider answered: its reference, the number of attempts, and \
            when it is asked again while pending. Requires TRANSACTION_READ.""")
    public PaymentView get(@PathVariable UUID paymentId) {
        return queries.get(paymentId);
    }

    @GetMapping("/{paymentId}/attempts")
    @PreAuthorize("hasAuthority('" + Permissions.TRANSACTION_READ + "')")
    @Operation(summary = "List the calls made to the provider for a payment", description = """
            In order: when, how long, and what the provider answered (APPROVED, DECLINED, \
            PENDING, FAILED, or UNKNOWN when there was no usable answer). Requires \
            TRANSACTION_READ.""")
    public List<PaymentAttemptView> attempts(@PathVariable UUID paymentId) {
        return queries.attempts(paymentId);
    }
}
