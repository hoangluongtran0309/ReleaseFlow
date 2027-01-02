package com.hoangluongtran0309.releaseflow.translation;

import com.hoangluongtran0309.releaseflow.project.ProjectService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Translations of change content, and of a release's own summary, one job per change or
 * release, target language, and input. The Project's context (ADR-0035) and the version of
 * the pair's glossary (ADR-0036) are part of the input, so editing either translates again
 * at the next approval, and unchanged input is never sent twice. A job that asks for a
 * glossary DeepL does not hold yet wants it synced. It only reads and writes the database
 * and never calls a provider, so it is safe inside the transaction that approves a release:
 * the workers pick new jobs and syncs up after commit.
 */
@Service
public class TranslationService {

    static final String DISABLED = "translation_disabled";

    private final TranslationJobRepository jobRepository;
    private final TranslationCacheRepository cacheRepository;
    private final TranslationProvider provider;
    private final ProjectService projectService;
    private final GlossaryService glossaryService;
    private final GlossarySyncRepository syncRepository;
    private final Clock clock;

    TranslationService(
            TranslationJobRepository jobRepository,
            TranslationCacheRepository cacheRepository,
            TranslationProvider provider,
            ProjectService projectService,
            GlossaryService glossaryService,
            GlossarySyncRepository syncRepository,
            Clock clock
    ) {
        this.jobRepository = jobRepository;
        this.cacheRepository = cacheRepository;
        this.provider = provider;
        this.projectService = projectService;
        this.glossaryService = glossaryService;
        this.syncRepository = syncRepository;
        this.clock = clock;
    }

    public boolean isEnabled() {
        return provider.isEnabled();
    }

    /**
     * What finds the words translations from {@code sourceLanguage} into {@code targetLanguage}
     * may have left in another language (#112; ADR-0036, amended 2026-12-22), with the pair's
     * glossary as it is now; empty when such translations are not checked: no provider, the same
     * language, or a target other than Vietnamese. Only the database is read.
     */
    @Transactional(readOnly = true)
    public Optional<ForeignWords> foreignWords(UUID organizationId, String sourceLanguage, String targetLanguage) {
        if (!isEnabled() || !ForeignWords.checks(targetLanguage)
                || TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            return Optional.empty();
        }
        return Optional.of(new ForeignWords(glossaryService.glossaryTerms(organizationId, sourceLanguage, targetLanguage)));
    }

    /**
     * The change's texts in the target language, creating the job that translates them
     * when there is none yet. Texts already in the target language, or all blank, are
     * ready at once; texts all found in the cache make a job that has already succeeded.
     */
    @Transactional
    public TranslationState ensure(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return ensure(new Subject(organizationId, projectId, changeId, null), sourceLanguage, targetLanguage, texts);
    }

    /**
     * A release's own texts, its summary, in the target language: the same queue, cache,
     * and retries as a change's content.
     */
    @Transactional
    public TranslationState ensureForRelease(
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return ensure(new Subject(organizationId, projectId, null, releaseId), sourceLanguage, targetLanguage, texts);
    }

    /**
     * Starts the failed translation of these texts over, then reports where it stands. A
     * translation made without the glossary it asked for is made again, and a failed sync
     * of the pair's glossary starts over. Anything else is left alone, and so is everything
     * while no provider is configured to translate.
     */
    @Transactional
    public TranslationState retry(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return retry(new Subject(organizationId, projectId, changeId, null), sourceLanguage, targetLanguage, texts);
    }

    /** {@link #retry} for a release's own texts. */
    @Transactional
    public TranslationState retryForRelease(
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return retry(new Subject(organizationId, projectId, null, releaseId), sourceLanguage, targetLanguage, texts);
    }

    /**
     * A change's texts as a published note of its release was written in the target language
     * (ADR-0046, amended 2026-11-20). The job read is the change's latest that succeeded into
     * the language by {@code publishedAt}; each text is looked up by itself in the cache, under
     * that job's context and glossary version, then under none, and repaired. Nothing is
     * written and no provider is called.
     */
    @Transactional(readOnly = true)
    public PublishedTranslation published(
            UUID organizationId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts,
            Instant publishedAt
    ) {
        return published(organizationId, sourceLanguage, targetLanguage, texts, () -> jobRepository
                .findFirstByOrganizationIdAndChangeIdAndTargetLanguageAndStatusAndCompletedAtLessThanEqualOrderByCompletedAtDesc(
                        organizationId, changeId, targetLanguage, TranslationJob.Status.SUCCEEDED, publishedAt));
    }

    /** {@link #published} for a release's own texts, its summary. */
    @Transactional(readOnly = true)
    public PublishedTranslation publishedForRelease(
            UUID organizationId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts,
            Instant publishedAt
    ) {
        return published(organizationId, sourceLanguage, targetLanguage, texts, () -> jobRepository
                .findFirstByOrganizationIdAndReleaseIdAndTargetLanguageAndStatusAndCompletedAtLessThanEqualOrderByCompletedAtDesc(
                        organizationId, releaseId, targetLanguage, TranslationJob.Status.SUCCEEDED, publishedAt));
    }

    private PublishedTranslation published(
            UUID organizationId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts,
            Supplier<Optional<TranslationJob>> jobOf
    ) {
        Map<String, String> input = TranslationTexts.nonBlank(texts);
        if (input.isEmpty() || TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            return new PublishedTranslation(texts, Set.of(), Set.of(), GlossaryUse.NONE);
        }
        Optional<TranslationJob> job = jobOf.get();
        String context = job.map(TranslationJob::getContext).orElse(null);
        String version = job.map(TranslationJob::getGlossaryVersion).orElse(null);
        Map<String, String> answers = job.isEmpty() ? Map.of()
                : cacheRepository.answers(organizationId, sourceLanguage, targetLanguage, input.values(),
                        context, version, true).texts();
        Map<String, String> merged = new LinkedHashMap<>(texts);
        Set<String> missing = new LinkedHashSet<>();
        for (Map.Entry<String, String> text : input.entrySet()) {
            String answer = answers.get(text.getValue());
            if (answer == null) {
                missing.add(text.getKey());
            } else {
                merged.put(text.getKey(), SourceForms.restore(text.getValue(), answer));
            }
        }
        GlossaryUse glossary = job.filter(found -> !answers.isEmpty()).map(TranslationJob::glossaryUse)
                .orElse(GlossaryUse.NONE);
        return new PublishedTranslation(merged, missing, MissingTranslation.find(input, answers, sourceLanguage,
                targetLanguage, context, version), glossary);
    }

    /**
     * The stored translation of each of these texts, by its subject's ID and then its key, read as
     * {@link #published} reads a published note's (ADR-0049, amended 2027-01-01): under the context
     * and glossary version of its subject's latest job that succeeded, by {@code completedBy} when
     * one is given, then under none. Subjects are read together, so a release takes a few queries
     * however many changes it has. A text with no answer, or already in the target language, is left
     * out; nothing is written and no provider is called.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Map<String, StoredAnswer>> stored(
            UUID organizationId,
            List<TranslatedSubject> subjects,
            String targetLanguage,
            Instant completedBy
    ) {
        Instant by = completedBy == null ? now() : completedBy;
        Map<UUID, TranslationJobRepository.Asked> jobs = new HashMap<>();
        List<UUID> changeIds = subjects.stream().map(TranslatedSubject::changeId).filter(Objects::nonNull).toList();
        List<UUID> releaseIds = subjects.stream().map(TranslatedSubject::releaseId).filter(Objects::nonNull).toList();
        // Newest first, so the first of each subject is its latest.
        if (!changeIds.isEmpty()) {
            jobRepository.askedForChanges(organizationId, changeIds, targetLanguage, by)
                    .forEach(job -> jobs.putIfAbsent(job.getSubjectId(), job));
        }
        if (!releaseIds.isEmpty()) {
            jobRepository.askedForReleases(organizationId, releaseIds, targetLanguage, by)
                    .forEach(job -> jobs.putIfAbsent(job.getSubjectId(), job));
        }
        Map<AnswerKey, Set<String>> wanted = new LinkedHashMap<>();
        Map<UUID, AnswerKey> keys = new HashMap<>();
        for (TranslatedSubject subject : subjects) {
            TranslationJobRepository.Asked job = jobs.get(subject.id());
            if (job == null || TranslationTexts.sameLanguage(subject.sourceLanguage(), targetLanguage)) {
                continue;
            }
            AnswerKey key = new AnswerKey(subject.sourceLanguage(), job.getContext(), job.getGlossaryVersion());
            keys.put(subject.id(), key);
            wanted.computeIfAbsent(key, ignored -> new LinkedHashSet<>())
                    .addAll(TranslationTexts.nonBlank(subject.texts()).values());
        }
        Map<AnswerKey, Map<String, String>> answers = new HashMap<>();
        wanted.forEach((key, texts) -> answers.put(key, cacheRepository.answers(organizationId, key.sourceLanguage(),
                targetLanguage, texts, key.context(), key.glossaryVersion(), true).texts()));
        Map<UUID, Map<String, StoredAnswer>> stored = new HashMap<>();
        for (TranslatedSubject subject : subjects) {
            Map<String, String> found = answers.getOrDefault(keys.get(subject.id()), Map.of());
            Map<String, StoredAnswer> bySubject = new HashMap<>();
            TranslationTexts.nonBlank(subject.texts()).forEach((key, text) -> {
                String answer = found.get(text);
                if (answer != null) {
                    bySubject.put(key, new StoredAnswer(answer, SourceForms.restore(text, answer)));
                }
            });
            stored.put(subject.id(), bySubject);
        }
        return stored;
    }

    /** Whether a text in one language needs no translation into the other, as {@code vi} into {@code vi-VN}. */
    public static boolean sameLanguage(String first, String second) {
        return TranslationTexts.sameLanguage(first, second);
    }

    /**
     * Distinct uncached texts a new job for this input would send (ADR-0047).
     */
    @Transactional(readOnly = true)
    public Set<MissingTranslation> textsToSend(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return textsToSend(new Subject(organizationId, projectId, changeId, null), sourceLanguage, targetLanguage,
                texts);
    }

    /** {@link #textsToSend} for a release's own texts, its summary. */
    @Transactional(readOnly = true)
    public Set<MissingTranslation> textsToSendForRelease(
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return textsToSend(new Subject(organizationId, projectId, null, releaseId), sourceLanguage, targetLanguage,
                texts);
    }

    /**
     * Distinct texts a person's retry of these texts would send (ADR-0036, amended 2026-11-30):
     * the uncached texts of a job the retry starts again, which asks for the glossary again, or
     * of the job it would create. Nothing is written and nothing is sent.
     */
    @Transactional(readOnly = true)
    public Set<MissingTranslation> textsToRetry(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return textsToRetry(new Subject(organizationId, projectId, changeId, null), sourceLanguage, targetLanguage, texts);
    }

    /** {@link #textsToRetry} for a release's own texts, its summary. */
    @Transactional(readOnly = true)
    public Set<MissingTranslation> textsToRetryForRelease(
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return textsToRetry(new Subject(organizationId, projectId, null, releaseId), sourceLanguage, targetLanguage,
                texts);
    }

    /**
     * A change's texts as they translate today, for translating a published note again
     * (ADR-0046, amended 2026-12-13): under the Project's context and the pair's glossary
     * version as they are now. Nothing is written and no provider is called.
     */
    @Transactional(readOnly = true)
    public CurrentTranslation current(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return current(new Subject(organizationId, projectId, changeId, null), sourceLanguage, targetLanguage, texts);
    }

    /** {@link #current} for a release's own texts, its summary. */
    @Transactional(readOnly = true)
    public CurrentTranslation currentForRelease(
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return current(new Subject(organizationId, projectId, null, releaseId), sourceLanguage, targetLanguage, texts);
    }

    /**
     * Translates these texts again as {@link #current} found them: a failed job is retried, as a
     * person's retry is, and otherwise the job for them is ensured. Only the database is touched;
     * the worker sends the texts after commit.
     */
    @Transactional
    public TranslationState translateAgain(
            UUID organizationId,
            UUID projectId,
            UUID changeId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return translateAgain(new Subject(organizationId, projectId, changeId, null), sourceLanguage, targetLanguage,
                texts);
    }

    /** {@link #translateAgain} for a release's own texts, its summary. */
    @Transactional
    public TranslationState translateAgainForRelease(
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> texts
    ) {
        return translateAgain(new Subject(organizationId, projectId, null, releaseId), sourceLanguage, targetLanguage,
                texts);
    }

    private CurrentTranslation current(Subject subject, String sourceLanguage, String targetLanguage,
                                       Map<String, String> texts) {
        Map<String, String> input = TranslationTexts.nonBlank(texts);
        if (input.isEmpty() || TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            return new CurrentTranslation(texts, Set.of(), Set.of(), Set.of(), CurrentTranslation.Job.NONE,
                    GlossaryUse.NONE);
        }
        String context = projectService.context(subject.organizationId(), subject.projectId());
        String version = glossaryVersion(subject.organizationId(), sourceLanguage, targetLanguage);
        Optional<TranslationJob> job = find(subject, targetLanguage,
                TranslationTexts.inputHash(sourceLanguage, input, context, version));
        if (job.isPresent() && job.get().getStatus() == TranslationJob.Status.SUCCEEDED) {
            // The job made for exactly these texts says what it did with the glossary.
            return new CurrentTranslation(merge(texts, job.get().state()).texts(), Set.of(), Set.of(), Set.of(),
                    CurrentTranslation.Job.SUCCEEDED, job.get().glossaryUse());
        }
        Optional<GlossarySync> stopped = stoppedSync(subject.organizationId(), sourceLanguage, targetLanguage, version);
        var answers = cacheRepository.answers(subject.organizationId(), sourceLanguage, targetLanguage, input.values(),
                context, version, stopped.isPresent());
        Map<String, String> merged = new LinkedHashMap<>(texts);
        Set<String> missing = new LinkedHashSet<>();
        int without = 0;
        for (Map.Entry<String, String> text : input.entrySet()) {
            String answer = answers.texts().get(text.getValue());
            if (answer == null) {
                missing.add(text.getKey());
                continue;
            }
            merged.put(text.getKey(), SourceForms.restore(text.getValue(), answer));
            if (answers.withoutGlossary().contains(text.getValue())) {
                without++;
            }
        }
        CurrentTranslation.Job state = job.map(found -> found.getStatus() == TranslationJob.Status.FAILED
                ? CurrentTranslation.Job.FAILED : CurrentTranslation.Job.PENDING).orElse(CurrentTranslation.Job.NONE);
        Set<MissingTranslation> toSend = missing.isEmpty() ? Set.of() : switch (state) {
            case NONE -> textsToSend(subject, sourceLanguage, targetLanguage, texts);
            case FAILED -> textsToRetry(subject, sourceLanguage, targetLanguage, texts);
            case PENDING, SUCCEEDED -> Set.of();
        };
        return new CurrentTranslation(merged, missing, MissingTranslation.find(input, answers.texts(), sourceLanguage,
                targetLanguage, context, version), toSend, state,
                cachedGlossary(version, stopped, input.size(), without));
    }

    // Answers cached under the version used it; those found under none only where the sync stopped.
    private static GlossaryUse cachedGlossary(String version, Optional<GlossarySync> stopped, int texts, int without) {
        if (version.isEmpty()) {
            return GlossaryUse.NONE;
        }
        if (without == 0) {
            return new GlossaryUse(GlossaryUse.Status.APPLIED, null, texts, 0);
        }
        String reason = stopped.map(GlossarySync::getStatus).filter(GlossarySync.Status.UNSUPPORTED::equals).isPresent()
                ? GlossaryUse.UNSUPPORTED : GlossaryUse.SYNC_FAILED;
        return new GlossaryUse(GlossaryUse.Status.NOT_APPLIED, reason, texts, without);
    }

    private TranslationState translateAgain(Subject subject, String sourceLanguage, String targetLanguage,
                                            Map<String, String> texts) {
        return current(subject, sourceLanguage, targetLanguage, texts).job() == CurrentTranslation.Job.FAILED
                ? retry(subject, sourceLanguage, targetLanguage, texts)
                : ensure(subject, sourceLanguage, targetLanguage, texts);
    }

    // A failed or unsupported sync of this version stays so until a person retries.
    private Optional<GlossarySync> stoppedSync(UUID organizationId, String sourceLanguage, String targetLanguage,
                                               String version) {
        if (version.isEmpty()) {
            return Optional.empty();
        }
        return syncRepository.findById(new GlossarySync.Key(organizationId, TranslationTexts.primary(sourceLanguage),
                        TranslationTexts.primary(targetLanguage)))
                .filter(sync -> sync.getWantedVersion().equals(version))
                .filter(sync -> sync.getStatus() == GlossarySync.Status.FAILED
                        || sync.getStatus() == GlossarySync.Status.UNSUPPORTED);
    }

    private Set<MissingTranslation> textsToRetry(Subject subject, String sourceLanguage, String targetLanguage,
                                                 Map<String, String> texts) {
        Map<String, String> input = TranslationTexts.nonBlank(texts);
        if (!provider.isEnabled() || input.isEmpty() || TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            return Set.of();
        }
        String context = projectService.context(subject.organizationId(), subject.projectId());
        String version = glossaryVersion(subject.organizationId(), sourceLanguage, targetLanguage);
        Optional<TranslationJob> job = find(subject, targetLanguage,
                TranslationTexts.inputHash(sourceLanguage, input, context, version));
        if (job.isEmpty()) {
            return textsToSend(subject, sourceLanguage, targetLanguage, texts);
        }
        if (!job.get().restartsOnRetry()) {
            return Set.of();
        }
        // The retry starts a failed sync again, so the texts are asked for with the glossary.
        var answers = cacheRepository.answers(subject.organizationId(), sourceLanguage, targetLanguage, input.values(),
                context, version, false);
        return MissingTranslation.find(input, answers.texts(), sourceLanguage, targetLanguage, context, version);
    }

    private Set<MissingTranslation> textsToSend(Subject subject, String sourceLanguage, String targetLanguage,
                                                Map<String, String> texts) {
        Map<String, String> input = TranslationTexts.nonBlank(texts);
        if (!provider.isEnabled() || input.isEmpty() || TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            return Set.of();
        }
        String context = projectService.context(subject.organizationId(), subject.projectId());
        String version = glossaryVersion(subject.organizationId(), sourceLanguage, targetLanguage);
        if (find(subject, targetLanguage, TranslationTexts.inputHash(sourceLanguage, input, context, version)).isPresent()) {
            return Set.of();
        }
        boolean withoutGlossary = stoppedSync(subject.organizationId(), sourceLanguage, targetLanguage, version)
                .isPresent();
        var answers = cacheRepository.answers(subject.organizationId(), sourceLanguage, targetLanguage, input.values(),
                context, version, withoutGlossary);
        return MissingTranslation.find(input, answers.texts(), sourceLanguage, targetLanguage, context, version);
    }

    private TranslationState ensure(Subject subject, String sourceLanguage, String targetLanguage, Map<String, String> texts) {
        Map<String, String> input = TranslationTexts.nonBlank(texts);
        if (input.isEmpty() || TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            return TranslationState.ready(texts);
        }
        String context = projectService.context(subject.organizationId(), subject.projectId());
        String version = glossaryVersion(subject.organizationId(), sourceLanguage, targetLanguage);
        String hash = TranslationTexts.inputHash(sourceLanguage, input, context, version);
        TranslationJob job = find(subject, targetLanguage, hash)
                .orElseGet(() -> jobRepository.saveAndFlush(
                        newJob(subject, sourceLanguage, targetLanguage, hash, input, context, version)));
        if (!version.isEmpty() && job.getStatus() == TranslationJob.Status.PENDING) {
            want(subject.organizationId(), sourceLanguage, targetLanguage, version);
        }
        return merge(texts, job.state());
    }

    // Without a provider nothing is translated, so nothing asks for a glossary either.
    private String glossaryVersion(UUID organizationId, String sourceLanguage, String targetLanguage) {
        if (!provider.isEnabled()) {
            return "";
        }
        return glossaryService.dictionary(organizationId, sourceLanguage, targetLanguage).version();
    }

    // The pair's sync row is locked, so a sync finishing meanwhile sees what was wanted.
    private void want(UUID organizationId, String sourceLanguage, String targetLanguage, String version) {
        String source = TranslationTexts.primary(sourceLanguage);
        String target = TranslationTexts.primary(targetLanguage);
        Instant now = now();
        syncRepository.insertIfMissing(organizationId, source, target, version, now);
        syncRepository.lock(organizationId, source, target).ifPresent(sync -> {
            sync.want(version, now);
            syncRepository.flush();
        });
    }

    private TranslationState retry(Subject subject, String sourceLanguage, String targetLanguage, Map<String, String> texts) {
        Map<String, String> input = TranslationTexts.nonBlank(texts);
        if (provider.isEnabled() && !input.isEmpty() && !TranslationTexts.sameLanguage(sourceLanguage, targetLanguage)) {
            String context = projectService.context(subject.organizationId(), subject.projectId());
            String version = glossaryVersion(subject.organizationId(), sourceLanguage, targetLanguage);
            if (!version.isEmpty()) {
                syncRepository.lock(subject.organizationId(), TranslationTexts.primary(sourceLanguage),
                        TranslationTexts.primary(targetLanguage)).ifPresent(sync -> sync.restartIfFailed(now()));
            }
            find(subject, targetLanguage, TranslationTexts.inputHash(sourceLanguage, input, context, version))
                    .filter(job -> job.getOrganizationId().equals(subject.organizationId()))
                    .ifPresent(job -> {
                        job.restart(now());
                        job.restartForGlossary(now());
                        jobRepository.flush();
                    });
        }
        return ensure(subject, sourceLanguage, targetLanguage, texts);
    }

    private Optional<TranslationJob> find(Subject subject, String targetLanguage, String hash) {
        return subject.changeId() != null
                ? jobRepository.findByChangeIdAndTargetLanguageAndInputHash(subject.changeId(), targetLanguage, hash)
                : jobRepository.findByReleaseIdAndTargetLanguageAndInputHash(subject.releaseId(), targetLanguage, hash);
    }

    private TranslationJob newJob(
            Subject subject,
            String sourceLanguage,
            String targetLanguage,
            String hash,
            Map<String, String> input,
            String context,
            String version
    ) {
        Instant now = now();
        TranslationJob job = new TranslationJob(
                subject.organizationId(), subject.projectId(), subject.changeId(), subject.releaseId(),
                sourceLanguage, targetLanguage, hash, input, context, version, now
        );
        Optional<Map<String, String>> cached = cached(subject.organizationId(), sourceLanguage, targetLanguage, input,
                context, version);
        if (cached.isPresent()) {
            // Texts are cached under the glossary version they were translated with.
            job.succeed(cached.get(), version.isEmpty() ? null : GlossaryUse.APPLIED_OUTCOME, 0, now);
        } else if (!provider.isEnabled()) {
            job.fail(DISABLED, now);
        }
        return job;
    }

    // Every text translated before, or nothing.
    private Optional<Map<String, String>> cached(
            UUID organizationId,
            String sourceLanguage,
            String targetLanguage,
            Map<String, String> input,
            String context,
            String version
    ) {
        Map<String, String> answers = cacheRepository.answers(organizationId, sourceLanguage, targetLanguage,
                input.values(), context, version, false).texts();
        Map<String, String> translated = new LinkedHashMap<>();
        for (Map.Entry<String, String> text : input.entrySet()) {
            String hit = answers.get(text.getValue());
            if (hit == null) {
                return Optional.empty();
            }
            translated.put(text.getKey(), hit);
        }
        return Optional.of(translated);
    }

    // The given texts with each translated one replaced; blank texts stay as they were.
    private static TranslationState merge(Map<String, String> texts, TranslationState state) {
        if (!state.ready()) {
            return state;
        }
        Map<String, String> merged = new LinkedHashMap<>(texts);
        merged.replaceAll((key, value) -> state.texts().getOrDefault(key, value));
        return TranslationState.ready(merged, state.glossary());
    }

    // What a cached answer is found by, beside its text.
    private record AnswerKey(String sourceLanguage, String context, String glossaryVersion) {
    }

    // What a job translates: one change's content, or one release's own texts.
    private record Subject(UUID organizationId, UUID projectId, UUID changeId, UUID releaseId) {
    }

    // PostgreSQL keeps microseconds, so a time must survive a round trip unchanged.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
