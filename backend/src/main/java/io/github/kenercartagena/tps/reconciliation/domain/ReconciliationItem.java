package io.github.kenercartagena.tps.reconciliation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/**
 * The result of one payment reference in a run. The result never changes; an
 * {@code OPEN} one (a discrepancy) is resolved once by a person, with a note. Schema:
 * migration {@code V11}.
 */
@Entity
@Table(name = "reconciliation_items")
@DynamicUpdate
public class ReconciliationItem {

    public static final int MAX_NOTE_LENGTH = 500;

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID runId;

    @Column(nullable = false, length = 64, updatable = false)
    private String reference;

    @Column(updatable = false)
    private @Nullable UUID paymentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private ItemOutcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReviewStatus reviewStatus;

    @Column(length = 20, updatable = false)
    private @Nullable String tpsStatus;

    @Column(precision = 19, scale = 2, updatable = false)
    private @Nullable BigDecimal tpsAmount;

    @Column(length = 3, updatable = false)
    private @Nullable String tpsCurrency;

    @Column(length = 64, updatable = false)
    private @Nullable String providerPaymentId;

    @Column(length = 20, updatable = false)
    private @Nullable String providerStatus;

    @Column(precision = 19, scale = 2, updatable = false)
    private @Nullable BigDecimal providerAmount;

    @Column(length = 3, updatable = false)
    private @Nullable String providerCurrency;

    @Column(nullable = false, updatable = false)
    private int statementLines;

    @Column(nullable = false, length = ItemResult.MAX_DETAIL_LENGTH, updatable = false)
    private String detail;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private @Nullable Resolution resolution;

    @Column(length = MAX_NOTE_LENGTH)
    private @Nullable String resolutionNote;

    private @Nullable UUID resolvedBy;

    private @Nullable Instant resolvedAt;

    @Column(updatable = false)
    private @Nullable UUID resolutionCarriedFrom;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private long version;

    /** For JPA only. */
    protected ReconciliationItem() {
    }

    private ReconciliationItem(UUID runId, ItemResult result, Instant now) {
        this.runId = Objects.requireNonNull(runId, "runId");
        this.reference = result.reference();
        this.paymentId = result.paymentId();
        this.outcome = result.outcome();
        this.reviewStatus = result.review();
        this.tpsStatus = result.tpsStatus();
        this.tpsAmount = result.tpsAmount();
        this.tpsCurrency = result.tpsCurrency();
        this.providerPaymentId = result.providerPaymentId();
        this.providerStatus = result.providerStatus();
        this.providerAmount = result.providerAmount();
        this.providerCurrency = result.providerCurrency();
        this.statementLines = result.statementLines();
        this.detail = result.detail();
        this.createdAt = Objects.requireNonNull(now, "now");
    }

    public static ReconciliationItem of(UUID runId, ItemResult result, Instant now) {
        return new ReconciliationItem(runId, Objects.requireNonNull(result, "result"), now);
    }

    /**
     * Whether it is the same discrepancy as {@code earlier}, of an earlier run of the same
     * day, which a person already resolved: then this one keeps that resolution instead of
     * asking again.
     */
    public boolean repeats(ReconciliationItem earlier) {
        return reviewStatus == ReviewStatus.OPEN && earlier.reviewStatus == ReviewStatus.RESOLVED
                && earlier.resolution == Resolution.ACKNOWLEDGED
                && reference.equals(earlier.reference) && outcome == earlier.outcome;
    }

    /** Keeps the resolution of the same discrepancy in an earlier run (see {@link #repeats}). */
    public void keepResolutionOf(ReconciliationItem earlier) {
        if (!repeats(earlier)) {
            throw new IllegalArgumentException("Item " + earlier.id + " is not the same discrepancy");
        }
        this.reviewStatus = ReviewStatus.RESOLVED;
        this.resolution = earlier.resolution;
        this.resolutionNote = earlier.resolutionNote;
        this.resolvedBy = earlier.resolvedBy;
        this.resolvedAt = earlier.resolvedAt;
        this.resolutionCarriedFrom = earlier.id;
    }

    /** A person resolved the discrepancy. */
    public void resolve(Resolution resolution, String note, UUID actorId, Instant now) {
        if (reviewStatus != ReviewStatus.OPEN) {
            throw new IllegalStateException("Item " + id + " is " + reviewStatus);
        }
        Objects.requireNonNull(note, "note");
        if (note.isBlank() || note.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException("A resolution note has 1 to " + MAX_NOTE_LENGTH + " characters");
        }
        this.reviewStatus = ReviewStatus.RESOLVED;
        this.resolution = Objects.requireNonNull(resolution, "resolution");
        this.resolutionNote = note;
        this.resolvedBy = Objects.requireNonNull(actorId, "actorId");
        this.resolvedAt = Objects.requireNonNull(now, "now");
    }

    public UUID getId() {
        return id;
    }

    public UUID getRunId() {
        return runId;
    }

    public String getReference() {
        return reference;
    }

    public @Nullable UUID getPaymentId() {
        return paymentId;
    }

    public ItemOutcome getOutcome() {
        return outcome;
    }

    public ReviewStatus getReviewStatus() {
        return reviewStatus;
    }

    public @Nullable String getTpsStatus() {
        return tpsStatus;
    }

    public @Nullable BigDecimal getTpsAmount() {
        return tpsAmount;
    }

    public @Nullable String getTpsCurrency() {
        return tpsCurrency;
    }

    public @Nullable String getProviderPaymentId() {
        return providerPaymentId;
    }

    public @Nullable String getProviderStatus() {
        return providerStatus;
    }

    public @Nullable BigDecimal getProviderAmount() {
        return providerAmount;
    }

    public @Nullable String getProviderCurrency() {
        return providerCurrency;
    }

    public int getStatementLines() {
        return statementLines;
    }

    public String getDetail() {
        return detail;
    }

    public @Nullable Resolution getResolution() {
        return resolution;
    }

    public @Nullable String getResolutionNote() {
        return resolutionNote;
    }

    public @Nullable UUID getResolvedBy() {
        return resolvedBy;
    }

    public @Nullable Instant getResolvedAt() {
        return resolvedAt;
    }

    public @Nullable UUID getResolutionCarriedFrom() {
        return resolutionCarriedFrom;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
