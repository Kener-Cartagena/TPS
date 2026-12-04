package io.github.kenercartagena.tps.reconciliation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/**
 * One reconciliation of one day of payments with the provider's statement of that day.
 * Schema: migration {@code V11}.
 *
 * <p>It starts {@code RUNNING} (one at a time per provider and day) and ends once:
 * {@code COMPLETED}, with its counts, or {@code FAILED}, with the reason. A day can be
 * reconciled again: the newer completed run supersedes the older one, which stays as
 * history.
 */
@Entity
@Table(name = "reconciliation_runs")
@DynamicUpdate
public class ReconciliationRun {

    public static final int MAX_FAILURE_REASON_LENGTH = 255;

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 30, updatable = false)
    private String provider;

    @Column(nullable = false, updatable = false)
    private LocalDate businessDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RunStatus status;

    private @Nullable Boolean statementComplete;

    @Column(nullable = false)
    private int statementLines;

    @Column(nullable = false)
    private int tpsPayments;

    @Column(nullable = false)
    private int matched;

    @Column(nullable = false)
    private int settled;

    @Column(nullable = false)
    private int discrepancies;

    @Column(length = MAX_FAILURE_REASON_LENGTH)
    private @Nullable String failureReason;

    private @Nullable UUID supersededBy;

    @Column(updatable = false)
    private @Nullable UUID startedBy;

    @Column(nullable = false, updatable = false)
    private Instant startedAt;

    private @Nullable Instant finishedAt;

    @Version
    private long version;

    /** For JPA only. */
    protected ReconciliationRun() {
    }

    private ReconciliationRun(String provider, LocalDate businessDate, @Nullable UUID startedBy, Instant now) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.businessDate = Objects.requireNonNull(businessDate, "businessDate");
        this.status = RunStatus.RUNNING;
        this.startedBy = startedBy;
        this.startedAt = Objects.requireNonNull(now, "now");
    }

    /** @param startedBy the user who asked for it; {@code null} for a scheduled run */
    public static ReconciliationRun start(String provider, LocalDate businessDate, @Nullable UUID startedBy,
            Instant now) {
        return new ReconciliationRun(provider, businessDate, startedBy, now);
    }

    /** Whether it is still running after {@code timeout}: its process most likely stopped. */
    public boolean isAbandoned(Duration timeout, Instant now) {
        return status == RunStatus.RUNNING && startedAt.plus(timeout).isBefore(now);
    }

    /**
     * Every reference has its result.
     *
     * @param discrepancies results that need a person's review
     */
    public void complete(boolean statementComplete, int statementLines, int tpsPayments, int matched,
            int settled, int discrepancies, Instant now) {
        requireRunning();
        this.status = RunStatus.COMPLETED;
        this.statementComplete = statementComplete;
        this.statementLines = statementLines;
        this.tpsPayments = tpsPayments;
        this.matched = matched;
        this.settled = settled;
        this.discrepancies = discrepancies;
        this.finishedAt = now;
    }

    /** It could not finish; nothing it compared is kept. */
    public void fail(String reason, Instant now) {
        requireRunning();
        Objects.requireNonNull(reason, "reason");
        this.status = RunStatus.FAILED;
        this.failureReason = reason.length() > MAX_FAILURE_REASON_LENGTH
                ? reason.substring(0, MAX_FAILURE_REASON_LENGTH) : reason;
        this.finishedAt = now;
    }

    /** A newer run of the same day replaces this one in the reports. */
    public void supersede(UUID newerRunId) {
        if (status != RunStatus.COMPLETED || supersededBy != null) {
            throw new IllegalStateException("Run " + id + " cannot be superseded");
        }
        this.supersededBy = Objects.requireNonNull(newerRunId, "newerRunId");
    }

    private void requireRunning() {
        if (status != RunStatus.RUNNING) {
            throw new IllegalStateException("Run " + id + " is already " + status);
        }
    }

    public UUID getId() {
        return id;
    }

    public String getProvider() {
        return provider;
    }

    public LocalDate getBusinessDate() {
        return businessDate;
    }

    public RunStatus getStatus() {
        return status;
    }

    public @Nullable Boolean getStatementComplete() {
        return statementComplete;
    }

    public boolean isStatementComplete() {
        return Boolean.TRUE.equals(statementComplete);
    }

    public int getStatementLines() {
        return statementLines;
    }

    public int getTpsPayments() {
        return tpsPayments;
    }

    public int getMatched() {
        return matched;
    }

    public int getSettled() {
        return settled;
    }

    public int getDiscrepancies() {
        return discrepancies;
    }

    public @Nullable String getFailureReason() {
        return failureReason;
    }

    public @Nullable UUID getSupersededBy() {
        return supersededBy;
    }

    public @Nullable UUID getStartedBy() {
        return startedBy;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }
}
