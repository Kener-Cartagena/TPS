package io.github.kenercartagena.tps.reconciliation.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.reconciliation.application.ProviderStatement;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationErrorCode;
import io.github.kenercartagena.tps.reconciliation.provider.HttpProviderStatements.LineBody;
import io.github.kenercartagena.tps.reconciliation.provider.HttpProviderStatements.StatementBody;
import io.github.kenercartagena.tps.shared.error.ExternalServiceException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Nothing of a statement is trusted before all of it is checked. */
class StatementValidationTests {

    private static final LocalDate DAY = LocalDate.parse("2026-11-30");
    private static final Instant RECEIVED = Instant.parse("2026-11-30T10:00:00Z");
    private static final LineBody LINE = new LineBody("0193d5f2-0000-7000-8000-000000000001",
            "0193d5f2-0000-7000-8000-0000000000aa", new BigDecimal("40.00"), "HNL", "APPROVED", null, RECEIVED);

    @Test
    void aValidStatementIsReadAsItCame() {
        ProviderStatement statement = HttpProviderStatements.validated(statement(DAY, true, List.of(LINE)), DAY);

        assertThat(statement.date()).isEqualTo(DAY);
        assertThat(statement.complete()).isTrue();
        assertThat(statement.lines()).singleElement().satisfies(line -> {
            assertThat(line.providerPaymentId()).isEqualTo(LINE.paymentId());
            assertThat(line.reference()).isEqualTo(LINE.reference());
            assertThat(line.amount()).isEqualByComparingTo("40.00");
            assertThat(line.status()).isEqualTo("APPROVED");
            assertThat(line.receivedAt()).isEqualTo(RECEIVED);
        });
    }

    @Test
    void anEmptyStatementIsValid() {
        assertThat(HttpProviderStatements.validated(statement(DAY, false, List.of()), DAY).lines()).isEmpty();
    }

    @Test
    void theStatementOfAnotherDayIsRefused() {
        assertUnavailable(statement(DAY.minusDays(1), true, List.of(LINE)), "the one of 2026-11-29");
    }

    @Test
    void anAnswerThatIsNotAStatementIsRefused() {
        assertUnavailable(null, "not a statement");
        assertUnavailable(new StatementBody("SIMULATOR", DAY, null, RECEIVED, List.of()), "not a statement");
        assertUnavailable(new StatementBody("SIMULATOR", DAY, true, RECEIVED, null), "not a statement");
    }

    static Stream<Arguments> invalidLines() {
        return Stream.<Arguments>of(
                invalid("paymentId", line -> new LineBody(null, line.reference(), line.amount(), line.currency(),
                        line.status(), null, line.receivedAt())),
                invalid("reference", line -> new LineBody(line.paymentId(), " ", line.amount(), line.currency(),
                        line.status(), null, line.receivedAt())),
                invalid("reference", line -> new LineBody(line.paymentId(), "r".repeat(65), line.amount(),
                        line.currency(), line.status(), null, line.receivedAt())),
                invalid("amount", line -> new LineBody(line.paymentId(), line.reference(), null, line.currency(),
                        line.status(), null, line.receivedAt())),
                invalid("amount", line -> new LineBody(line.paymentId(), line.reference(), new BigDecimal("0.00"),
                        line.currency(), line.status(), null, line.receivedAt())),
                invalid("amount", line -> new LineBody(line.paymentId(), line.reference(), new BigDecimal("40.001"),
                        line.currency(), line.status(), null, line.receivedAt())),
                invalid("currency", line -> new LineBody(line.paymentId(), line.reference(), line.amount(), "hnl",
                        line.status(), null, line.receivedAt())),
                invalid("status", line -> new LineBody(line.paymentId(), line.reference(), line.amount(),
                        line.currency(), null, null, line.receivedAt())),
                invalid("reasonCode", line -> new LineBody(line.paymentId(), line.reference(), line.amount(),
                        line.currency(), line.status(), "R".repeat(51), line.receivedAt())),
                invalid("receivedAt", line -> new LineBody(line.paymentId(), line.reference(), line.amount(),
                        line.currency(), line.status(), null, null)));
    }

    @ParameterizedTest(name = "invalid {0}")
    @MethodSource("invalidLines")
    void oneInvalidLineMakesTheWholeStatementUnreadable(String field, LineBody invalid) {
        assertUnavailable(statement(DAY, true, List.of(LINE, invalid)), "Line 2");
        assertUnavailable(statement(DAY, true, List.of(LINE, invalid)), field);
    }

    private static Arguments invalid(String field, UnaryOperator<LineBody> change) {
        return Arguments.of(field, change.apply(LINE));
    }

    private static void assertUnavailable(@Nullable StatementBody body, String messagePart) {
        assertThatThrownBy(() -> HttpProviderStatements.validated(body, DAY))
                .isInstanceOfSatisfying(ExternalServiceException.class, ex -> assertThat(ex.getErrorCode())
                        .isEqualTo(ReconciliationErrorCode.PROVIDER_STATEMENT_UNAVAILABLE))
                .hasMessageContaining(messagePart);
    }

    private static StatementBody statement(LocalDate date, boolean complete, List<LineBody> lines) {
        return new StatementBody("SIMULATOR", date, complete, RECEIVED, lines);
    }
}
