package com.hoangluongtran0309.releaseflow.translation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One change's content to translate into one language. Its input never changes: an
 * edited summary has another hash and gets another job. It is worked outside any
 * transaction that other work depends on, and each claim runs in its own short one.
 */
@Entity
@Table(name = "translation_jobs")
class TranslationJob {

    private static final Logger log = LoggerFactory.getLogger(TranslationJob.class);

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    // Exactly one of the two: a change's content, or a release's own summary.
    @Column(name = "change_id", updatable = false)
    private UUID changeId;

    @Column(name = "release_id", updatable = false)
    private UUID releaseId;

    @Column(name = "source_language", nullable = false, length = 16, updatable = false)
    private String sourceLanguage;

    @Column(name = "target_language", nullable = false, length = 16, updatable = false)
    private String targetLanguage;

    @Column(name = "input_hash", nullable = false, length = 64, updatable = false)
    private String inputHash;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb", updatable = false)
    private Map<String, String> input;

    // The Project's context the job was asked with; part of its input hash.
    @Column(nullable = false, length = 2000, updatable = false)
    private String context = "";

    // The version of the pair's glossary the job was asked with; part of its input hash.
    @Column(name = "glossary_version", nullable = false, length = 64, updatable = false)
    private String glossaryVersion = "";

    // Whether the translation used that glossary: "applied", a reason it did not, or nothing.
    @Column(name = "glossary_outcome", length = 40)
    private String glossaryOutcome;

    // How many of the job's texts were translated without the glossary it asked for (V44,
    // ADR-0036 amended 2026-11-30); null without a glossary outcome, and for jobs before V44.
    @Column(name = "glossary_texts_without")
    private Integer glossaryTextsWithout;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, String> output;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "last_error", length = 100)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected TranslationJob() {
    }

    TranslationJob(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            String inputHash,
            Map<String, String> input,
            String context,
            String glossaryVersion,
            Instant createdAt
    ) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.changeId = changeId;
        this.releaseId = releaseId;
        this.sourceLanguage = sourceLanguage;
        this.targetLanguage = targetLanguage;
        this.inputHash = inputHash;
        this.input = new LinkedHashMap<>(input);
        this.context = context;
        this.glossaryVersion = glossaryVersion;
        this.status = Status.PENDING;
        this.attempts = 0;
        this.nextAttemptAt = createdAt;
        this.createdAt = createdAt;
    }

    void claim(Instant now) {
        this.status = Status.RUNNING;
        this.attempts++;
        this.claimedAt = now;
    }

    // True only for the worker holding the current claim.
    boolean isClaimedAt(Instant claim) {
        return status == Status.RUNNING && claim.equals(claimedAt);
    }

    /**
     * Records the translations, each with its source's code spans, placeholders, lowercase
     * hyphenated identifiers, and dotted names written as in the source (ADR-0040), whether DeepL
     * just answered or the cache did; the cache keeps DeepL's own answer. A placeholder a
     * translation lost is left so, and logged, and so are code spans that could not be paired.
     */
    void succeed(Map<String, String> translated, String glossaryOutcome, Integer textsWithout, Instant now) {
        Map<String, String> restored = new LinkedHashMap<>();
        translated.forEach((key, translation) -> {
            String source = input.get(key);
            restored.put(key, SourceForms.restore(source, translation));
            List<String> lost = SourceForms.lostPlaceholders(source, translation);
            if (!lost.isEmpty()) {
                log.warn("The {} translation of {} {} ({}) lost placeholder(s) {}; it is kept as DeepL wrote it.",
                        targetLanguage, releaseId != null ? "release" : "change", releaseId != null ? releaseId : changeId,
                        key, lost);
            }
            // Counts only: a span's text can be a whole sentence of the change.
            SourceForms.unpairedSpans(source, translation).ifPresent(unpaired -> log.warn(
                    "The {} translation of {} {} ({}) has {} translated code span(s) for {} lost; its spans are kept "
                            + "as DeepL wrote them.",
                    targetLanguage, releaseId != null ? "release" : "change", releaseId != null ? releaseId : changeId,
                    key, unpaired.translated(), unpaired.lost()));
        });
        this.status = Status.SUCCEEDED;
        this.output = restored;
        this.glossaryOutcome = glossaryOutcome;
        this.glossaryTextsWithout = glossaryOutcome == null ? null : textsWithout;
        this.lastError = null;
        this.completedAt = now;
    }

    void retryLater(String error, Instant nextAttemptAt) {
        this.status = Status.PENDING;
        this.lastError = error;
        this.nextAttemptAt = nextAttemptAt;
    }

    void fail(String error, Instant now) {
        fail(error, null, null, now);
    }

    void fail(String error, String glossaryOutcome, Integer textsWithout, Instant now) {
        this.glossaryOutcome = glossaryOutcome;
        this.glossaryTextsWithout = glossaryOutcome == null ? null : textsWithout;
        this.status = Status.FAILED;
        this.lastError = error;
        this.completedAt = now;
    }

    /** A failed job starts over with a fresh budget of attempts. */
    void restart(Instant now) {
        if (status != Status.FAILED) {
            return;
        }
        this.status = Status.PENDING;
        this.attempts = 0;
        this.nextAttemptAt = now;
        this.completedAt = null;
    }

    /**
     * A person's retry of a translation made without the glossary it asked for: it is made
     * again, with the glossary if DeepL now holds it.
     */
    void restartForGlossary(Instant now) {
        if (status != Status.SUCCEEDED || glossaryOutcome == null || glossaryOutcome.equals(GlossaryUse.APPLIED_OUTCOME)
                || glossaryOutcome.equals(GlossaryUse.UNSUPPORTED)) {
            return;
        }
        this.status = Status.PENDING;
        this.output = null;
        this.glossaryOutcome = null;
        this.glossaryTextsWithout = null;
        this.attempts = 0;
        this.nextAttemptAt = now;
        this.completedAt = null;
    }

    /**
     * Where the job stands, and its translations once it succeeded. An earlier version may have
     * recorded them before ReleaseFlow restored all it does now, so they are restored as they are
     * read (ADR-0040, amended 2026-12-26); the row keeps what was recorded.
     */
    TranslationState state() {
        return switch (status) {
            case SUCCEEDED -> TranslationState.ready(restoredOutput(), glossaryUse());
            case FAILED -> TranslationState.failed(glossaryUse());
            case PENDING, RUNNING -> TranslationState.pending(glossaryVersion.isEmpty() ? GlossaryUse.NONE : GlossaryUse.PENDING);
        };
    }

    private Map<String, String> restoredOutput() {
        Map<String, String> restored = new LinkedHashMap<>(output);
        restored.replaceAll((key, translation) -> SourceForms.restore(input.get(key), translation));
        return restored;
    }

    UUID getId() {
        return id;
    }

    UUID getOrganizationId() {
        return organizationId;
    }

    UUID getChangeId() {
        return changeId;
    }

    UUID getReleaseId() {
        return releaseId;
    }

    String getSourceLanguage() {
        return sourceLanguage;
    }

    String getTargetLanguage() {
        return targetLanguage;
    }

    Map<String, String> getInput() {
        return Map.copyOf(input);
    }

    Instant getCompletedAt() {
        return completedAt;
    }

    /** What the job did with the glossary, as its state says it. */
    GlossaryUse glossaryUse() {
        return GlossaryUse.fromOutcome(glossaryOutcome, input.size(), glossaryTextsWithout);
    }

    /**
     * Whether a person's retry starts this job again: a failed one, or one translated without the
     * glossary it asked for, unless the pair has no glossary at DeepL. {@link #restart} and
     * {@link #restartForGlossary} do exactly this.
     */
    boolean restartsOnRetry() {
        return status == Status.FAILED || (status == Status.SUCCEEDED && glossaryOutcome != null
                && !glossaryOutcome.equals(GlossaryUse.APPLIED_OUTCOME) && !glossaryOutcome.equals(GlossaryUse.UNSUPPORTED));
    }

    String getContext() {
        return context;
    }

    String getGlossaryVersion() {
        return glossaryVersion;
    }

    Status getStatus() {
        return status;
    }

    int getAttempts() {
        return attempts;
    }

    Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    String getLastError() {
        return lastError;
    }

    enum Status {
        PENDING,
        RUNNING,
        SUCCEEDED,
        FAILED
    }
}
