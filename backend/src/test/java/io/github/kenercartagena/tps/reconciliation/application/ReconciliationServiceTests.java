package io.github.kenercartagena.tps.reconciliation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.kenercartagena.tps.payments.PaymentReconciliation;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationErrorCode;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItemRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRunRepository;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.error.ExternalServiceException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/**
 * How a run ends when something goes wrong before anything is compared. The happy paths
 * run end to end in {@code ReconciliationIntegrationTests}.
 */
class ReconciliationServiceTests {

    private static final LocalDate TODAY = LocalDate.parse("2026-11-30");
    private static final UUID RUN = UUID.fromString("0193a1b2-0000-7000-8000-0000000000e1");
    private static final UUID OPERATOR = UUID.fromString("0193a1b2-0000-7000-8000-0000000000e2");

    private final ReconciliationRuns runs = mock(ReconciliationRuns.class);
    private final ProviderStatements statements = mock(ProviderStatements.class);
    private final PaymentReconciliation payments = mock(PaymentReconciliation.class);
    private ReconciliationService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-30T15:00:00Z"), ZoneOffset.UTC);
        service = new ReconciliationService(runs, mock(ReconciliationRunRepository.class),
                mock(ReconciliationItemRepository.class), statements, payments,
                mock(ApplicationEventPublisher.class), clock);
        given(payments.provider()).willReturn("SIMULATOR");
        given(runs.start("SIMULATOR", TODAY, OPERATOR)).willReturn(RUN);
    }

    @Test
    void aStatementThatCannotBeReadFailsTheRunAndSaysWhichRun() {
        ExternalServiceException unavailable = new ExternalServiceException(
                ReconciliationErrorCode.PROVIDER_STATEMENT_UNAVAILABLE, "The provider answered HTTP 503.");
        given(statements.fetch(TODAY)).willThrow(unavailable);

        assertThatThrownBy(() -> service.run(TODAY, OPERATOR))
                .isSameAs(unavailable)
                .satisfies(ex -> assertThat(((ExternalServiceException) ex).getProperties())
                        .containsEntry("runId", RUN));

        verify(runs).fail(RUN, "The provider answered HTTP 503.", OPERATOR);
        verify(runs, never()).complete(any(), any(), anyInt(), anyList(), any());
        verify(payments, never()).sentBetween(any(), any());
    }

    @Test
    void anUnexpectedErrorFailsTheRunInsteadOfLeavingItRunning() {
        given(statements.fetch(TODAY)).willReturn(new ProviderStatement(TODAY, false, List.of()));
        given(payments.sentBetween(any(), any())).willThrow(new IllegalStateException("database down"));

        assertThatThrownBy(() -> service.run(TODAY, OPERATOR)).isInstanceOf(IllegalStateException.class);

        verify(runs).fail(eq(RUN), eq("Unexpected error: IllegalStateException"), eq(OPERATOR));
    }

    @Test
    void aDayToComeCannotBeReconciled() {
        assertThatThrownBy(() -> service.run(TODAY.plusDays(1), OPERATOR))
                .isInstanceOfSatisfying(BusinessRuleViolationException.class, ex -> assertThat(ex.getErrorCode())
                        .isEqualTo(ReconciliationErrorCode.RECONCILIATION_DATE_INVALID));

        verifyNoInteractions(statements);
        verify(runs, never()).start(any(), any(), any());
    }
}
