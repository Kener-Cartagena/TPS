package io.github.kenercartagena.tps.audit.web;

import static io.github.kenercartagena.tps.identity.security.AuthorizationMatrix.row;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;

import io.github.kenercartagena.tps.audit.application.AuditQueries;
import io.github.kenercartagena.tps.identity.security.AuthorizationMatrix;
import io.github.kenercartagena.tps.identity.security.WebSecurityTestConfiguration;
import java.util.List;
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
 * Who may read the audit trail: auditors only. It records what administrators and
 * operators do, so neither of them reads it. Mirrors the table in {@code docs/security.md}.
 */
@WebMvcTest(controllers = AuditEventController.class)
@Import(WebSecurityTestConfiguration.class)
class AuditAuthorizationMatrixTests {

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private AuditQueries queries;

    @BeforeEach
    void stubQueries() {
        given(queries.list(any(), anyInt(), anyInt())).willReturn(new PageImpl<>(List.of()));
    }

    /** Columns: anonymous, SYSTEM_ADMIN, OPERATOR, AUDITOR. */
    static Stream<Arguments> matrix() {
        return Stream.of(
                row(HttpMethod.GET, "/api/v1/audit-events", null, 401, 403, 403, 200),
                row(HttpMethod.GET, "/api/v1/audit-events?action=LOGIN_FAILED", null, 401, 403, 403, 200))
                .flatMap(rows -> rows);
    }

    @ParameterizedTest(name = "{0} {1} as {3} -> {4}")
    @MethodSource("matrix")
    void endpointEnforcesItsPermission(HttpMethod method, String path, @Nullable String body,
            String caller, int expectedStatus) {
        AuthorizationMatrix.assertCall(mvc, method, path, body, caller, expectedStatus);
    }
}
