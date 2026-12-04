package io.github.kenercartagena.tps.shared.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import io.github.kenercartagena.tps.shared.error.AuthenticationFailedException;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.error.ConflictException;
import io.github.kenercartagena.tps.shared.error.ErrorCode;
import io.github.kenercartagena.tps.shared.error.ExternalServiceException;
import io.github.kenercartagena.tps.shared.error.ResourceNotFoundException;
import io.github.kenercartagena.tps.shared.error.TooManyRequestsException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Verifies that every kind of failure produces a consistent RFC 9457 Problem Details
 * response. Uses a controller that exists only in this test, so no fake endpoint is
 * shipped with the application.
 *
 * <p>This slice runs with Spring Boot's default security (the TPS security configuration
 * is not part of a {@code @WebMvcTest}), so requests run as a mock user and state-changing
 * requests carry a CSRF token. Security itself is tested in the identity module.
 */
@WebMvcTest(controllers = GlobalExceptionHandlerTests.ErrorTestController.class)
@Import(GlobalExceptionHandlerTests.ErrorTestController.class)
@WithMockUser
class GlobalExceptionHandlerTests {

    private static final String BASE = "/test/errors";

    @Autowired
    private MockMvcTester mvc;

    @Test
    void invalidRequestBodyReturnsFieldViolations() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": " ", "amount": -5}
                        """)
                .exchange();

        assertProblem(result, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("Request validation failed.");
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactlyInAnyOrder("name", "amount");
    }

    @Test
    void validationErrorsNeverEchoTheRejectedValue() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "ok", "amount": -98765}
                        """)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyText().doesNotContain("98765");
    }

    @Test
    void invalidRequestParameterReturnsFieldViolations() {
        MvcTestResult result = mvc.get().uri(BASE + "/parameter?size=0").exchange();

        assertProblem(result, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("size");
    }

    @Test
    void malformedJsonReturnsMalformedRequest() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{ not json")
                .exchange();

        assertProblem(result, HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST");
    }

    /** Bodies are strict: a typo must not silently lose a value. */
    @Test
    void unknownFieldInTheBodyIsAValidationErrorNamingTheField() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "ok", "amount": 5, "ammount": 6}
                        """)
                .exchange();

        assertProblem(result, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("ammount");
        assertThat(result).bodyJson().extractingPath("$.errors[0].message").isEqualTo("is not a known field");
        assertThat(result).bodyText().doesNotContain("SampleRequest").doesNotContain("tools.jackson");
    }

    @Test
    void unknownFieldInsideANestedObjectIsNamedWithItsPath() {
        MvcTestResult result = mvc.post().uri(BASE + "/nested").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sample": {"name": "ok", "amount": 5, "colour": "red"}}
                        """)
                .exchange();

        assertProblem(result, HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("sample.colour");
    }

    @Test
    void bodyOverTheLimitIsRefusedWith413BeforeItIsRead() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"" + "x".repeat(70 * 1024) + "\", \"amount\": 5}")
                .exchange();

        assertProblem(result, HttpStatus.CONTENT_TOO_LARGE, "PAYLOAD_TOO_LARGE");
        assertThat(result).bodyJson().extractingPath("$.detail")
                .isEqualTo("The request body is larger than the 65536 bytes the API accepts.");
    }

    @Test
    void bodyUnderTheLimitIsAccepted() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"" + "x".repeat(60 * 1024) + "\", \"amount\": 5}")
                .exchange();

        assertThat(result).hasStatusOk();
    }

    @Test
    void tooManyRequestsReturns429WithRetryAfterInWholeSeconds() {
        MvcTestResult result = mvc.get().uri(BASE + "/too-many-requests").exchange();

        assertProblem(result, HttpStatus.TOO_MANY_REQUESTS, "SAMPLE_RATE_LIMITED");
        assertThat(result).hasHeader("Retry-After", "13");
    }

    /** No connection in time: nothing was saved, so the client may retry later. */
    @Test
    void unreachableDatabaseReturns503WithoutInternalDetails() {
        for (String path : new String[] {"/no-transaction", "/no-connection"}) {
            MvcTestResult result = mvc.get().uri(BASE + path).exchange();

            assertProblem(result, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
            assertThat(result).hasHeader("Retry-After", "5");
            assertThat(result).bodyText().doesNotContain("secret-database-detail").doesNotContain("jdbc");
        }
    }

    @Test
    void resourceNotFoundReturns404WithModuleErrorCode() {
        MvcTestResult result = mvc.get().uri(BASE + "/not-found").exchange();

        assertProblem(result, HttpStatus.NOT_FOUND, "SAMPLE_NOT_FOUND");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("Sample 'abc' was not found.");
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo(BASE + "/not-found");
    }

    @Test
    void conflictReturns409WithModuleErrorCode() {
        MvcTestResult result = mvc.get().uri(BASE + "/conflict").exchange();

        assertProblem(result, HttpStatus.CONFLICT, "SAMPLE_CONFLICT");
    }

    @Test
    void externalServiceFailureReturns502WithItsProperties() {
        MvcTestResult result = mvc.get().uri(BASE + "/external-service").exchange();

        assertProblem(result, HttpStatus.BAD_GATEWAY, "SAMPLE_PROVIDER_FAILED");
        assertThat(result).bodyJson().extractingPath("$.providerCode").isEqualTo("UPSTREAM_DOWN");
    }

    @Test
    void authenticationFailedReturns401WithModuleErrorCode() {
        MvcTestResult result = mvc.get().uri(BASE + "/authentication-failed").exchange();

        assertProblem(result, HttpStatus.UNAUTHORIZED, "SAMPLE_BAD_CREDENTIALS");
    }

    @Test
    void springSecurityAuthenticationErrorReturns401WithoutInternalDetails() {
        MvcTestResult result = mvc.get().uri(BASE + "/authentication-required").exchange();

        assertProblem(result, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        assertThat(result).bodyText().doesNotContain("secret-token-detail");
    }

    /** Without a dedicated handler, the catch-all would turn this into a 500. */
    @Test
    void accessDeniedReturns403NotInternalError() {
        MvcTestResult result = mvc.get().uri(BASE + "/access-denied").exchange();

        assertProblem(result, HttpStatus.FORBIDDEN, "ACCESS_DENIED");
        assertThat(result).bodyText().doesNotContain("secret-rule-detail");
    }

    /** A lost optimistic lock (JPA @Version) is a conflict the client can retry, not a 500. */
    @Test
    void concurrentModificationReturns409WithoutInternalDetails() {
        MvcTestResult result = mvc.get().uri(BASE + "/concurrent-modification").exchange();

        assertProblem(result, HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION");
        assertThat(result).bodyText().doesNotContain("secret-entity-detail");
    }

    /** A lock wait that timed out (or a deadlock) rolled everything back: retry, not a 500. */
    @Test
    void lockTimeoutReturns409WithoutInternalDetails() {
        MvcTestResult result = mvc.get().uri(BASE + "/lock-timeout").exchange();

        assertProblem(result, HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION");
        assertThat(result).bodyText().doesNotContain("secret-lock-detail");
    }

    @Test
    void businessRuleViolationReturns422() {
        MvcTestResult result = mvc.get().uri(BASE + "/business-rule").exchange();

        assertProblem(result, HttpStatus.UNPROCESSABLE_CONTENT, "SAMPLE_RULE_BROKEN");
    }

    @Test
    void extraPropertiesOfAnExceptionAreAddedToTheResponse() {
        MvcTestResult result = mvc.get().uri(BASE + "/business-rule-with-property").exchange();

        assertProblem(result, HttpStatus.UNPROCESSABLE_CONTENT, "SAMPLE_RULE_BROKEN");
        assertThat(result).bodyJson().extractingPath("$.sampleId").isEqualTo("abc-123");
    }

    @Test
    void anExtraPropertyCannotReplaceAStandardMember() {
        BusinessRuleViolationException ex = new BusinessRuleViolationException(
                TestErrorCode.SAMPLE_RULE_BROKEN, "The rule was broken.");

        for (String reserved : new String[] {"code", "detail", "requestId", "status", "errors"}) {
            assertThatThrownBy(() -> ex.withProperty(reserved, "x"))
                    .as(reserved).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void unknownEndpointReturns404NotFound() {
        MvcTestResult result = mvc.get().uri("/does-not-exist").exchange();

        assertProblem(result, HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(result).bodyJson().extractingPath("$.detail")
                .isEqualTo("The requested endpoint does not exist.");
    }

    @Test
    void wrongHttpMethodReturns405() {
        MvcTestResult result = mvc.delete().uri(BASE + "/not-found").with(csrf()).exchange();

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED");
    }

    @Test
    void unsupportedContentTypeReturns415() {
        MvcTestResult result = mvc.post().uri(BASE + "/validation").with(csrf())
                .contentType(MediaType.TEXT_PLAIN)
                .content("hello")
                .exchange();

        assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void unexpectedErrorReturnsGeneric500WithoutInternalDetails() {
        MvcTestResult result = mvc.get().uri(BASE + "/unexpected").exchange();

        assertProblem(result, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR");
        assertThat(result).bodyText()
                .doesNotContain("secret-internal-detail")
                .doesNotContain("IllegalStateException");
    }

    @Test
    void errorResponseCarriesTheSameRequestIdAsTheResponseHeader() {
        MvcTestResult result = mvc.get().uri(BASE + "/not-found")
                .header(RequestIdFilter.HEADER, "trace-42")
                .exchange();

        assertThat(result).hasHeader(RequestIdFilter.HEADER, "trace-42");
        assertThat(result).bodyJson().extractingPath("$.requestId").isEqualTo("trace-42");
    }

    /** Common assertions for every Problem Details response. */
    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo(status.getReasonPhrase());
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
        assertThat(result).bodyJson().extractingPath("$.requestId").asString().isNotBlank();
        assertThat(result).bodyJson().extractingPath("$.timestamp").asString().isNotBlank();
    }

    // ---- Test-only fixtures ------------------------------------------------------

    enum TestErrorCode implements ErrorCode {
        SAMPLE_NOT_FOUND, SAMPLE_RULE_BROKEN, SAMPLE_CONFLICT, SAMPLE_BAD_CREDENTIALS,
        SAMPLE_PROVIDER_FAILED, SAMPLE_RATE_LIMITED;

        @Override
        public String code() {
            return name();
        }
    }

    record SampleRequest(@NotBlank String name, @NotNull @Positive BigDecimal amount) {
    }

    record NestedRequest(@Valid @NotNull SampleRequest sample) {
    }

    @RestController
    @RequestMapping(BASE)
    static class ErrorTestController {

        @PostMapping("/validation")
        SampleRequest validation(@Valid @RequestBody SampleRequest request) {
            return request;
        }

        @PostMapping("/nested")
        NestedRequest nested(@Valid @RequestBody NestedRequest request) {
            return request;
        }

        @GetMapping("/too-many-requests")
        void tooManyRequests() {
            throw new TooManyRequestsException(TestErrorCode.SAMPLE_RATE_LIMITED, "Slow down.",
                    Duration.ofMillis(12_300));
        }

        @GetMapping("/no-transaction")
        void noTransaction() {
            throw new CannotCreateTransactionException("secret-database-detail jdbc:postgresql://db");
        }

        @GetMapping("/no-connection")
        void noConnection() {
            throw new CannotGetJdbcConnectionException("secret-database-detail",
                    new SQLException("jdbc connection refused"));
        }

        @GetMapping("/parameter")
        int parameter(@RequestParam @Min(1) int size) {
            return size;
        }

        @GetMapping("/not-found")
        void notFound() {
            throw new ResourceNotFoundException(TestErrorCode.SAMPLE_NOT_FOUND, "Sample 'abc' was not found.");
        }

        @GetMapping("/business-rule")
        void businessRule() {
            throw new BusinessRuleViolationException(TestErrorCode.SAMPLE_RULE_BROKEN, "The rule was broken.");
        }

        @GetMapping("/business-rule-with-property")
        void businessRuleWithProperty() {
            throw new BusinessRuleViolationException(TestErrorCode.SAMPLE_RULE_BROKEN, "The rule was broken.")
                    .withProperty("sampleId", "abc-123");
        }

        @GetMapping("/lock-timeout")
        void lockTimeout() {
            throw new PessimisticLockingFailureException("secret-lock-detail");
        }

        @GetMapping("/external-service")
        void externalService() {
            throw new ExternalServiceException(TestErrorCode.SAMPLE_PROVIDER_FAILED, "The provider failed.")
                    .withProperty("providerCode", "UPSTREAM_DOWN");
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ConflictException(TestErrorCode.SAMPLE_CONFLICT, "Sample 'abc' already exists.");
        }

        @GetMapping("/concurrent-modification")
        void concurrentModification() {
            throw new OptimisticLockingFailureException("secret-entity-detail");
        }

        @GetMapping("/authentication-failed")
        void authenticationFailed() {
            throw new AuthenticationFailedException(TestErrorCode.SAMPLE_BAD_CREDENTIALS,
                    "Invalid credentials.");
        }

        @GetMapping("/authentication-required")
        void authenticationRequired() {
            throw new InsufficientAuthenticationException("secret-token-detail");
        }

        @GetMapping("/access-denied")
        void accessDenied() {
            throw new AccessDeniedException("secret-rule-detail");
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("secret-internal-detail");
        }
    }
}
