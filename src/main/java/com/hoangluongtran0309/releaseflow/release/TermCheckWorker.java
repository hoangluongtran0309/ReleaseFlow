package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.change.AiAnswer;
import com.hoangluongtran0309.releaseflow.change.AiRequestException;
import com.hoangluongtran0309.releaseflow.change.AiUsage;
import com.hoangluongtran0309.releaseflow.change.ConfiguredAi;
import com.hoangluongtran0309.releaseflow.translation.GlossaryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Sends each term check's one request (ADR-0049). A claim and a result are each written in a short
 * transaction, and the AI is called between them. Nothing is asked twice: a failure, and a check
 * whose worker stopped, which may have been billed, end as failed, and a person may ask again.
 */
@Component
class TermCheckWorker {

    /**
     * How long a check may take when classification may take less. It reads a whole release, and its
     * answer, mostly reasoning, is billed whether or not it arrives in time (ADR-0049, amended
     * 2027-01-02).
     */
    static final Duration SHORTEST_LIMIT = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(TermCheckWorker.class);

    private final ReleaseTermCheckRepository checkRepository;
    private final TermCheckService checkService;
    private final GlossaryService glossaryService;
    private final ConfiguredAi ai;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final boolean enabled;

    TermCheckWorker(
            ReleaseTermCheckRepository checkRepository,
            TermCheckService checkService,
            GlossaryService glossaryService,
            ConfiguredAi ai,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            Clock clock,
            @Value("${releaseflow.term-check.worker-enabled:true}") boolean enabled
    ) {
        this.checkRepository = checkRepository;
        this.checkService = checkService;
        this.glossaryService = glossaryService;
        this.ai = ai;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "PT2S")
    void processPendingChecks() {
        if (!enabled) {
            return;
        }
        try {
            while (processOne()) {
                // Keep draining pending checks before sleeping again.
            }
        } catch (RuntimeException exception) {
            log.error("Checking terms stopped unexpectedly; it resumes on the next tick.", exception);
        }
    }

    /**
     * Works at most one pending check.
     *
     * @return whether a check was claimed
     */
    boolean processOne() {
        Instant now = now();
        closeStalled(now);
        Optional<ConfiguredAi.Model> model = ai.model();
        if (model.isEmpty()) {
            return false;
        }
        Optional<ReleaseTermCheck> claimed = transactionTemplate.execute(status ->
                checkRepository.lockNextPending().map(check -> {
                    check.claim(model.get(), now);
                    return check;
                }));
        if (claimed.isEmpty()) {
            return false;
        }
        work(claimed.get(), now);
        return true;
    }

    private void closeStalled(Instant now) {
        // Twice, because a request whose temperature is refused is sent a second time (ADR-0039).
        Instant staleBefore = now.minus(limit(ai.timeout()).multipliedBy(2).plusMinutes(1));
        transactionTemplate.executeWithoutResult(status -> {
            checkRepository.lockStalled(staleBefore).forEach(check -> stalled(check, now));
            if (ai.model().isEmpty()) {
                // No provider is left to send it to, and it is not kept for one configured later:
                // the administrator asked about the provider the page named.
                checkRepository.lockAllPending().forEach(check -> stalled(check, now));
            }
        });
    }

    /** Five minutes, or the deployment's own limit for an AI request when that is longer. */
    static Duration limit(Duration aiTimeout) {
        return aiTimeout.compareTo(SHORTEST_LIMIT) > 0 ? aiTimeout : SHORTEST_LIMIT;
    }

    private static void stalled(ReleaseTermCheck check, Instant now) {
        check.fail(ReleaseTermCheck.Failure.STALLED, null, null, now);
        log.warn("Term check {} of release {} stopped before its answer was recorded; it is not asked again.",
                check.getId(), check.getReleaseId());
    }

    private void work(ReleaseTermCheck check, Instant claimedAt) {
        Optional<TermCheckService.Prepared> prepared = checkService.prepare(check);
        if (prepared.isEmpty()) {
            fail(check, claimedAt, ReleaseTermCheck.Failure.TEXTS_CHANGED, null, null);
            return;
        }
        AiAnswer answer;
        try {
            answer = ai.ask(prepared.get().request(), limit(ai.timeout()));
        } catch (AiRequestException exception) {
            fail(check, claimedAt, failure(exception.reason()), exception.httpStatus(), exception.usage());
            return;
        }
        TermCheckTexts texts = prepared.get().texts();
        Map<String, String> glossary = glossaryService.entries(check.getOrganizationId(), texts.sourceLanguage(),
                texts.targetLanguage());
        Optional<TermCheckAnswer.Result> result = TermCheckAnswer.read(answer.content(), texts.texts(),
                texts.sourceLanguage(), glossary, objectMapper);
        if (result.isEmpty()) {
            fail(check, claimedAt, ReleaseTermCheck.Failure.INVALID, null, answer.usage());
            return;
        }
        finish(check.getId(), claimedAt, (held, now) -> held.succeed(result.get(), answer.usage(), now));
    }

    private void fail(ReleaseTermCheck check, Instant claimedAt, ReleaseTermCheck.Failure code, Integer httpStatus,
                      AiUsage usage) {
        log.warn("Term check {} of release {} failed: {}{}", check.getId(), check.getReleaseId(), code,
                httpStatus == null ? "" : " " + httpStatus);
        finish(check.getId(), claimedAt, (held, now) -> held.fail(code, httpStatus, usage, now));
    }

    // Written only while this worker still holds the claim.
    private void finish(UUID checkId, Instant claimedAt, BiConsumer<ReleaseTermCheck, Instant> outcome) {
        transactionTemplate.executeWithoutResult(status -> checkRepository.lockById(checkId)
                .filter(check -> check.isClaimedAt(claimedAt))
                .ifPresent(check -> outcome.accept(check, now())));
    }

    static ReleaseTermCheck.Failure failure(AiRequestException.Reason reason) {
        return switch (reason) {
            case HTTP_STATUS -> ReleaseTermCheck.Failure.HTTP_STATUS;
            case TIMEOUT -> ReleaseTermCheck.Failure.TIMEOUT;
            case UNREACHABLE -> ReleaseTermCheck.Failure.UNREACHABLE;
            case REFUSED -> ReleaseTermCheck.Failure.REFUSED;
            case INCOMPLETE -> ReleaseTermCheck.Failure.INCOMPLETE;
            case UNREADABLE -> ReleaseTermCheck.Failure.INVALID;
        };
    }

    // Microseconds, as PostgreSQL stores them, so a claim compares equal when read back.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
