package io.github.kenercartagena.tps.identity.security;

import io.github.kenercartagena.tps.identity.application.IdentityAuditAction;
import io.github.kenercartagena.tps.identity.domain.User;
import io.github.kenercartagena.tps.identity.domain.UserRepository;
import io.github.kenercartagena.tps.shared.audit.AuditEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Brute-force protection: after {@code tps.security.login.max-attempts} consecutive failed
 * logins, the account is locked for {@code tps.security.login.lockout}.
 *
 * <p>Each method runs in its own transaction, separate from the login itself: the login
 * fails with an exception, and a shared transaction would roll back the recorded failure
 * together with it. Each also records the login in the audit trail, in that transaction.
 */
@Component
class LoginAttemptTracker {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptTracker.class);

    private final UserRepository users;
    private final Clock clock;
    private final int maxAttempts;
    private final Duration lockout;
    private final ApplicationEventPublisher events;

    LoginAttemptTracker(UserRepository users, Clock clock, SecurityProperties properties,
            ApplicationEventPublisher events) {
        this.users = users;
        this.clock = clock;
        this.maxAttempts = properties.login().maxAttempts();
        this.lockout = properties.login().lockout();
        this.events = events;
    }

    /**
     * A wrong password (or an unknown username): counts towards the lockout.
     *
     * @param username the normalized username; for an unknown one, only the failure is
     *                 audited, without the username (it may be a mistyped password)
     */
    @Transactional
    public void recordFailure(String username) {
        Instant now = clock.instant();
        users.recordFailedLogin(username, maxAttempts, now.plus(lockout));
        Optional<User> user = users.findByUsername(username);
        auditFailure(user, "BAD_CREDENTIALS");
        user.filter(locked -> locked.isLocked(now)).ifPresent(locked -> {
            log.warn("User {} locked until {} after {} failed logins", locked.getId(),
                    locked.getLockedUntil(), maxAttempts);
            events.publishEvent(AuditEvent.of(IdentityAuditAction.USER_LOCKED, locked.getId(), null,
                    Map.of("lockedUntil", String.valueOf(locked.getLockedUntil()),
                            "failedLogins", String.valueOf(maxAttempts))));
        });
    }

    /**
     * A login refused for another reason (the user is locked or disabled): does not count
     * towards the lockout, only audited.
     *
     * @param reason e.g. {@code LOCKED}, {@code DISABLED}
     */
    @Transactional
    public void recordRefusal(String username, String reason) {
        auditFailure(users.findByUsername(username), reason);
    }

    @Transactional
    public void recordSuccess(UUID userId) {
        users.clearFailedLogins(userId);
        events.publishEvent(AuditEvent.of(IdentityAuditAction.LOGIN_SUCCEEDED, userId, userId));
    }

    private void auditFailure(Optional<User> user, String reason) {
        events.publishEvent(AuditEvent.of(IdentityAuditAction.LOGIN_FAILED,
                user.map(User::getId).orElse(null), null, Map.of("reason", reason)));
    }
}
