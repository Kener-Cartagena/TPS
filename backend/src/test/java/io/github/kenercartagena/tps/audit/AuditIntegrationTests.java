package io.github.kenercartagena.tps.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.TestcontainersConfiguration;
import io.github.kenercartagena.tps.identity.TestUsers;
import io.github.kenercartagena.tps.identity.domain.Role;
import io.github.kenercartagena.tps.identity.security.SecurityProperties;
import io.github.kenercartagena.tps.transactions.TransactionsApi;
import io.github.kenercartagena.tps.transactions.TransactionsApi.AccountRef;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The audit trail, end to end: real requests leave their events in the database, in the
 * same transaction as what they record, and only auditors can read them back.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuditIntegrationTests {

    private static final String PASSWORD = "a-long-password-1";
    private static final Pattern SUBJECT = Pattern.compile("\"sub\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired
    private RestTestClient client;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private JdbcTemplate jdbc;

    private TestUsers users;
    private String administrator;
    private String operator;
    private String auditor;

    @BeforeAll
    void createUsers() {
        users = new TestUsers(client, securityProperties);
        administrator = users.administratorToken();
        operator = users.tokenFor(Role.OPERATOR);
        auditor = users.tokenFor(Role.AUDITOR);
    }

    // ---- Users and logins ---------------------------------------------------------------

    @Test
    void creatingAUserAndChangingItsRoleAndStatusAreAudited() {
        UUID admin = subjectOf(administrator);
        UUID userId = createUser("audited-" + shortId(), Role.OPERATOR);
        put(administrator, "/api/v1/users/" + userId + "/role", Map.of("role", "AUDITOR"));
        put(administrator, "/api/v1/users/" + userId + "/status", Map.of("status", "DISABLED"));

        List<EventBody> events = eventsOf("USER", userId);

        assertThat(events).extracting(EventBody::action)
                .containsExactly("USER_STATUS_CHANGED", "USER_ROLE_CHANGED", "USER_CREATED");
        assertThat(events).allSatisfy(event -> assertThat(event.actorId()).isEqualTo(admin));
        assertThat(events.get(0).details()).containsEntry("from", "ACTIVE").containsEntry("to", "DISABLED");
        assertThat(events.get(1).details()).containsEntry("from", "OPERATOR").containsEntry("to", "AUDITOR");
        assertThat(events.get(2).details()).containsEntry("role", "OPERATOR").containsKey("username");
    }

    @Test
    void loginsAreAuditedWithTheReasonOfAFailureButNeverThePassword() {
        String username = "login-" + shortId();
        UUID userId = createUser(username, Role.OPERATOR);

        login(username, "a-wrong-password-9").expectStatus().isUnauthorized();
        login(username, PASSWORD).expectStatus().isOk();

        List<EventBody> events = eventsOf("USER", userId);
        assertThat(events).extracting(EventBody::action)
                .containsSubsequence("LOGIN_SUCCEEDED", "LOGIN_FAILED", "USER_CREATED");
        EventBody failed = events.stream().filter(event -> event.action().equals("LOGIN_FAILED")).findFirst()
                .orElseThrow();
        assertThat(failed.actorId()).as("nobody is authenticated yet").isNull();
        assertThat(failed.details()).isEqualTo(Map.of("reason", "BAD_CREDENTIALS"));
        EventBody succeeded = events.getFirst();
        assertThat(succeeded.actorId()).isEqualTo(userId);
        assertThat(jdbc.queryForObject("select count(*) from audit_events where details::text like ?",
                Integer.class, "%a-wrong-password-9%")).isZero();
    }

    @Test
    void aFailedLoginOfAnUnknownUsernameDoesNotKeepTheUsername() {
        Instant from = Instant.now().minusSeconds(1);
        String typed = "nobody-" + shortId();

        login(typed, PASSWORD).expectStatus().isUnauthorized();

        List<EventBody> failures = search("action=LOGIN_FAILED&from=" + from);
        assertThat(failures).anySatisfy(event -> {
            assertThat(event.resourceId()).isNull();
            assertThat(event.details()).containsEntry("reason", "BAD_CREDENTIALS");
        });
        assertThat(jdbc.queryForObject("select count(*) from audit_events where details::text like ?",
                Integer.class, "%" + typed + "%")).isZero();
    }

    @Test
    void aLoginOfADisabledUserIsAuditedAsRefused() {
        String username = "disabled-" + shortId();
        UUID userId = createUser(username, Role.OPERATOR);
        put(administrator, "/api/v1/users/" + userId + "/status", Map.of("status", "DISABLED"));

        login(username, PASSWORD).expectStatus().isUnauthorized();

        assertThat(eventsOf("USER", userId)).first().satisfies(event -> {
            assertThat(event.action()).isEqualTo("LOGIN_FAILED");
            assertThat(event.details()).containsEntry("reason", "DISABLED");
        });
    }

    // ---- Access denied ----------------------------------------------------------------------

    @Test
    void anOperationTheRoleDoesNotAllowIsAuditedWithWhoWhatAndTheRule() {
        Instant from = Instant.now().minusSeconds(1);
        String requestId = "audit-test-" + shortId();

        client.get().uri("/api/v1/ledger/accounts").headers(h -> {
            h.setBearerAuth(operator);
            h.set("X-Request-Id", requestId);
        }).exchange().expectStatus().isForbidden();

        List<EventBody> denied = search("action=ACCESS_DENIED&actorId=" + subjectOf(operator) + "&from=" + from);
        assertThat(denied).singleElement().satisfies(event -> {
            assertThat(event.resourceType()).isEqualTo("REQUEST");
            assertThat(event.requestId()).isEqualTo(requestId);
            assertThat(event.details()).containsEntry("method", "GET")
                    .containsEntry("path", "/api/v1/ledger/accounts");
            assertThat(event.details().get("rule")).contains("LEDGER_READ");
        });
    }

    @Test
    void anAnonymousCallerIsRefusedButNotAudited() {
        long before = count("ACCESS_DENIED");

        client.get().uri("/api/v1/ledger/accounts").exchange().expectStatus().isUnauthorized();

        assertThat(count("ACCESS_DENIED")).isEqualTo(before);
    }

    // ---- Accounts ------------------------------------------------------------------------------

    @Test
    void accountAdministrationIsAuditedOnlyWhenItHappens() {
        UUID operatorId = subjectOf(operator);
        TransactionsApi transactions = new TransactionsApi(client);
        AccountRef account = transactions.newAccount(operator, "HNL");
        transactions.changeStatus(operator, account, "CLOSED");
        // Refused (a closed account stays closed): rolled back, so not in the trail.
        client.put().uri("/api/v1/accounts/" + account.id() + "/status").headers(h -> h.setBearerAuth(operator))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", "ACTIVE", "reason", "Reopen it"))
                .exchange()
                .expectStatus().isEqualTo(422);

        List<EventBody> events = eventsOf("ACCOUNT", account.id());
        assertThat(events).extracting(EventBody::action).containsExactly("ACCOUNT_STATUS_CHANGED", "ACCOUNT_OPENED");
        assertThat(events).allSatisfy(event -> {
            assertThat(event.actorId()).isEqualTo(operatorId);
            assertThat(event.requestId()).isNotBlank();
        });
        assertThat(events.getFirst().details()).containsEntry("from", "ACTIVE").containsEntry("to", "CLOSED")
                .containsEntry("reason", "Integration test");
        assertThat(events.getLast().details()).containsEntry("currency", "HNL").containsEntry("type", "SAVINGS");
        assertThat(search("action=ACCOUNT_HOLDER_REGISTERED&actorId=" + operatorId)).isNotEmpty();
    }

    // ---- The trail itself ---------------------------------------------------------------------

    @Test
    void theTrailCannotBeChangedNorDeleted() {
        assertThat(count("USER_CREATED")).isPositive();

        assertThatThrownBy(() -> jdbc.update("update audit_events set action = 'NOTHING_HAPPENED'"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from audit_events"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.execute("truncate audit_events"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
    }

    @Test
    void theTrailIsPagedNewestFirstAndFiltersAreValidated() {
        PageBody page = client.get().uri("/api/v1/audit-events?size=2").headers(h -> h.setBearerAuth(auditor))
                .exchange().expectStatus().isOk()
                .expectBody(PageBody.class).returnResult().getResponseBody();

        assertThat(page.content()).hasSize(2);
        assertThat(page.content().get(0).occurredAt()).isAfterOrEqualTo(page.content().get(1).occurredAt());
        assertThat(page.page().totalElements()).isGreaterThan(2);
        client.get().uri("/api/v1/audit-events?action=user_created").headers(h -> h.setBearerAuth(auditor))
                .exchange().expectStatus().isBadRequest();
    }

    // ---- Helpers --------------------------------------------------------------------------------

    private UUID createUser(String username, Role role) {
        return client.post().uri("/api/v1/users").headers(h -> h.setBearerAuth(administrator))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", username, "fullName", "Audit Test", "password", PASSWORD,
                        "role", role.name()))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(TransactionsApi.IdBody.class).returnResult().getResponseBody().id();
    }

    private void put(String token, String path, Map<String, Object> body) {
        client.put().uri(path).headers(h -> h.setBearerAuth(token)).contentType(MediaType.APPLICATION_JSON)
                .body(body).exchange().expectStatus().isOk();
    }

    private RestTestClient.ResponseSpec login(String username, String password) {
        return client.post().uri("/api/v1/auth/tokens").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", username, "password", password)).exchange();
    }

    private List<EventBody> eventsOf(String resourceType, UUID resourceId) {
        return search("resourceType=" + resourceType + "&resourceId=" + resourceId + "&size=100");
    }

    private List<EventBody> search(String query) {
        String uri = UriComponentsBuilder.fromUriString("/api/v1/audit-events?" + query).encode().build().toUriString();
        return client.get().uri(uri).headers(h -> h.setBearerAuth(auditor))
                .exchange().expectStatus().isOk()
                .expectBody(PageBody.class).returnResult().getResponseBody().content();
    }

    private long count(String action) {
        return jdbc.queryForObject("select count(*) from audit_events where action = ?", Long.class, action);
    }

    /** The user id of a token: its {@code sub} claim. */
    private static UUID subjectOf(String token) {
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        Matcher matcher = SUBJECT.matcher(payload);
        assertThat(matcher.find()).as("sub claim").isTrue();
        return UUID.fromString(matcher.group(1));
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    record EventBody(UUID id, Instant occurredAt, String action, String resourceType, @Nullable String resourceId,
            @Nullable UUID actorId, @Nullable String requestId, Map<String, String> details) {
    }

    record PageBody(List<EventBody> content, PageMetadata page) {
    }

    record PageMetadata(long size, long number, long totalElements, long totalPages) {
    }
}
