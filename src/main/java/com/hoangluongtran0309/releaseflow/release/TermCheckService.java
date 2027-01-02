package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.change.AiRequest;
import com.hoangluongtran0309.releaseflow.change.ChangeInboxService;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.change.ConfiguredAi;
import com.hoangluongtran0309.releaseflow.translation.TranslationState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Term checks (ADR-0049): what one would send, asking for one, and the latest of each language.
 * A check is evidence for reviewers. It changes and blocks nothing, and only an administrator asks
 * for one. Only the database is touched here; {@link TermCheckWorker} sends the request.
 */
@Service
class TermCheckService {

    private static final Logger log = LoggerFactory.getLogger(TermCheckService.class);

    private final ReleaseRepository releaseRepository;
    private final ReleaseChangeRepository releaseChangeRepository;
    private final ChangeInboxService changeService;
    private final AudienceReleaseNoteRepository noteRepository;
    private final ReleaseNoteRevisionRepository revisionRepository;
    private final ReleaseLinkedIssueRepository linkedIssueRepository;
    private final ReleaseTermCheckRepository checkRepository;
    private final TermCheckTextChooser textChooser;
    private final ConfiguredAi ai;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int maxInputTokens;

    TermCheckService(
            ReleaseRepository releaseRepository,
            ReleaseChangeRepository releaseChangeRepository,
            ChangeInboxService changeService,
            AudienceReleaseNoteRepository noteRepository,
            ReleaseNoteRevisionRepository revisionRepository,
            ReleaseLinkedIssueRepository linkedIssueRepository,
            ReleaseTermCheckRepository checkRepository,
            TermCheckTextChooser textChooser,
            ConfiguredAi ai,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${releaseflow.term-check.max-input-tokens}") String maxInputTokens
    ) {
        this.releaseRepository = releaseRepository;
        this.releaseChangeRepository = releaseChangeRepository;
        this.changeService = changeService;
        this.noteRepository = noteRepository;
        this.revisionRepository = revisionRepository;
        this.linkedIssueRepository = linkedIssueRepository;
        this.checkRepository = checkRepository;
        this.textChooser = textChooser;
        this.ai = ai;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.maxInputTokens = maxInputTokens(maxInputTokens);
    }

    /** The cap on one check's estimate: a positive whole number, or ReleaseFlow does not start. */
    static int maxInputTokens(String value) {
        try {
            int tokens = Integer.parseInt(value.strip());
            if (tokens > 0) {
                return tokens;
            }
        } catch (NumberFormatException exception) {
            // Said below, as any other value that is not one.
        }
        throw new IllegalStateException("RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS must be a positive whole number.");
    }

    /** What a release's checks would send, without sending anything, and the latest of each language. */
    @Transactional(readOnly = true)
    TermChecksView view(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = releaseRepository.findByIdAndOrganizationIdAndProjectId(releaseId, organizationId, projectId)
                .orElseThrow(ReleaseNotFoundException::new);
        Optional<ConfiguredAi.Model> model = ai.model();
        List<TermChecksView.Language> languages = new ArrayList<>();
        if (checkable(release)) {
            Map<String, ReleaseTermCheck> latest = byLanguage(checkRepository.findLatest(releaseId, organizationId));
            Map<String, ReleaseTermCheck> results = byLanguage(
                    checkRepository.findLatestSucceeded(releaseId, organizationId));
            // With nobody to ask and nothing to show, there is nothing to read the notes for.
            if (model.isPresent() || !latest.isEmpty()) {
                Notes notes = notes(release);
                textChooser.languages(notes.changes(), notes.notes()).forEach(language ->
                        languages.add(language(notes, language, latest.get(language), results.get(language))));
            }
        }
        return new TermChecksView(
                model.map(configured -> configured.provider().getValue()).orElse(null),
                model.map(ConfiguredAi.Model::name).orElse(null),
                model.map(configured -> configured.provider().getLabel()).orElse(""),
                maxInputTokens,
                ConfiguredAi.MAX_OUTPUT_TOKENS,
                languages
        );
    }

    private static Map<String, ReleaseTermCheck> byLanguage(List<ReleaseTermCheck> checks) {
        return checks.stream().collect(Collectors.toMap(ReleaseTermCheck::getTargetLanguage, Function.identity()));
    }

    private TermChecksView.Language language(Notes notes, String language, ReleaseTermCheck latest,
                                             ReleaseTermCheck result) {
        if (!ready(notes, language)) {
            return new TermChecksView.Language(language, false, 0, 0, 0, List.of(), List.of(),
                    view(latest, null), view(result, null));
        }
        TermCheckTexts texts = choose(notes, language);
        AiRequest request = request(texts);
        String hash = hash(request);
        return new TermChecksView.Language(
                language,
                true,
                texts.texts().size(),
                texts.texts().isEmpty() ? 0 : TermCheckPrompt.estimatedTokens(request),
                texts.byTemplateOnly(),
                texts.leftOut(),
                texts.excludedNotes(),
                view(latest, hash),
                view(result, hash)
        );
    }

    /** @param hash of what a check would send now, or null when the notes aren't ready */
    private static TermCheckView view(ReleaseTermCheck check, String hash) {
        return check == null ? null : check.view(!check.getInputHash().equals(hash));
    }

    /**
     * Queues a check, once an administrator has read what it sends. An estimate that has grown since
     * is refused with the current one, and nothing is sent.
     */
    @Transactional
    void request(ReleaseFlowPrincipal person, UUID projectId, UUID releaseId, TermCheckRequest asked) {
        person.requireAdministrator();
        // The release's row is locked first, as everywhere (#119), so two asks run one after the other.
        Release release = releaseRepository
                .lockByIdAndOrganizationIdAndProjectId(releaseId, person.organizationId(), projectId)
                .orElseThrow(ReleaseNotFoundException::new);
        if (ai.model().isEmpty()) {
            throw TermCheckException.of(TermCheckException.Reason.UNAVAILABLE);
        }
        if (!checkable(release)) {
            throw new ReleaseStatusException("error.release_status_conflict.termChecks");
        }
        Notes notes = notes(release);
        String language = asked.getLanguage();
        if (!textChooser.languages(notes.changes(), notes.notes()).contains(language)) {
            throw TermCheckException.of(TermCheckException.Reason.LANGUAGE_INVALID);
        }
        if (!ready(notes, language)) {
            throw new TranslationsNotReadyException("error.translations_not_ready.termChecks");
        }
        if (checkRepository.findLatest(releaseId, person.organizationId()).stream()
                .anyMatch(check -> check.getTargetLanguage().equals(language) && check.isOpen())) {
            throw TermCheckException.of(TermCheckException.Reason.RUNNING);
        }
        TermCheckTexts texts = choose(notes, language);
        if (texts.texts().isEmpty()) {
            throw TermCheckException.of(TermCheckException.Reason.NOTHING_TO_CHECK);
        }
        AiRequest request = request(texts);
        int estimated = TermCheckPrompt.estimatedTokens(request);
        if (estimated > maxInputTokens) {
            throw TermCheckException.tooLarge(estimated, maxInputTokens);
        }
        if (estimated > asked.getEstimatedTokens()) {
            throw TermCheckException.grown(estimated);
        }
        if (texts.byTemplateOnly() > 0) {
            log.warn("The term check of release {} in {} sends {} text(s) its notes were not found to hold, though "
                    + "their templates print them.", releaseId, language, texts.byTemplateOnly());
        }
        checkRepository.saveAndFlush(new ReleaseTermCheck(release, texts, hash(request), estimated, person.userId(),
                person.displayName(), clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    /**
     * What a claimed check sends, built again from the translations as they are now, or nothing when
     * they are no longer those the administrator asked about.
     */
    @Transactional(readOnly = true)
    Optional<Prepared> prepare(ReleaseTermCheck check) {
        return releaseRepository.findByIdAndOrganizationIdAndProjectId(check.getReleaseId(), check.getOrganizationId(),
                        check.getProjectId())
                .filter(TermCheckService::checkable)
                .map(this::notes)
                .filter(notes -> textChooser.languages(notes.changes(), notes.notes()).contains(check.getTargetLanguage()))
                .filter(notes -> ready(notes, check.getTargetLanguage()))
                .map(notes -> choose(notes, check.getTargetLanguage()))
                .map(texts -> new Prepared(texts, request(texts)))
                .filter(prepared -> hash(prepared.request()).equals(check.getInputHash()));
    }

    record Prepared(TermCheckTexts texts, AiRequest request) {
    }

    private static boolean checkable(Release release) {
        return release.getStatus() == ReleaseStatus.APPROVED || release.getStatus() == ReleaseStatus.PUBLISHED;
    }

    private static boolean ready(Notes notes, String language) {
        return notes.notes().stream()
                .filter(note -> note.getLanguage().equals(language))
                .allMatch(note -> note.getTranslationStatus() == TranslationState.Status.READY);
    }

    private TermCheckTexts choose(Notes notes, String language) {
        return textChooser.choose(notes.release(), notes.changes(), notes.notes(), notes.latest(), notes.statuses(), language);
    }

    private AiRequest request(TermCheckTexts texts) {
        return TermCheckPrompt.request(texts.sourceLanguage(), texts.targetLanguage(), texts.texts(), objectMapper);
    }

    private static String hash(AiRequest request) {
        return RenderedNote.hash(request.user());
    }

    private Notes notes(Release release) {
        UUID organizationId = release.getOrganizationId();
        List<UUID> changeIds = releaseChangeRepository.findAllByReleaseIdAndOrganizationId(release.getId(), organizationId)
                .stream().map(ReleaseChange::getChangeId).toList();
        return new Notes(
                release,
                changeService.changes(organizationId, release.getProjectId(), changeIds),
                noteRepository.findAllByReleaseIdAndOrganizationIdOrderByAudienceNameAscAudienceCodeAscLanguageAsc(
                        release.getId(), organizationId),
                revisionRepository.findLatestByReleaseIdAndOrganizationId(release.getId(), organizationId),
                IssueStatuses.of(linkedIssueRepository.findAllByReleaseIdAndOrganizationId(release.getId(), organizationId))
        );
    }

    private record Notes(Release release, List<ChangeView> changes, List<AudienceReleaseNote> notes,
                         List<ReleaseNoteRevision> latest, IssueStatuses statuses) {
    }
}
