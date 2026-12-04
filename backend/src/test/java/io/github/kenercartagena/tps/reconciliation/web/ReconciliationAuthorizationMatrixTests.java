package io.github.kenercartagena.tps.reconciliation.web;

import static io.github.kenercartagena.tps.identity.security.AuthorizationMatrix.row;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import io.github.kenercartagena.tps.identity.security.AuthorizationMatrix;
import io.github.kenercartagena.tps.identity.security.WebSecurityTestConfiguration;
import io.github.kenercartagena.tps.reconciliation.application.ItemView;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationQueries;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationService;
import io.github.kenercartagena.tps.reconciliation.application.RunView;
import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.reconciliation.domain.RunStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
 * Who may call what on reconciliation. Operators reconcile and resolve discrepancies;
 * auditors only read; administrators have no access (segregation of duties). The services
 * are mocked, so this checks authorization only. Mirrors the table in
 * {@code docs/security.md}.
 */
@WebMvcTest(controllers = ReconciliationController.class)
@Import(WebSecurityTestConfiguration.class)
class ReconciliationAuthorizationMatrixTests {

    private static final UUID ID = UUID.fromString("0193a1b2-0000-7000-8000-0000000000c1");
    private static final LocalDate DAY = LocalDate.parse("2026-11-30");

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private ReconciliationService reconciliation;

    @MockitoBean
    private ReconciliationQueries queries;

    @BeforeEach
    void stubServices() {
        Instant now = Instant.now();
        RunView run = new RunView(ID, "SIMULATOR", DAY, RunStatus.COMPLETED, true, 1, 1, 1, 0, 0, 0, null, null, ID,
                now, now);
        ItemView item = new ItemView(ID, ID, DAY, ID.toString(), ID, ItemOutcome.AMOUNT_MISMATCH, ReviewStatus.OPEN,
                "COMPLETED", "40.00", "HNL", "p-1", "APPROVED", "41.00", "HNL", 1, "Different amounts.", null, null,
                null, null, null, now);
        given(reconciliation.run(any(), any())).willReturn(run);
        given(reconciliation.resolve(any(), any(), any(), any())).willReturn(item);
        given(queries.runs(any(), any(), anyInt(), anyInt())).willReturn(new PageImpl<>(List.of(run)));
        given(queries.run(any())).willReturn(run);
        given(queries.items(any(), any(), any(), anyInt(), anyInt())).willReturn(new PageImpl<>(List.of(item)));
        given(queries.item(any())).willReturn(item);
        given(queries.statement(any(), anyInt(), anyInt())).willReturn(new PageImpl<>(List.of()));
        given(queries.discrepancies(any(), anyInt(), anyInt())).willReturn(new PageImpl<>(List.of(item)));
    }

    /** Columns: anonymous, SYSTEM_ADMIN, OPERATOR, AUDITOR. */
    static Stream<Arguments> matrix() {
        String base = "/api/v1/reconciliation";
        String run = base + "/runs/" + ID;
        return Stream.of(
                row(HttpMethod.POST, base + "/runs", "{\"date\": \"2026-11-30\"}", 401, 403, 201, 403),
                row(HttpMethod.GET, base + "/runs", null, 401, 403, 200, 200),
                row(HttpMethod.GET, run, null, 401, 403, 200, 200),
                row(HttpMethod.GET, run + "/items", null, 401, 403, 200, 200),
                row(HttpMethod.GET, run + "/statement", null, 401, 403, 200, 200),
                row(HttpMethod.GET, base + "/discrepancies", null, 401, 403, 200, 200),
                row(HttpMethod.GET, base + "/items/" + ID, null, 401, 403, 200, 200),
                row(HttpMethod.POST, base + "/items/" + ID + "/resolution",
                        "{\"action\": \"ACKNOWLEDGE\", \"note\": \"Claim opened with the provider.\"}",
                        401, 403, 200, 403))
                .flatMap(rows -> rows);
    }

    @ParameterizedTest(name = "{0} {1} as {3} -> {4}")
    @MethodSource("matrix")
    void endpointEnforcesItsPermission(HttpMethod method, String path, @Nullable String body,
            String caller, int expectedStatus) {
        AuthorizationMatrix.assertCall(mvc, method, path, body, caller, expectedStatus);
    }
}
