package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.change.AiUsage;
import com.hoangluongtran0309.releaseflow.change.ConfiguredAi;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One term check of a release's translations into one language: who asked for it and the estimate
 * they confirmed, the one request it sent, and what came of it (ADR-0049, amended 2027-01-01).
 * Nothing is ever asked again on its own; another ask is another row.
 */
@Entity
@Table(name = "release_term_checks")
class ReleaseTermCheck {

    enum Status {
        PENDING, RUNNING, SUCCEEDED, FAILED
    }

    enum Failure {
        TIMEOUT, UNREACHABLE, HTTP_STATUS, REFUSED, INCOMPLETE, INVALID, TEXTS_CHANGED, STALLED
    }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "release_id", nullable = false, updatable = false)
    private UUID releaseId;

    @Column(name = "source_language", nullable = false, length = 16, updatable = false)
    private String sourceLanguage;

    @Column(name = "target_language", nullable = false, length = 16, updatable = false)
    private String targetLanguage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    // SHA-256 of the user message alone.
    @Column(name = "input_hash", nullable = false, length = 64, updatable = false)
    private String inputHash;

    @Column(name = "text_count", nullable = false, updatable = false)
    private int textCount;

    @Column(name = "estimated_tokens", nullable = false, updatable = false)
    private int estimatedTokens;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;

    @Column(name = "requester_name", nullable = false, length = 120, updatable = false)
    private String requesterName;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "ai_provider", length = 20)
    private String aiProvider;

    @Column(name = "ai_model", length = 200)
    private String aiModel;

    // As the provider reported them, on a failed check too; null when it did not.
    @Column(name = "input_tokens")
    private Long inputTokens;

    @Column(name = "output_tokens")
    private Long outputTokens;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private TermCheckFindings terms;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "left_out", columnDefinition = "jsonb")
    private List<TermCheckLeftOutTerm> leftOut;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_code", length = 40)
    private Failure failureCode;

    @Column(name = "failure_http_status")
    private Integer failureHttpStatus;

    protected ReleaseTermCheck() {
    }

    ReleaseTermCheck(Release release, TermCheckTexts texts, String inputHash, int estimatedTokens, UUID requestedBy,
                     String requesterName, Instant requestedAt) {
        this.id = UUID.randomUUID();
        this.organizationId = release.getOrganizationId();
        this.projectId = release.getProjectId();
        this.releaseId = release.getId();
        this.sourceLanguage = texts.sourceLanguage();
        this.targetLanguage = texts.targetLanguage();
        this.status = Status.PENDING;
        this.inputHash = inputHash;
        this.textCount = texts.texts().size();
        this.estimatedTokens = estimatedTokens;
        this.requestedBy = requestedBy;
        this.requesterName = requesterName;
        this.requestedAt = requestedAt;
    }

    void claim(ConfiguredAi.Model model, Instant now) {
        this.status = Status.RUNNING;
        this.claimedAt = now;
        this.aiProvider = model.provider().getValue();
        this.aiModel = model.name();
    }

    // True only for the worker holding the current claim.
    boolean isClaimedAt(Instant claim) {
        return status == Status.RUNNING && claim.equals(claimedAt);
    }

    void succeed(TermCheckAnswer.Result result, AiUsage usage, Instant now) {
        this.status = Status.SUCCEEDED;
        this.terms = result.findings();
        this.leftOut = result.leftOut();
        record(usage);
        this.completedAt = now;
    }

    void fail(Failure code, Integer httpStatus, AiUsage usage, Instant now) {
        this.status = Status.FAILED;
        this.failureCode = code;
        this.failureHttpStatus = httpStatus;
        record(usage);
        this.completedAt = now;
    }

    private void record(AiUsage usage) {
        if (usage != null) {
            this.inputTokens = usage.inputTokens();
            this.outputTokens = usage.outputTokens();
        }
    }

    boolean isOpen() {
        return status == Status.PENDING || status == Status.RUNNING;
    }

    UUID getId() {
        return id;
    }

    UUID getOrganizationId() {
        return organizationId;
    }

    UUID getProjectId() {
        return projectId;
    }

    UUID getReleaseId() {
        return releaseId;
    }

    String getTargetLanguage() {
        return targetLanguage;
    }

    String getInputHash() {
        return inputHash;
    }

    /** @param outdated whether the release's translations have changed since the check was asked for */
    TermCheckView view(boolean outdated) {
        return new TermCheckView(id, sourceLanguage, targetLanguage, status.name(), textCount, estimatedTokens, requesterName,
                requestedAt, completedAt, aiProvider, aiModel, inputTokens, outputTokens,
                terms == null ? null : terms.terms(), terms == null ? null : terms.texts(), leftOut,
                failureCode == null ? null : failureCode.name(), failureHttpStatus, outdated);
    }
}
