package io.github.kenercartagena.tps.payments.web;

import static io.github.kenercartagena.tps.identity.security.AuthorizationMatrix.row;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import io.github.kenercartagena.tps.identity.security.AuthorizationMatrix;
import io.github.kenercartagena.tps.identity.security.WebSecurityTestConfiguration;
import io.github.kenercartagena.tps.payments.application.PaymentOutcome;
import io.github.kenercartagena.tps.payments.application.PaymentQueries;
import io.github.kenercartagena.tps.payments.application.PaymentService;
import io.github.kenercartagena.tps.payments.application.PaymentView;
import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.transactions.Beneficiary;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Who may call what on payments. Operators pay and read; auditors only read; administrators
 * have no access (segregation of duties). The services are mocked, so this checks
 * authorization only. Mirrors the table in {@code docs/security.md}.
 */
@WebMvcTest(controllers = PaymentController.class)
@Import(WebSecurityTestConfiguration.class)
class PaymentsAuthorizationMatrixTests {

    private static final UUID ID = UUID.fromString("0193a1b2-0000-7000-8000-0000000000f1");

    private static final String PAYMENT = """
            {"sourceAccountId": "%s", "amount": "10.00", "currency": "HNL",
             "beneficiary": {"name": "Water Company", "accountNumber": "HN00BANK00001234"}}""".formatted(ID);

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private PaymentService payments;

    @MockitoBean
    private PaymentQueries queries;

    @BeforeEach
    void stubServices() {
        Instant now = Instant.now();
        PaymentView payment = new PaymentView(ID, TransactionStatus.COMPLETED, "10.00", Currency.HNL, ID,
                new Beneficiary("Water Company", "HN00BANK00001234"), null, "SIMULATOR", "pay-1", null, 1, null,
                false, ID, null, null, ID, now, now, now);
        given(payments.pay(any(), any(), any())).willReturn(new PaymentOutcome(payment, false));
        given(queries.get(any())).willReturn(payment);
        given(queries.list(any(), any(), anyInt(), anyInt())).willReturn(new PageImpl<>(List.of(payment)));
        given(queries.attempts(any())).willReturn(List.of());
    }

    /** Columns: anonymous, SYSTEM_ADMIN, OPERATOR, AUDITOR. */
    static Stream<Arguments> matrix() {
        String payment = "/api/v1/payments/" + ID;
        return Stream.of(
                row(HttpMethod.POST, "/api/v1/payments", PAYMENT, 401, 403, 201, 403),
                row(HttpMethod.GET, "/api/v1/payments", null, 401, 403, 200, 200),
                row(HttpMethod.GET, payment, null, 401, 403, 200, 200),
                row(HttpMethod.GET, payment + "/attempts", null, 401, 403, 200, 200))
                .flatMap(rows -> rows);
    }

    @ParameterizedTest(name = "{0} {1} as {3} -> {4}")
    @MethodSource("matrix")
    void endpointEnforcesItsPermission(HttpMethod method, String path, @Nullable String body,
            String caller, int expectedStatus) {
        AuthorizationMatrix.assertCall(mvc, method, path, body,
                Map.of("Idempotency-Key", "matrix-test-key"), caller, expectedStatus);
    }
}
