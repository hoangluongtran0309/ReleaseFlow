package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.OutputLanguageService;
import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.audience.AudienceService;
import com.hoangluongtran0309.releaseflow.audience.AudienceTemplateRenderException;
import com.hoangluongtran0309.releaseflow.audience.AudienceView;
import com.hoangluongtran0309.releaseflow.audience.ReleaseLanguageService;
import com.hoangluongtran0309.releaseflow.audience.ReleaseLinks;
import com.hoangluongtran0309.releaseflow.automation.PublicationActionPreview;
import com.hoangluongtran0309.releaseflow.change.ChangeExcludedException;
import com.hoangluongtran0309.releaseflow.change.ChangeReviewDecision;
import com.hoangluongtran0309.releaseflow.change.ChangeReviewHistory;
import com.hoangluongtran0309.releaseflow.change.ReviewOrigin;
import com.hoangluongtran0309.releaseflow.change.ChangeExclusionRequest;
import com.hoangluongtran0309.releaseflow.change.ChangeExclusionService;
import com.hoangluongtran0309.releaseflow.change.ChangeFoldingService;
import com.hoangluongtran0309.releaseflow.change.ChangePlacement;
import com.hoangluongtran0309.releaseflow.change.ChangePlacements;
import com.hoangluongtran0309.releaseflow.change.ChangeProcessingException;
import com.hoangluongtran0309.releaseflow.change.ChangeInboxService;
import com.hoangluongtran0309.releaseflow.change.ChangeNotFoundException;
import com.hoangluongtran0309.releaseflow.change.ChangeReviewRequest;
import com.hoangluongtran0309.releaseflow.change.ChangeReviewService;
import com.hoangluongtran0309.releaseflow.change.ChangeSummaryRequest;
import com.hoangluongtran0309.releaseflow.change.ChangeSummaryService;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.change.InvalidChangeReviewException;
import com.hoangluongtran0309.releaseflow.change.MissingNarrative;
import com.hoangluongtran0309.releaseflow.change.MissingNarratives;
import com.hoangluongtran0309.releaseflow.jira.LinkedIssue;
import com.hoangluongtran0309.releaseflow.project.ProjectService;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import com.hoangluongtran0309.releaseflow.translation.TranslationFinished;
import com.hoangluongtran0309.releaseflow.translation.TranslationState;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Releases of a Project's changes, from draft through review and approval to publication.
 * Every operation is scoped by Organization and Project; a change belongs to at most one
 * release, and a published release never changes again. Approval writes one note per
 * audience and release note language; publication waits until every note is ready and
 * freezes them.
 */
@Service
// Public only for the counts the workspace overview reads; everything else stays
// package-private, and the class is still reached through its own controllers.
public class ReleaseService {

    private static final String VERSION_CONSTRAINT = "releases_project_version_unique";
    private static final String CHANGE_UNIQUE_CONSTRAINT = "release_changes_change_unique";
    private static final String CHANGE_NOT_EXCLUDED_TRIGGER = "release_changes_change_not_excluded";
    private static final TypeReference<List<ReleaseNoteSection>> SECTIONS = new TypeReference<>() {
    };

    private final ProjectService projectService;
    private final ChangeInboxService changeService;
    private final ChangeReviewService changeReviewService;
    private final ChangeReviewHistory changeReviewHistory;
    private final ChangeSummaryService changeSummaryService;
    private final AudienceService audienceService;
    private final ReleaseLanguageService releaseLanguageService;
    private final ReleaseNoteWriter noteWriter;
    private final ReleaseLinkBuilder linkBuilder;
    private final OutputLanguageService outputLanguageService;
    private final ReleaseRepository releaseRepository;
    private final ReleaseChangeRepository releaseChangeRepository;
    private final ReleaseChangeReviewRepository reviewRepository;
    private final AudienceReleaseNoteRepository noteRepository;
    private final ReleaseNoteRevisions noteRevisions;
    private final PublicationActionPreview publicationPreview;
    private final LegacyReleaseNoteRepository legacyNoteRepository;
    private final ReleaseLinkedIssueRepository linkedIssueRepository;
    private final LinkedIssueReadRepository linkedIssueReadRepository;
    private final ReleaseFoldDecisionRepository foldDecisionRepository;
    private final MissingNarratives missingNarratives;
    private final ChangeFoldingService changeFoldingService;
    private final ChangePlacements changePlacements;
    private final ChangeExclusionService changeExclusionService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ReleaseService(
            ProjectService projectService,
            ChangeInboxService changeService,
            ChangeReviewService changeReviewService,
            ChangeReviewHistory changeReviewHistory,
            ChangeSummaryService changeSummaryService,
            AudienceService audienceService,
            ReleaseLanguageService releaseLanguageService,
            ReleaseNoteWriter noteWriter,
            ReleaseLinkBuilder linkBuilder,
            OutputLanguageService outputLanguageService,
            ReleaseRepository releaseRepository,
            ReleaseChangeRepository releaseChangeRepository,
            ReleaseChangeReviewRepository reviewRepository,
            AudienceReleaseNoteRepository noteRepository,
            ReleaseNoteRevisions noteRevisions,
            PublicationActionPreview publicationPreview,
            LegacyReleaseNoteRepository legacyNoteRepository,
            ReleaseLinkedIssueRepository linkedIssueRepository,
            LinkedIssueReadRepository linkedIssueReadRepository,
            ReleaseFoldDecisionRepository foldDecisionRepository,
            MissingNarratives missingNarratives,
            ChangeFoldingService changeFoldingService,
            ChangePlacements changePlacements,
            ChangeExclusionService changeExclusionService,
            ObjectMapper objectMapper,
            ApplicationEventPublisher events,
            Clock clock
    ) {
        this.projectService = projectService;
        this.changeService = changeService;
        this.changeReviewService = changeReviewService;
        this.changeReviewHistory = changeReviewHistory;
        this.changeSummaryService = changeSummaryService;
        this.audienceService = audienceService;
        this.releaseLanguageService = releaseLanguageService;
        this.noteWriter = noteWriter;
        this.linkBuilder = linkBuilder;
        this.outputLanguageService = outputLanguageService;
        this.releaseRepository = releaseRepository;
        this.releaseChangeRepository = releaseChangeRepository;
        this.reviewRepository = reviewRepository;
        this.noteRepository = noteRepository;
        this.noteRevisions = noteRevisions;
        this.publicationPreview = publicationPreview;
        this.legacyNoteRepository = legacyNoteRepository;
        this.linkedIssueRepository = linkedIssueRepository;
        this.linkedIssueReadRepository = linkedIssueReadRepository;
        this.foldDecisionRepository = foldDecisionRepository;
        this.missingNarratives = missingNarratives;
        this.changeFoldingService = changeFoldingService;
        this.changePlacements = changePlacements;
        this.changeExclusionService = changeExclusionService;
        this.objectMapper = objectMapper;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    List<ReleaseSummary> list(UUID organizationId, UUID projectId) {
        projectService.get(organizationId, projectId);
        return releaseRepository.findAllByOrganizationIdAndProjectIdOrderByCreatedAtDescIdDesc(organizationId, projectId)
                .stream()
                .map(release -> new ReleaseSummary(
                        release.getId(),
                        release.getVersion(),
                        release.getSummary(),
                        release.getStatus(),
                        releaseChangeRepository.countByReleaseIdAndOrganizationId(release.getId(), organizationId),
                        reviewRepository.countByReleaseIdAndOrganizationId(release.getId(), organizationId),
                        release.getCreatedAt(),
                        release.getUpdatedAt(),
                        release.getPlannedReleaseAt(),
                        release.getApprovedAt(),
                        release.getPublishedAt()
                ))
                .toList();
    }

    /**
     * What the workspace overview says about this Project. The unassigned count is the
     * processed changes that belong to no release yet, which is what the overview offers
     * to do something about.
     */
    @Transactional(readOnly = true)
    public ReleaseCounts counts(UUID organizationId, UUID projectId) {
        ReleaseStatusCounts releases = releaseRepository.countByStatus(organizationId, projectId);
        Set<UUID> inAnyRelease = membership(organizationId, projectId).keySet();
        long unassigned = changeService.releasableChanges(organizationId, projectId).stream()
                .filter(change -> !inAnyRelease.contains(change.id()))
                .count();
        return new ReleaseCounts(
                releases.total(),
                releases.drafts(),
                releases.inReview(),
                releases.approved(),
                releases.published(),
                unassigned
        );
    }

    /**
     * The published releases of a Project, most recently published first: what a release
     * may follow. The first is what a new release follows unless a person chooses.
     */
    @Transactional(readOnly = true)
    List<ReleaseOption> previousCandidates(UUID organizationId, UUID projectId) {
        projectService.get(organizationId, projectId);
        return published(organizationId, projectId).stream()
                .map(release -> new ReleaseOption(release.getId(), release.getVersion()))
                .toList();
    }

    /**
     * Creates a draft. Without a previous release named, it follows the Project's most
     * recently published release, if any; that choice does not move when another release
     * is published later.
     */
    @Transactional
    ReleaseView createDraft(UUID organizationId, UUID projectId, NewReleaseRequest request) {
        projectService.get(organizationId, projectId);
        Instant plannedReleaseAt = request.plannedInstant();
        String upgradeGuideUrl = ReleaseLinkBuilder.validatedUpgradeGuideUrl(request.getUpgradeGuideUrl());
        UUID previousReleaseId = request.previousReleaseIdGiven()
                ? previousRelease(organizationId, projectId, request.getPreviousReleaseId(), null)
                : published(organizationId, projectId).stream().findFirst().map(Release::getId).orElse(null);
        if (releaseRepository.existsByOrganizationIdAndProjectIdAndVersionIgnoreCase(
                organizationId,
                projectId,
                request.getVersion()
        )) {
            throw new ReleaseVersionTakenException();
        }
        Instant now = clock.instant();
        Release release = new Release(
                UUID.randomUUID(),
                organizationId,
                projectId,
                request.getVersion(),
                request.getSummary(),
                now
        );
        release.schedule(plannedReleaseAt, now);
        release.link(upgradeGuideUrl, previousReleaseId, now);
        try {
            releaseRepository.saveAndFlush(release);
        } catch (DataIntegrityViolationException exception) {
            throw translate(exception);
        }
        return view(release, List.of());
    }

    @Transactional(readOnly = true)
    ReleaseView get(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = find(organizationId, projectId, releaseId);
        // Read, each change carries every review of it (ADR-0048); a write's answer does not.
        return view(release, changeReviewHistory.attach(organizationId, projectId, includedChanges(release)));
    }

    @Transactional
    ReleaseView edit(ReleaseFlowPrincipal editor, UUID projectId, UUID releaseId, ReleaseRequest request) {
        UUID organizationId = editor.organizationId();
        // The release is locked first, as every write to it is (#119, #122): a publication, an
        // approval, or a run created meanwhile is decided before or after this edit, never during.
        Release release = lock(organizationId, projectId, releaseId);
        release.requireUnpublished();
        if (release.getStatus() != ReleaseStatus.DRAFT) {
            return editAfterDraft(editor, release, request);
        }
        if (releaseRepository.existsByOrganizationIdAndProjectIdAndVersionIgnoreCaseAndIdNot(
                organizationId,
                projectId,
                request.getVersion(),
                releaseId
        )) {
            throw new ReleaseVersionTakenException();
        }
        // A field the caller left out keeps its value.
        String upgradeGuideUrl = request.upgradeGuideUrlGiven()
                ? ReleaseLinkBuilder.validatedUpgradeGuideUrl(request.getUpgradeGuideUrl())
                : release.getUpgradeGuideUrl();
        UUID previousReleaseId = request.previousReleaseIdGiven()
                ? previousRelease(organizationId, projectId, request.getPreviousReleaseId(), releaseId)
                : release.getPreviousReleaseId();
        Instant now = clock.instant();
        release.edit(request.getVersion(), request.getSummary(), now);
        release.link(upgradeGuideUrl, previousReleaseId, now);
        try {
            releaseRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            throw translate(exception);
        }
        return view(release, includedChanges(release));
    }

    /**
     * A release in review or approved changes its summary and upgrade guide link only
     * (ADR-0047). Every member who may approve may make the edit, which grants nothing new: any
     * member can already return a release to draft, edit it, and approve it again. Once
     * approved, the notes that follow their templates are rendered again, and an edit that
     * would translate more than its new summary is held until the caller echoes the cost.
     */
    private ReleaseView editAfterDraft(ReleaseFlowPrincipal editor, Release release, ReleaseRequest request) {
        boolean versionChanged = !release.getVersion().equals(request.getVersion());
        boolean previousChanged = request.previousReleaseIdGiven()
                && !Objects.equals(request.getPreviousReleaseId(), release.getPreviousReleaseId());
        if (versionChanged || previousChanged) {
            throw new ReleaseStatusException("error.release_status_conflict.notDraft");
        }
        String upgradeGuideUrl = request.upgradeGuideUrlGiven()
                ? ReleaseLinkBuilder.validatedUpgradeGuideUrl(request.getUpgradeGuideUrl())
                : release.getUpgradeGuideUrl();
        String summary = request.getSummary();
        if (Objects.equals(summary, release.getSummary()) && Objects.equals(upgradeGuideUrl, release.getUpgradeGuideUrl())) {
            return view(release, includedChanges(release));
        }
        Instant now = clock.instant();
        List<ChangeView> changes = includedChanges(release);
        if (release.getStatus() == ReleaseStatus.APPROVED) {
            requireRetranslationConfirmed(release, summary, changes, request.getRetranslationCharacters());
        }
        release.editText(summary, upgradeGuideUrl, editor.userId(), editor.displayName(), now);
        releaseRepository.flush();
        if (release.getStatus() == ReleaseStatus.APPROVED) {
            rerenderNotes(release, changes, null, false, now);
        }
        return view(release, changes);
    }

    /**
     * An approved edit sends the new summary's characters, once per language, and nothing else,
     * unless the Project context or a glossary changed since approval. Then rendering the notes
     * again translates the release's other texts as well, and the edit goes ahead only when the
     * caller echoes what that costs, counted now (ADR-0047, amended 2026-11-23).
     */
    private void requireRetranslationConfirmed(Release release, String summary, List<ChangeView> changes,
                                               Integer confirmed) {
        // Without a provider every count is nothing, and nothing is held.
        List<AudienceReleaseNote> notes = notes(release);
        Set<String> untranslated = untranslated(release, notes);
        int total = 0;
        boolean retranslates = false;
        List<String> languages = new ArrayList<>();
        for (String language : notes.stream().filter(AudienceReleaseNote::isAutoRerender)
                .map(AudienceReleaseNote::getLanguage).distinct().sorted().toList()) {
            ReleaseNoteWriter.Characters characters = noteWriter.charactersToSend(release, summary, changes, language,
                    untranslated);
            if (characters.total() > 0) {
                languages.add(language);
            }
            total += characters.total();
            retranslates |= characters.retranslatesChanges();
        }
        if (retranslates && (confirmed == null || confirmed != total)) {
            throw new ReleaseEditTranslationException(total, languages);
        }
    }

    /**
     * The characters Retry translations would send for this approved release, counted as an
     * edit's are and sending nothing (ADR-0036, amended 2026-11-30). The page asks a person to
     * confirm them before a retry it offers for a glossary that could not be synced.
     */
    @Transactional(readOnly = true)
    int retryCharacters(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = find(organizationId, projectId, releaseId);
        if (release.getStatus() != ReleaseStatus.APPROVED) {
            return 0;
        }
        List<ChangeView> changes = includedChanges(release);
        List<AudienceReleaseNote> notes = notes(release);
        Set<String> untranslated = untranslated(release, notes);
        int total = 0;
        for (String language : notes.stream().filter(AudienceReleaseNote::isAutoRerender)
                .map(AudienceReleaseNote::getLanguage).distinct().sorted().toList()) {
            total += noteWriter.charactersToRetry(release, changes, language, untranslated);
        }
        return total;
    }

    // A note written before its audience was retired still needs that audience's narratives.
    private Set<String> untranslated(Release release, List<AudienceReleaseNote> notes) {
        Set<String> untranslated = new HashSet<>(audienceService.retiredCodes(release.getOrganizationId()));
        notes.forEach(note -> untranslated.remove(note.getAudienceCode()));
        return untranslated;
    }

    @Transactional
    ReleaseView schedule(UUID organizationId, UUID projectId, UUID releaseId, ReleaseScheduleRequest request) {
        Release release = lock(organizationId, projectId, releaseId);
        release.requireUnpublished();
        release.schedule(request.plannedInstant(), clock.instant());
        return view(release, includedChanges(release));
    }

    // The database cascade removes the release's decisions and returns its changes to the
    // available pool.
    @Transactional
    void discard(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = lock(organizationId, projectId, releaseId);
        release.requireUnpublished();
        releaseRepository.delete(release);
    }

    @Transactional(readOnly = true)
    List<ChangeView> availableChanges(UUID organizationId, UUID projectId, UUID releaseId) {
        find(organizationId, projectId, releaseId);
        Set<UUID> inAnyRelease = membership(organizationId, projectId).keySet();
        return changePlacements.place(organizationId, projectId, changeService.releasableChanges(organizationId, projectId)
                .stream()
                .filter(change -> !inAnyRelease.contains(change.id()))
                .toList());
    }

    /** What adding changes did: the release, and the tracker changes all available left out. */
    record AddedChanges(ReleaseView release, List<ChangeView> leftOut) {
    }

    @Transactional
    ReleaseView addChanges(UUID organizationId, UUID projectId, UUID releaseId, ReleaseChangesRequest request) {
        return addChangesReporting(organizationId, projectId, releaseId, request).release();
    }

    /**
     * Adds changes to a draft. All available leaves out a tracker change whose work already
     * shipped with a published code change, unless a code change in this release, or among those
     * being added, also holds it (ADR-0041, amended 2026-11-30); those stay available.
     */
    @Transactional
    AddedChanges addChangesReporting(UUID organizationId, UUID projectId, UUID releaseId, ReleaseChangesRequest request) {
        Release release = lock(organizationId, projectId, releaseId);
        release.requireDraft();
        Map<UUID, UUID> membership = membership(organizationId, projectId);

        List<ChangeView> candidates;
        List<ChangeView> leftOut = List.of();
        if (request.isAllAvailable()) {
            List<ChangeView> available = changePlacements.place(organizationId, projectId,
                    changeService.releasableChanges(organizationId, projectId).stream()
                            .filter(change -> !membership.containsKey(change.id()))
                            .toList());
            List<ChangeView> codeHere = new ArrayList<>(includedChanges(release));
            codeHere.addAll(available);
            codeHere.removeIf(ReleaseService::isTracker);
            leftOut = shippedElsewhere(organizationId, projectId, available, codeHere);
            Set<UUID> leaving = leftOut.stream().map(ChangeView::id).collect(Collectors.toSet());
            candidates = available.stream().filter(change -> !leaving.contains(change.id())).toList();
        } else {
            Set<UUID> ids = new LinkedHashSet<>(request.getChangeIds());
            candidates = changeService.changes(organizationId, projectId, ids);
            if (candidates.size() != ids.size()) {
                throw new ChangeNotFoundException();
            }
            for (ChangeView change : candidates) {
                UUID owner = membership.get(change.id());
                if (change.processing() || (owner != null && !owner.equals(release.getId()))) {
                    throw new ChangeNotReleasableException();
                }
                if (change.excluded() && owner == null) {
                    throw new ChangeExcludedException();
                }
            }
        }

        Instant now = clock.instant();
        List<ReleaseChange> additions = candidates.stream()
                .filter(change -> !membership.containsKey(change.id()))
                .map(change -> new ReleaseChange(release.getId(), change.id(), organizationId, projectId, now))
                .toList();
        try {
            releaseChangeRepository.saveAllAndFlush(additions);
        } catch (DataIntegrityViolationException exception) {
            if (violates(exception, CHANGE_NOT_EXCLUDED_TRIGGER)) {
                // Excluded after this request read it; the database had the last word.
                throw new ChangeExcludedException();
            }
            throw violates(exception, CHANGE_UNIQUE_CONSTRAINT) ? new ChangeNotReleasableException() : exception;
        }
        if (!additions.isEmpty()) {
            release.touch(now);
        }
        return new AddedChanges(view(release, includedChanges(release)), leftOut);
    }

    // The available tracker changes whose work shipped, and that no code change here also holds.
    private List<ChangeView> shippedElsewhere(UUID organizationId, UUID projectId, List<ChangeView> available,
                                              List<ChangeView> codeHere) {
        List<ChangeView> shipped = available.stream()
                .filter(ReleaseService::isTracker)
                .filter(change -> change.placement().shipped())
                .toList();
        if (shipped.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = new ArrayList<>(shipped.stream().map(ChangeView::id).toList());
        ids.addAll(codeHere.stream().map(ChangeView::id).toList());
        List<ChangeFoldingService.ConfirmedDuplicate> duplicates =
                changeFoldingService.confirmedDuplicates(organizationId, projectId, ids);
        return shipped.stream()
                .filter(tracker -> codeHere.stream().noneMatch(code -> holds(code, tracker)
                        || duplicates.stream().anyMatch(pair -> pair.pairs(tracker.id(), code.id()))))
                .toList();
    }

    // Whether the code change holds the tracker change's key from the same tracker.
    private static boolean holds(ChangeView code, ChangeView tracker) {
        String trackerType = tracker.sourceType() == SourceType.LINEAR ? LinkedIssue.LINEAR : LinkedIssue.JIRA;
        return code.linkedIssues().stream()
                .anyMatch(issue -> issue.key().equalsIgnoreCase(tracker.reference())
                        && issue.trackerOrJira().equals(trackerType));
    }

    private static boolean isTracker(ChangeView change) {
        return change.sourceType() == SourceType.JIRA || change.sourceType() == SourceType.LINEAR;
    }

    /**
     * Removes a change from a draft, or rejects it during review. Its decision goes with it,
     * and the change becomes available for another release.
     */
    @Transactional
    ReleaseView removeChange(UUID organizationId, UUID projectId, UUID releaseId, UUID changeId) {
        Release release = lock(organizationId, projectId, releaseId);
        release.requireChangesRemovable();
        if (releaseChangeRepository.deleteByReleaseIdAndChangeIdAndOrganizationId(releaseId, changeId, organizationId) == 0) {
            throw new ChangeNotFoundException();
        }
        release.touch(clock.instant());
        return view(release, includedChanges(release));
    }

    @Transactional
    ReleaseView requestReview(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = lock(organizationId, projectId, releaseId);
        release.requireDraft();
        List<ChangeView> changes = includedChanges(release);
        if (changes.isEmpty()) {
            throw new ReleaseEmptyException();
        }
        Instant now = clock.instant();
        release.requestReview(now);
        queueLinkedIssueRead(release, now);
        return view(release, changes);
    }

    // Requesting review reads every linked issue again (ADR-0041); acceptances stay.
    private void queueLinkedIssueRead(Release release, Instant now) {
        linkedIssueRepository.findAllByReleaseIdAndOrganizationId(release.getId(), release.getOrganizationId())
                .forEach(ReleaseLinkedIssue::forgetRead);
        linkedIssueReadRepository.findByReleaseIdAndOrganizationId(release.getId(), release.getOrganizationId())
                .ifPresentOrElse(
                        read -> read.queue(now),
                        () -> linkedIssueReadRepository.save(new LinkedIssueRead(release.getId(),
                                release.getOrganizationId(), release.getProjectId(), now))
                );
    }

    /**
     * Accepts showing a linked issue's status in the release's notes, though it is open
     * (ADR-0041). The request names the status the person saw: a status read since then is
     * not accepted on their behalf.
     */
    @Transactional
    ReleaseView acceptLinkedIssueStatus(
            ReleaseFlowPrincipal person,
            UUID projectId,
            UUID releaseId,
            LinkedIssueAcceptanceRequest request
    ) {
        Release release = lock(person.organizationId(), projectId, releaseId);
        release.requireReviewedOrApproved();
        List<ChangeView> changes = includedChanges(release);
        LinkedIssue issue = changes.stream()
                .flatMap(change -> change.linkedIssues().stream())
                .filter(linked -> linked.trackerOrJira().equals(request.getTracker())
                        && linked.key().equalsIgnoreCase(request.getKey()))
                .findFirst()
                .orElseThrow(LinkedIssueNotFoundException::new);
        IssueStatuses statuses = statuses(release);
        if (!statuses.status(issue).equals(request.getStatus())) {
            throw new LinkedIssueStatusChangedException();
        }
        ReleaseLinkedIssue.Key key = new ReleaseLinkedIssue.Key(release.getId(), issue.trackerOrJira(),
                issue.key().toUpperCase(Locale.ROOT));
        ReleaseLinkedIssue row = linkedIssueRepository.findById(key)
                .orElseGet(() -> new ReleaseLinkedIssue(release.getId(), release.getOrganizationId(),
                        release.getProjectId(), key.tracker(), key.issueKey()));
        Instant now = clock.instant();
        row.accept(request.getStatus(), person.userId(), person.displayName(), now);
        linkedIssueRepository.saveAndFlush(row);
        release.touch(now);
        if (release.getStatus() == ReleaseStatus.APPROVED) {
            rerenderNotes(release, changes, null, false, now);
        }
        return view(release, changes);
    }

    /**
     * Records a decision on a suggestion to fold a tracker change into a code change of this
     * release (ADR-0041). Accepting keeps the issue as the code change's linked context, and
     * takes the tracker change out of the note: rejected from the release, or excluded from
     * releases, which only an administrator may do; either way with a reason (amended 2026-11-30).
     */
    @Transactional
    ReleaseView decideFold(
            ReleaseFlowPrincipal person,
            UUID projectId,
            UUID releaseId,
            UUID trackerChangeId,
            FoldDecisionRequest request
    ) {
        UUID organizationId = person.organizationId();
        Release release = lock(organizationId, projectId, releaseId);
        release.requireInReview();
        List<ChangeView> changes = includedChanges(release);
        FoldingSuggestion suggestion = foldingSuggestions(release, changes).stream()
                .filter(candidate -> candidate.trackerChangeId().equals(trackerChangeId)
                        && candidate.codeChangeId().equals(request.getCodeChangeId()))
                .findFirst()
                .orElseThrow(FoldingSuggestionNotFoundException::new);
        Instant now = clock.instant();
        if (request.getDecision() == FoldDecisionRequest.Decision.DISMISS) {
            foldDecisionRepository.saveAndFlush(new ReleaseFoldDecision(releaseId, suggestion, organizationId, projectId,
                    ReleaseFoldDecision.Decision.DISMISSED, null, null, person.userId(), person.displayName(), now));
        } else {
            accept(person, release, changes, suggestion, request.getRemoval(), request.getReason(), now);
        }
        release.touch(now);
        return view(release, includedChanges(release));
    }

    /**
     * Folds a tracker change into a code change a reviewer chose (ADR-0041, amended 2026-11-30):
     * every guarantee of an accepted suggestion, with the evidence {@code CHOSEN}. A suggestion of
     * that very pair still undecided is decided by it, with its own evidence. A pair a person
     * dismissed as not the same work is refused.
     */
    @Transactional
    ReleaseView chooseFold(ReleaseFlowPrincipal person, UUID projectId, UUID releaseId, ChosenFoldRequest request) {
        UUID organizationId = person.organizationId();
        Release release = lock(organizationId, projectId, releaseId);
        release.requireInReview();
        List<ChangeView> changes = includedChanges(release);
        ChangeView tracker = changes.stream().filter(change -> change.id().equals(request.getTrackerChangeId()))
                .findFirst()
                .orElseThrow(() -> new InvalidFoldDecisionException("error.invalid_fold_decision.notInRelease"));
        ChangeView code = changes.stream().filter(change -> change.id().equals(request.getCodeChangeId()))
                .findFirst()
                .orElseThrow(() -> new InvalidFoldDecisionException("error.invalid_fold_decision.notInRelease"));
        if (!isTracker(tracker) || isTracker(code)) {
            throw new InvalidFoldDecisionException("error.invalid_fold_decision.notTrackerAndCode");
        }
        if (tracker.processing() || code.processing()) {
            throw new ChangeProcessingException();
        }
        boolean dismissed = foldDecisionRepository
                .findById(new ReleaseFoldDecision.Key(release.getId(), tracker.id(), code.id()))
                .filter(decision -> decision.getDecision() == ReleaseFoldDecision.Decision.DISMISSED)
                .isPresent();
        if (dismissed) {
            throw new InvalidFoldDecisionException("error.invalid_fold_decision.dismissed");
        }
        FoldingSuggestion suggestion = foldingSuggestions(release, changes).stream()
                .filter(candidate -> candidate.trackerChangeId().equals(tracker.id())
                        && candidate.codeChangeId().equals(code.id()))
                .findFirst()
                .orElseGet(() -> chosen(tracker, code));
        Instant now = clock.instant();
        accept(person, release, changes, suggestion, request.getRemoval(), request.getReason(), now);
        release.touch(now);
        return view(release, includedChanges(release));
    }

    // A fold a person chose: the tracker change's own key, and the flags it would carry over.
    private static FoldingSuggestion chosen(ChangeView tracker, ChangeView code) {
        return new FoldingSuggestion(tracker.id(), tracker.reference(), tracker.title(), code.id(), code.reference(),
                code.title(), ReleaseFoldDecision.Evidence.CHOSEN, tracker.reference(), null,
                tracker.breaking() && !code.breaking(), tracker.security() && !code.security());
    }

    /**
     * Accepts a fold: keeps the issue as the code change's linked context, carries the tracker
     * change's flags over as a recorded review, and takes the tracker change out of the note,
     * rejected from the release or excluded from releases. Either way a person says why
     * (amended 2026-11-30), and only an administrator excludes.
     */
    private void accept(ReleaseFlowPrincipal person, Release release, List<ChangeView> changes,
                        FoldingSuggestion suggestion, FoldDecisionRequest.Removal requested, String reason, Instant now) {
        UUID organizationId = release.getOrganizationId();
        UUID projectId = release.getProjectId();
        UUID releaseId = release.getId();
        if (requested == null) {
            throw new InvalidFoldDecisionException("error.invalid_fold_decision.removalRequired");
        }
        ReleaseFoldDecision.Removal removal = requested == FoldDecisionRequest.Removal.EXCLUDE
                ? ReleaseFoldDecision.Removal.EXCLUDED
                : ReleaseFoldDecision.Removal.REJECTED;
        if (removal == ReleaseFoldDecision.Removal.EXCLUDED) {
            person.requireAdministrator();
        }
        if (reason == null || reason.isBlank()) {
            throw new InvalidFoldDecisionException("error.invalid_fold_decision.reasonRequired");
        }
        UUID trackerChangeId = suggestion.trackerChangeId();
        UUID codeChangeId = suggestion.codeChangeId();
        if (changes.stream().noneMatch(change -> change.id().equals(trackerChangeId))
                || changes.stream().noneMatch(change -> change.id().equals(codeChangeId))) {
            throw new ChangeNotFoundException();
        }
        // Both changes are locked as the fold starts, in ascending ID after the release, and their
        // flags are read only under the locks (ADR-0048): a review that committed before them is
        // what the fold carries over, never what this transaction read before it.
        Map<UUID, ChangeView> locked = changeFoldingService.lockForFold(organizationId, projectId, codeChangeId,
                trackerChangeId);
        ChangeView tracker = locked.get(trackerChangeId);
        ChangeView code = locked.get(codeChangeId);
        suggestion = new FoldingSuggestion(suggestion.trackerChangeId(), suggestion.trackerReference(),
                suggestion.trackerTitle(), codeChangeId, suggestion.codeReference(), suggestion.codeTitle(),
                suggestion.evidence(), suggestion.issueKey(), suggestion.confirmedBy(),
                tracker.breaking() && !code.breaking(), tracker.security() && !code.security());
        if (suggestion.addsFlags() && code.unknownCategory()) {
            throw new InvalidFoldDecisionException("error.invalid_fold_decision.classifyFirst");
        }
        LinkedIssue folded = foldedIssue(tracker);
        boolean newIssue = code.linkedIssues().stream().noneMatch(issue -> issue.key().equalsIgnoreCase(folded.key())
                && issue.trackerOrJira().equals(folded.trackerOrJira()));
        changeFoldingService.foldIssue(organizationId, projectId, code.id(), folded);
        if (suggestion.addsFlags()) {
            carryFlags(person, release, code, tracker, now);
        }
        releaseChangeRepository.deleteByReleaseIdAndChangeIdAndOrganizationId(releaseId, trackerChangeId, organizationId);
        releaseChangeRepository.flush();
        if (removal == ReleaseFoldDecision.Removal.EXCLUDED) {
            ChangeExclusionRequest exclusion = new ChangeExclusionRequest();
            exclusion.setReason(reason);
            changeExclusionService.exclude(person, projectId, trackerChangeId, exclusion);
        }
        // The issue the code change now carries is read as of this review, like the others.
        if (newIssue) {
            linkedIssueReadRepository.findByReleaseIdAndOrganizationId(releaseId, organizationId)
                    .ifPresentOrElse(read -> read.queue(now), () -> linkedIssueReadRepository.save(
                            new LinkedIssueRead(releaseId, organizationId, projectId, now)));
        }
        foldDecisionRepository.saveAndFlush(new ReleaseFoldDecision(releaseId, suggestion, organizationId, projectId,
                ReleaseFoldDecision.Decision.ACCEPTED, removal, reason, person.userId(), person.displayName(), now));
    }

    /**
     * A fold keeps the work's flags: the code change becomes breaking or security when the
     * folded tracker change is, reviewed by the person who accepted the fold, and the release
     * records that as the code change's decision, naming the folded change.
     */
    private void carryFlags(ReleaseFlowPrincipal person, Release release, ChangeView code, ChangeView tracker, Instant now) {
        ChangeReviewRequest review = new ChangeReviewRequest();
        review.setCategory(code.category());
        review.setBreaking(code.breaking() || tracker.breaking());
        review.setSecurity(code.security() || tracker.security());
        changeReviewService.review(person, release.getProjectId(), code.id(), review,
                ReviewOrigin.releaseFold(release.getId(), release.getVersion(), tracker.id()));
        ReleaseChangeReview decision = reviewRepository.findById(new ReleaseChange.Key(release.getId(), code.id()))
                .orElseGet(() -> new ReleaseChangeReview(release.getId(), code.id(), release.getOrganizationId(),
                        release.getProjectId()));
        decision.recordFold(tracker.id(), person.userId(), person.displayName(), now);
        reviewRepository.saveAndFlush(decision);
    }

    /**
     * The tracker change as the issue a code change carries. It was recorded when its
     * tracker counted it finished, so its status category is done; its status name was not
     * kept, so it shows none.
     */
    private static LinkedIssue foldedIssue(ChangeView tracker) {
        String key = tracker.reference();
        String title = tracker.title();
        String prefix = key + ": ";
        if (title.regionMatches(true, 0, prefix, 0, prefix.length())) {
            title = title.substring(prefix.length());
        }
        String type = tracker.sourceType() == SourceType.LINEAR ? LinkedIssue.LINEAR : LinkedIssue.JIRA;
        return new LinkedIssue(key, title, null, "", "", tracker.url(), type, LinkedIssue.DONE);
    }

    /**
     * Each tracker change of a release in review that a code change of the same release may
     * carry (ADR-0041): the code change holds its key as a linked issue of the same tracker,
     * or a person confirmed the two as possible duplicates. A tracker change decided on in
     * this release is not suggested again.
     */
    private List<FoldingSuggestion> foldingSuggestions(Release release, List<ChangeView> changes) {
        if (release.getStatus() != ReleaseStatus.IN_REVIEW) {
            return List.of();
        }
        Set<UUID> decided = foldDecisionRepository
                .findAllByReleaseIdAndOrganizationIdOrderByDecidedAtAscTrackerChangeIdAsc(
                        release.getId(), release.getOrganizationId())
                .stream()
                .map(ReleaseFoldDecision::getTrackerChangeId)
                .collect(Collectors.toSet());
        List<ChangeView> trackers = changes.stream()
                .filter(change -> change.sourceType() == SourceType.JIRA || change.sourceType() == SourceType.LINEAR)
                .filter(change -> !decided.contains(change.id()))
                .toList();
        if (trackers.isEmpty()) {
            return List.of();
        }
        List<ChangeView> codeChanges = changes.stream()
                .filter(change -> change.sourceType() == null
                        || change.sourceType() == SourceType.GITHUB
                        || change.sourceType() == SourceType.GITLAB)
                .toList();
        List<ChangeFoldingService.ConfirmedDuplicate> duplicates = changeFoldingService.confirmedDuplicates(
                release.getOrganizationId(), release.getProjectId(), changes.stream().map(ChangeView::id).toList());
        List<FoldingSuggestion> suggestions = new ArrayList<>();
        for (ChangeView tracker : trackers) {
            String key = tracker.reference();
            String trackerType = tracker.sourceType() == SourceType.LINEAR ? LinkedIssue.LINEAR : LinkedIssue.JIRA;
            for (ChangeView code : codeChanges) {
                boolean linked = code.linkedIssues().stream()
                        .anyMatch(issue -> issue.key().equalsIgnoreCase(key) && issue.trackerOrJira().equals(trackerType));
                Optional<ChangeFoldingService.ConfirmedDuplicate> duplicate = duplicates.stream()
                        .filter(pair -> pair.pairs(tracker.id(), code.id()))
                        .findFirst();
                if (linked || duplicate.isPresent()) {
                    suggestions.add(new FoldingSuggestion(
                            tracker.id(),
                            key,
                            tracker.title(),
                            code.id(),
                            code.reference(),
                            code.title(),
                            linked ? ReleaseFoldDecision.Evidence.LINKED_KEY : ReleaseFoldDecision.Evidence.CONFIRMED_DUPLICATE,
                            key,
                            linked ? null : duplicate.get().deciderName(),
                            tracker.breaking() && !code.breaking(),
                            tracker.security() && !code.security()
                    ));
                }
            }
        }
        return suggestions;
    }

    // Each linked issue of the release's changes as of its review.
    private List<LinkedIssueStatusView> linkedIssues(List<ChangeView> changes, IssueStatuses statuses,
                                                     Map<String, ReleaseLinkedIssue> rows) {
        Map<String, LinkedIssue> issues = new LinkedHashMap<>();
        Map<String, List<String>> references = new LinkedHashMap<>();
        for (ChangeView change : changes) {
            for (LinkedIssue issue : change.linkedIssues()) {
                String id = IssueStatuses.id(issue.trackerOrJira(), issue.key());
                issues.putIfAbsent(id, issue);
                references.computeIfAbsent(id, missing -> new ArrayList<>()).add(change.reference());
            }
        }
        List<LinkedIssueStatusView> views = new ArrayList<>();
        issues.forEach((id, issue) -> {
            ReleaseLinkedIssue row = rows.get(id);
            boolean accepted = statuses.accepted(issue);
            views.add(new LinkedIssueStatusView(
                    issue.trackerOrJira(),
                    issue.key(),
                    issue.title(),
                    issue.url(),
                    references.get(id),
                    issue.status() == null ? "" : issue.status(),
                    row != null && row.getReadAt() != null ? row.getStatus() : "",
                    statuses.read(issue),
                    statuses.status(issue),
                    statuses.open(issue),
                    accepted,
                    accepted ? row.getAccepterName() : null,
                    accepted ? row.getAcceptedAt() : null
            ));
        });
        return views;
    }

    private IssueStatuses statuses(Release release) {
        return IssueStatuses.of(linkedIssueRepository.findAllByReleaseIdAndOrganizationId(release.getId(),
                release.getOrganizationId()));
    }

    /**
     * A release's linked issues were read as of its review: the notes of an approved release
     * that still follow their templates show the statuses read. Runs inside the transaction
     * that recorded the read.
     */
    @EventListener
    void onLinkedIssuesRead(LinkedIssuesRead event) {
        releaseRepository.findById(event.releaseId())
                .filter(release -> release.getOrganizationId().equals(event.organizationId()))
                .filter(release -> release.getStatus() == ReleaseStatus.APPROVED)
                .ifPresent(release -> rerenderNotes(release, includedChanges(release), null, false, clock.instant()));
    }

    /**
     * Records a decision on one change of a release in review. Approving confirms the
     * classification the reviewer saw; editing corrects it. Either way the change itself is
     * reviewed by the same person, exactly as in the Change Inbox.
     */
    @Transactional
    ReleaseView decide(
            ReleaseFlowPrincipal reviewer,
            UUID projectId,
            UUID releaseId,
            UUID changeId,
            ReleaseDecisionRequest request
    ) {
        UUID organizationId = reviewer.organizationId();
        Release release = lock(organizationId, projectId, releaseId);
        release.requireInReview();
        ChangeView change = includedChanges(release).stream()
                .filter(included -> included.id().equals(changeId))
                .findFirst()
                .orElseThrow(ChangeNotFoundException::new);
        if (request.getAction() == ReviewAction.APPROVE) {
            // Approving keeps the classification as it is, and Unknown is no classification.
            if (change.unknownCategory()) {
                throw new InvalidChangeReviewException("error.invalid_change_review.approveUnknown");
            }
            if (!change.category().equalsIgnoreCase(request.getCategory())
                    || change.breaking() != request.getBreaking()
                    || (request.getSecurity() != null && change.security() != request.getSecurity())) {
                throw new ClassificationChangedException();
            }
        }
        changeReviewService.review(reviewer, projectId, changeId, request.changeReview(),
                ReviewOrigin.releaseDecision(releaseId, release.getVersion(),
                        ChangeReviewDecision.valueOf(request.getAction().name()), request.getNote()));

        Instant now = clock.instant();
        ReleaseChangeReview decision = reviewRepository.findById(new ReleaseChange.Key(releaseId, changeId))
                .orElseGet(() -> new ReleaseChangeReview(releaseId, changeId, organizationId, projectId));
        decision.record(request.getAction(), reviewer.userId(), reviewer.displayName(), request.getNote(), now);
        reviewRepository.saveAndFlush(decision);
        release.touch(now);
        return view(release, includedChanges(release));
    }

    @Transactional
    ReleaseView approve(ReleaseFlowPrincipal approver, UUID projectId, UUID releaseId) {
        Release release = lock(approver.organizationId(), projectId, releaseId);
        release.requireInReview();
        List<ChangeView> changes = includedChanges(release);
        if (changes.isEmpty()) {
            throw new ReleaseEmptyException();
        }
        long decided = reviewRepository.countByReleaseIdAndOrganizationId(releaseId, approver.organizationId());
        if (decided != changes.size() || changes.stream().anyMatch(ChangeView::needsReview)) {
            throw new ReleaseReviewIncompleteException();
        }
        List<String> titleOnly = changes.stream()
                .filter(ReleaseNotePreview::needsSummary)
                .map(ChangeView::reference)
                .toList();
        if (!titleOnly.isEmpty()) {
            throw new ChangeSummaryRequiredException(titleOnly);
        }
        Instant now = clock.instant();
        List<AudienceReleaseNote> notes = writeNotes(release, changes, now);
        release.approve(approver.userId(), approver.displayName(), now);
        // The database accepts notes only for an approved release.
        releaseRepository.flush();
        noteRepository.saveAllAndFlush(notes);
        return view(release, changes);
    }

    /**
     * Reopens a release in review or approved. Its decisions, approval, and notes are
     * dropped; the reviews and summaries recorded on its changes stay.
     */
    @Transactional
    ReleaseView returnToDraft(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = lock(organizationId, projectId, releaseId);
        release.returnToDraft(clock.instant());
        // The database keeps an approved release's decisions fixed, so the release must be
        // a draft again before they are removed.
        releaseRepository.flush();
        reviewRepository.deleteByReleaseIdAndOrganizationId(releaseId, organizationId);
        noteRepository.deleteByReleaseIdAndOrganizationId(releaseId, organizationId);
        reviewRepository.flush();
        return view(release, includedChanges(release));
    }

    /**
     * Freezes an approved release together with its audience notes, recording who
     * published it and when. Every note must be ready first. From then on the database
     * rejects any change to either. Listeners hear about it inside this transaction and
     * may record work to do; none of them may do it here, because anything that throws
     * would undo the publication.
     */
    @Transactional
    ReleaseView publish(ReleaseFlowPrincipal publisher, UUID projectId, UUID releaseId) {
        Release release = lock(publisher.organizationId(), projectId, releaseId);
        release.requireUnpublished();
        if (release.getStatus() == ReleaseStatus.APPROVED) {
            List<AudienceReleaseNote> notes = notes(release);
            if (notes.isEmpty()) {
                throw new ReleaseNotesMissingException();
            }
            if (notes.stream().anyMatch(note -> note.getTranslationStatus() != TranslationState.Status.READY)) {
                throw new TranslationsNotReadyException();
            }
        }
        Instant publishedAt = clock.instant();
        release.publish(publisher.userId(), publisher.displayName(), publishedAt);
        try {
            releaseRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            throw translate(exception);
        }
        events.publishEvent(new ReleasePublished(
                publisher.organizationId(),
                projectId,
                releaseId,
                release.getVersion(),
                publisher.userId(),
                publishedAt
        ));
        return view(release, includedChanges(release));
    }

    /**
     * Replaces one audience's note with a person's text while the release is approved.
     * The note never follows its template again.
     */
    @Transactional
    ReleaseView editNote(
            ReleaseFlowPrincipal editor,
            UUID projectId,
            UUID releaseId,
            UUID noteId,
            ReleaseNoteRequest request
    ) {
        Release release = lock(editor.organizationId(), projectId, releaseId);
        release.requireUnpublished();
        if (release.getStatus() != ReleaseStatus.APPROVED) {
            throw new ReleaseStatusException("error.release_status_conflict.notesAtApproval");
        }
        AudienceReleaseNote note = noteRepository
                .findByIdAndReleaseIdAndOrganizationId(noteId, releaseId, editor.organizationId())
                .orElseThrow(ReleaseNoteNotFoundException::new);
        Instant now = clock.instant();
        note.edit(request.getContent(), editor.userId(), editor.displayName(), now);
        release.touch(now);
        noteRepository.flush();
        return view(release, includedChanges(release));
    }

    /**
     * Records a person's summary and narratives for one change of a release in review or
     * approved. The notes of an approved release that still follow their templates are
     * rendered again from their stored templates.
     */
    @Transactional
    ReleaseView editSummary(
            ReleaseFlowPrincipal editor,
            UUID projectId,
            UUID releaseId,
            UUID changeId,
            ChangeSummaryRequest request
    ) {
        Release release = lock(editor.organizationId(), projectId, releaseId);
        release.requireUnpublished();
        if (release.getStatus() != ReleaseStatus.IN_REVIEW && release.getStatus() != ReleaseStatus.APPROVED) {
            throw new ReleaseStatusException("error.release_status_conflict.summaryStage");
        }
        if (includedChanges(release).stream().noneMatch(change -> change.id().equals(changeId))) {
            throw new ChangeNotFoundException();
        }
        changeSummaryService.edit(editor, projectId, changeId, request);
        Instant now = clock.instant();
        List<ChangeView> changes = includedChanges(release);
        if (release.getStatus() == ReleaseStatus.APPROVED) {
            rerenderNotes(release, changes, null, false, now);
        }
        release.touch(now);
        return view(release, changes);
    }

    /**
     * Starts the failed translations of an approved release over. Its notes that follow
     * their templates wait for them again.
     */
    @Transactional
    ReleaseView retryTranslations(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = lock(organizationId, projectId, releaseId);
        if (release.getStatus() != ReleaseStatus.APPROVED) {
            throw new ReleaseStatusException("error.release_status_conflict.translationStage");
        }
        List<ChangeView> changes = includedChanges(release);
        Instant now = clock.instant();
        rerenderNotes(release, changes, null, true, now);
        release.touch(now);
        return view(release, changes);
    }

    /**
     * A translation finished or failed for good: the notes of the approved release that
     * holds the change, or whose summary it was, in that language, show where it stands.
     * Runs inside the transaction that recorded the result. The release row is locked before
     * anything else, as every person's path on the release locks it, so rendering the notes
     * (which may record jobs and want the pair's glossary sync) never holds the sync row
     * while it waits for the release; its status is read from the locked row.
     */
    @EventListener
    void onTranslationFinished(TranslationFinished event) {
        Optional<UUID> releaseId = event.releaseId() != null
                ? Optional.of(event.releaseId())
                : releaseChangeRepository.findByChangeIdAndOrganizationId(event.changeId(), event.organizationId())
                .map(ReleaseChange::getReleaseId);
        releaseId.flatMap(id -> releaseRepository.lockByIdAndOrganizationId(id, event.organizationId()))
                .filter(release -> release.getStatus() == ReleaseStatus.APPROVED)
                .ifPresent(release -> rerenderNotes(release, includedChanges(release), event.targetLanguage(), false,
                        clock.instant()));
    }

    @Transactional(readOnly = true)
    List<AudienceNoteView> notes(UUID organizationId, UUID projectId, UUID releaseId) {
        return noteViews(find(organizationId, projectId, releaseId));
    }

    /**
     * Every revision of a published note, oldest first (ADR-0046). Revision 1 is the note as
     * published; a note has revisions only once its release is published.
     */
    @Transactional(readOnly = true)
    List<ReleaseNoteRevisionView> noteRevisions(UUID organizationId, UUID projectId, UUID releaseId, UUID noteId) {
        Release release = find(organizationId, projectId, releaseId);
        AudienceReleaseNote note = noteRepository.findByIdAndReleaseIdAndOrganizationId(noteId, releaseId, organizationId)
                .orElseThrow(ReleaseNoteNotFoundException::new);
        if (!release.isPublished()) {
            throw new ReleaseStatusException("error.release_status_conflict.revisionsAfterPublication");
        }
        return noteRevisions.history(release, note);
    }

    /**
     * Renders a published note again (ADR-0046): today's writer, the note's own template and
     * footer snapshots, the release's changes as they read now, its stored links and issue
     * statuses, and each translated text as the release was published with it. Nothing is
     * stored and no provider is called. A retired audience's note, and a note a person wrote,
     * are corrected by hand only.
     */
    @Transactional(readOnly = true)
    RenderedNote renderAgain(UUID organizationId, UUID projectId, UUID releaseId, UUID noteId) {
        Release release = find(organizationId, projectId, releaseId);
        AudienceReleaseNote note = noteRepository.findByIdAndReleaseIdAndOrganizationId(noteId, releaseId, organizationId)
                .orElseThrow(ReleaseNoteNotFoundException::new);
        if (!release.isPublished()) {
            throw new ReleaseStatusException("error.release_status_conflict.revisionsAfterPublication");
        }
        if (audienceService.retiredCodes(organizationId).contains(note.getAudienceCode())) {
            throw new NoteAudienceRetiredException();
        }
        if (noteRevisions.writtenByPerson(organizationId, note)) {
            throw new ReleaseNoteManualException();
        }
        ReleaseNoteWriter.Published localized = noteWriter.localizePublished(release, includedChanges(release),
                note.getLanguage(), note.getAudienceCode());
        String content = render(localized.summary(), localized.changes(), note.getTemplateBodySnapshot(),
                note.getFooterTemplateSnapshot(), links(release), note.getAudienceCode(), note.getLanguage(),
                note.getAudienceName(), statuses(release));
        AudienceNoteView latest = noteRevisions.latest(organizationId, note);
        return new RenderedNote(latest.revision(), latest.content(), content, localized.missingTexts(),
                localized.missingCharacters(), null, null, localized.glossary(),
                localized.foreignWords().forNote(note.getAudienceCode(), content));
    }

    /**
     * Translates a published note again, as a preview (ADR-0046, amended 2026-12-13): rendered as
     * {@link #renderAgain} renders it, with each text the note uses read under today's Project
     * context and the pair's current glossary version. Nothing is stored and no provider is
     * called; a text with no answer is counted, with what sending it would cost.
     */
    @Transactional(readOnly = true)
    RenderedNote translateAgain(UUID organizationId, UUID projectId, UUID releaseId, UUID noteId) {
        Release release = find(organizationId, projectId, releaseId);
        AudienceReleaseNote note = translatableNote(release, noteId);
        ReleaseNoteWriter.Current localized = noteWriter.localizeCurrent(release, includedChanges(release),
                note.getLanguage(), note.getAudienceCode());
        String content = render(localized.summary(), localized.changes(), note.getTemplateBodySnapshot(),
                note.getFooterTemplateSnapshot(), links(release), note.getAudienceCode(), note.getLanguage(),
                note.getAudienceName(), statuses(release));
        AudienceNoteView latest = noteRevisions.latest(organizationId, note);
        return new RenderedNote(latest.revision(), latest.content(), content, localized.missingTexts(),
                localized.missingCharacters(), localized.characters(), localized.translation(), localized.glossary(),
                localized.foreignWords().forNote(note.getAudienceCode(), content));
    }

    /**
     * Sends DeepL, through the queue, the texts of a published note that have no answer under
     * today's key (ADR-0046, amended 2026-12-13), once the person has seen what that costs: a
     * count that has grown since is refused with the current one. A finished job writes nothing
     * to the note; the person translates it again and saves the revision.
     */
    @Transactional
    NoteTranslationView requestTranslation(ReleaseFlowPrincipal person, UUID projectId, UUID releaseId, UUID noteId,
                                           int characters) {
        person.requireAdministrator();
        Release release = lock(person.organizationId(), projectId, releaseId);
        AudienceReleaseNote note = translatableNote(release, noteId);
        List<ChangeView> changes = includedChanges(release);
        ReleaseNoteWriter.Current before = noteWriter.localizeCurrent(release, changes, note.getLanguage(),
                note.getAudienceCode());
        if (before.characters() > characters) {
            throw new ReleaseNoteTranslationGrownException(before.characters());
        }
        noteWriter.translateAgain(release, changes, note.getLanguage(), note.getAudienceCode());
        ReleaseNoteWriter.Current after = noteWriter.localizeCurrent(release, changes, note.getLanguage(),
                note.getAudienceCode());
        return new NoteTranslationView(before.characters(), after.missingTexts(), after.translation());
    }

    // A note that can be translated again: published, its audience active, written by its
    // template, in a language the Organization still writes, with a provider to translate it.
    private AudienceReleaseNote translatableNote(Release release, UUID noteId) {
        UUID organizationId = release.getOrganizationId();
        AudienceReleaseNote note = noteRepository.findByIdAndReleaseIdAndOrganizationId(noteId, release.getId(),
                        organizationId)
                .orElseThrow(ReleaseNoteNotFoundException::new);
        if (!release.isPublished()) {
            throw new ReleaseStatusException("error.release_status_conflict.revisionsAfterPublication");
        }
        String refusal = translateRefusal(organizationId, note);
        if (refusal != null) {
            throw switch (refusal) {
                case TRANSLATE_RETIRED -> new NoteAudienceRetiredException();
                case TRANSLATE_MANUAL -> new ReleaseNoteManualException();
                case TRANSLATE_NOT_WRITTEN -> new ReleaseNoteLanguageNotWrittenException(note.getLanguage());
                default -> new ReleaseNoteTranslationUnavailableException();
            };
        }
        return note;
    }

    static final String TRANSLATE_RETIRED = "ui.noteCorrection.renderRetired";
    static final String TRANSLATE_MANUAL = "ui.noteCorrection.renderManual";
    static final String TRANSLATE_NOT_WRITTEN = "ui.noteCorrection.translateNotWritten";
    static final String TRANSLATE_UNAVAILABLE = "ui.noteCorrection.translateUnavailable";

    /**
     * Why a published note cannot be translated again, as a bundle key, in the order the API
     * refuses it, or null when it can.
     */
    String translateRefusal(UUID organizationId, AudienceReleaseNote note) {
        if (audienceService.retiredCodes(organizationId).contains(note.getAudienceCode())) {
            return TRANSLATE_RETIRED;
        }
        if (noteRevisions.writtenByPerson(organizationId, note)) {
            return TRANSLATE_MANUAL;
        }
        if (!releaseLanguageService.targetLanguages(organizationId).contains(note.getLanguage())) {
            return TRANSLATE_NOT_WRITTEN;
        }
        return noteWriter.translates() ? null : TRANSLATE_UNAVAILABLE;
    }

    /** One revision of a published note, by its number. */
    @Transactional(readOnly = true)
    ReleaseNoteRevisionView noteRevision(UUID organizationId, UUID projectId, UUID releaseId, UUID noteId, int revision) {
        return noteRevisions(organizationId, projectId, releaseId, noteId).stream()
                .filter(candidate -> candidate.revision() == revision)
                .findFirst()
                .orElseThrow(() -> new ReleaseNoteNotFoundException("error.release_note_not_found.revision"));
    }

    /**
     * One audience's note as a Markdown file named {@code <version>-<audience>-<language>.md}:
     * its latest revision, or, when a revision is named, that revision as
     * {@code <version>-<audience>-<language>.r<n>.md} (ADR-0046).
     */
    @Transactional(readOnly = true)
    ReleaseNoteFile noteFile(UUID organizationId, UUID projectId, UUID releaseId, UUID noteId, Integer revision) {
        Release release = find(organizationId, projectId, releaseId);
        AudienceReleaseNote note = noteRepository.findByIdAndReleaseIdAndOrganizationId(noteId, releaseId, organizationId)
                .orElseThrow(ReleaseNoteNotFoundException::new);
        // Anything but letters, digits, dots, dashes, and underscores in the version is replaced.
        String name = release.getVersion().replaceAll("[^A-Za-z0-9._-]", "-") + "-" + note.getAudienceCode() + "-"
                + note.getLanguage();
        if (revision == null) {
            return new ReleaseNoteFile(name + ".md", noteRevisions.latest(organizationId, note).content());
        }
        return new ReleaseNoteFile(name + ".r" + revision + ".md",
                noteRevision(organizationId, projectId, releaseId, noteId, revision).content());
    }

    /**
     * What each audience's note would say if the release were approved now, from the
     * current changes and templates. Nothing is stored; an empty release has no preview.
     */
    @Transactional(readOnly = true)
    List<AudienceNotePreview> previewNotes(UUID organizationId, UUID projectId, UUID releaseId) {
        Release release = find(organizationId, projectId, releaseId);
        List<ChangeView> changes = includedChanges(release);
        if (changes.isEmpty()) {
            return List.of();
        }
        String language = outputLanguageService.outputLanguage(organizationId).tag();
        ReleaseLinks links = links(release);
        IssueStatuses statuses = statuses(release);
        // A retired audience gets no note, so no preview either (ADR-0044).
        return audienceService.active(organizationId).stream()
                .map(audience -> new AudienceNotePreview(
                        audience.code(),
                        audience.displayName(),
                        render(release.getSummary(), changes, audience.templateBody(), audience.footerTemplateBody(), links,
                                audience.code(), language, audience.displayName(), statuses)
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    List<ReleaseAssignment> assignments(UUID organizationId, UUID projectId) {
        projectService.get(organizationId, projectId);
        Map<UUID, Release> releases = releaseRepository
                .findAllByOrganizationIdAndProjectIdOrderByCreatedAtDescIdDesc(organizationId, projectId)
                .stream()
                .collect(Collectors.toMap(Release::getId, Function.identity()));
        return releaseChangeRepository.findAllByOrganizationIdAndProjectId(organizationId, projectId).stream()
                .map(item -> {
                    Release release = releases.get(item.getReleaseId());
                    return new ReleaseAssignment(item.getChangeId(), release.getId(), release.getVersion(), release.getStatus());
                })
                .toList();
    }

    // One note per current audience and release note language, from a snapshot of the
    // audience's template and footer for that language.
    private List<AudienceReleaseNote> writeNotes(Release release, List<ChangeView> changes, Instant now) {
        // One note per active audience: a retired one gets none at this approval (ADR-0044).
        List<AudienceView> audiences = audienceService.active(release.getOrganizationId());
        List<AudienceReleaseNote> notes = new ArrayList<>();
        ReleaseLinks links = links(release);
        IssueStatuses statuses = statuses(release);
        for (String language : releaseLanguageService.targetLanguages(release.getOrganizationId())) {
            ReleaseNoteWriter.Localized localized = noteWriter.localize(release, changes, language, false,
                    audienceService.retiredCodes(release.getOrganizationId()));
            for (AudienceView audience : audiences) {
                String template = audience.templateFor(language);
                String footer = audience.footerFor(language);
                String content = render(localized.summary(), localized.changes(), template, footer, links, audience.code(),
                        language, audience.displayName(), statuses);
                notes.add(new AudienceReleaseNote(
                        UUID.randomUUID(),
                        release,
                        audience.id(),
                        audience.code(),
                        audience.displayName(),
                        language,
                        template,
                        footer,
                        content,
                        localized.status(),
                        localized.glossary(),
                        localized.foreignWords().forNote(audience.code(), content),
                        now
                ));
            }
        }
        return notes;
    }

    /**
     * Renders again the notes that follow their templates, in one language or all of
     * them, from the release's changes as they now read in each language.
     */
    private void rerenderNotes(Release release, List<ChangeView> changes, String onlyLanguage, boolean retry, Instant now) {
        Map<String, ReleaseNoteWriter.Localized> byLanguage = new LinkedHashMap<>();
        ReleaseLinks links = links(release);
        IssueStatuses statuses = statuses(release);
        List<AudienceReleaseNote> notes = notes(release);
        Set<String> untranslated = untranslated(release, notes);
        for (AudienceReleaseNote note : notes) {
            if (!note.isAutoRerender() || (onlyLanguage != null && !onlyLanguage.equals(note.getLanguage()))) {
                continue;
            }
            ReleaseNoteWriter.Localized localized = byLanguage.computeIfAbsent(note.getLanguage(),
                    language -> noteWriter.localize(release, changes, language, retry, untranslated));
            String content = render(localized.summary(), localized.changes(), note.getTemplateBodySnapshot(),
                    note.getFooterTemplateSnapshot(), links, note.getAudienceCode(), note.getLanguage(),
                    note.getAudienceName(), statuses);
            note.rerender(content, localized.status(), localized.glossary(),
                    localized.foreignWords().forNote(note.getAudienceCode(), content), now);
        }
        noteRepository.flush();
    }

    private static String render(
            String summary,
            List<ChangeView> changes,
            String templateBody,
            String footerBody,
            ReleaseLinks links,
            String audienceCode,
            String language,
            String audienceName,
            IssueStatuses statuses
    ) {
        try {
            return ReleaseNoteDigest.render(summary, changes, templateBody, footerBody, links, audienceCode, language,
                    statuses);
        } catch (AudienceTemplateRenderException exception) {
            throw new ReleaseNoteRenderException(audienceName, exception);
        }
    }

    // The release's version, the one it follows, and its links, from the database alone.
    private ReleaseLinks links(Release release) {
        return linkBuilder.links(
                release.getOrganizationId(),
                release.getProjectId(),
                release.getVersion(),
                previousVersion(release),
                release.getUpgradeGuideUrl()
        );
    }

    private String previousVersion(Release release) {
        return release.getPreviousReleaseId() == null
                ? null
                : releaseRepository.findByIdAndOrganizationIdAndProjectId(
                        release.getPreviousReleaseId(), release.getOrganizationId(), release.getProjectId())
                .map(Release::getVersion)
                .orElse(null);
    }

    private List<Release> published(UUID organizationId, UUID projectId) {
        return releaseRepository.findAllByOrganizationIdAndProjectIdAndStatusOrderByPublishedAtDescIdDesc(
                organizationId, projectId, ReleaseStatus.PUBLISHED);
    }

    // A release may follow only a published release of its own Project, never itself.
    private UUID previousRelease(UUID organizationId, UUID projectId, UUID previousReleaseId, UUID releaseId) {
        if (previousReleaseId == null) {
            return null;
        }
        boolean published = !previousReleaseId.equals(releaseId) && releaseRepository
                .findByIdAndOrganizationIdAndProjectId(previousReleaseId, organizationId, projectId)
                .filter(Release::isPublished)
                .isPresent();
        if (!published) {
            throw new InvalidPreviousReleaseException();
        }
        return previousReleaseId;
    }

    // The release's notes as their latest revisions read.
    private List<AudienceNoteView> noteViews(Release release) {
        return noteRevisions.latest(release.getOrganizationId(), release.getId(), notes(release));
    }

    private List<AudienceReleaseNote> notes(Release release) {
        return noteRepository.findAllByReleaseIdAndOrganizationIdOrderByAudienceNameAscAudienceCodeAscLanguageAsc(
                release.getId(),
                release.getOrganizationId()
        );
    }

    // Locks the release first, before any other row, in every transaction that writes it or
    // what belongs to it (#119): linked issues, notes, decisions, the read job. One order for
    // all of them, so they serialise rather than overwrite each other or deadlock.
    private Release lock(UUID organizationId, UUID projectId, UUID releaseId) {
        return releaseRepository.lockByIdAndOrganizationIdAndProjectId(releaseId, organizationId, projectId)
                .orElseThrow(ReleaseNotFoundException::new);
    }

    private Release find(UUID organizationId, UUID projectId, UUID releaseId) {
        return releaseRepository.findByIdAndOrganizationIdAndProjectId(releaseId, organizationId, projectId)
                .orElseThrow(ReleaseNotFoundException::new);
    }

    private List<ChangeView> includedChanges(Release release) {
        List<UUID> ids = releaseChangeRepository
                .findAllByReleaseIdAndOrganizationId(release.getId(), release.getOrganizationId())
                .stream()
                .map(ReleaseChange::getChangeId)
                .toList();
        return changeService.changes(release.getOrganizationId(), release.getProjectId(), ids);
    }

    // Change ID -> release ID for every change of the Project that is already in a release.
    private Map<UUID, UUID> membership(UUID organizationId, UUID projectId) {
        return releaseChangeRepository.findAllByOrganizationIdAndProjectId(organizationId, projectId)
                .stream()
                .collect(Collectors.toMap(ReleaseChange::getChangeId, ReleaseChange::getReleaseId));
    }

    private ReleaseView view(Release release, List<ChangeView> changes) {
        String previousVersion = previousVersion(release);
        List<ReleaseDecisionView> decisions = reviewRepository
                .findAllByReleaseIdAndOrganizationId(release.getId(), release.getOrganizationId())
                .stream()
                .map(ReleaseChangeReview::view)
                .toList();
        List<AudienceNoteView> notes = noteViews(release);
        Review review = review(release, changes);
        if (!release.isPublished()) {
            return view(release, previousVersion, changes, decisions, ReleaseNotePreview.sections(changes), null, notes,
                    review);
        }
        if (!notes.isEmpty()) {
            return view(release, previousVersion, changes, decisions, List.of(), null, notes, review);
        }
        // Published before audiences existed: shown from its single legacy note.
        LegacyReleaseNote legacy = legacyNoteRepository
                .findByReleaseIdAndOrganizationIdAndProjectId(
                        release.getId(),
                        release.getOrganizationId(),
                        release.getProjectId()
                )
                .orElseThrow(() -> new IllegalStateException("Published release " + release.getId() + " has no note."));
        return view(
                release,
                previousVersion,
                changes,
                decisions,
                objectMapper.readValue(legacy.getSections(), SECTIONS),
                legacy.getMarkdown(),
                List.of(),
                review
        );
    }

    // What the release's review knows beyond its changes and decisions (ADR-0041).
    private record Review(
            List<LinkedIssueStatusView> linkedIssues,
            String linkedIssueRead,
            List<FoldingSuggestion> foldingSuggestions,
            List<FoldDecisionView> foldDecisions,
            List<MissingNarrative> missingNarratives
    ) {
    }

    private Review review(Release release, List<ChangeView> changes) {
        Map<String, ReleaseLinkedIssue> rows = new LinkedHashMap<>();
        linkedIssueRepository.findAllByReleaseIdAndOrganizationId(release.getId(), release.getOrganizationId())
                .forEach(row -> rows.put(IssueStatuses.id(row.getTracker(), row.getIssueKey()), row));
        IssueStatuses statuses = IssueStatuses.of(List.copyOf(rows.values()));
        String read = linkedIssueReadRepository.findByReleaseIdAndOrganizationId(release.getId(), release.getOrganizationId())
                .map(job -> job.getStatus().name())
                .orElse(null);
        List<FoldDecisionView> decisions = foldDecisionRepository
                .findAllByReleaseIdAndOrganizationIdOrderByDecidedAtAscTrackerChangeIdAsc(
                        release.getId(), release.getOrganizationId())
                .stream()
                .map(ReleaseFoldDecision::view)
                .toList();
        // A published note is frozen, so nothing missing can be written into it any more.
        List<MissingNarrative> missing = release.getStatus() == ReleaseStatus.PUBLISHED
                ? List.of()
                : missingNarratives.of(release.getOrganizationId(), release.getProjectId(), changes);
        return new Review(linkedIssues(changes, statuses, rows), read, foldingSuggestions(release, changes), decisions,
                missing);
    }

    private ReleaseView view(
            Release release,
            String previousVersion,
            List<ChangeView> changes,
            List<ReleaseDecisionView> decisions,
            List<ReleaseNoteSection> sections,
            String markdown,
            List<AudienceNoteView> notes,
            Review review
    ) {
        return new ReleaseView(
                release.getId(),
                release.getProjectId(),
                release.getVersion(),
                release.getSummary(),
                release.getStatus(),
                release.getCreatedAt(),
                release.getUpdatedAt(),
                release.getPlannedReleaseAt(),
                release.getUpgradeGuideUrl(),
                release.getPreviousReleaseId(),
                previousVersion,
                changePlacements.place(release.getOrganizationId(), release.getProjectId(), changes),
                decisions,
                decisions.size(),
                sections,
                release.getApprovedAt(),
                release.getApproverName(),
                release.getPublishedAt(),
                release.getPublisherName(),
                markdown,
                notes,
                release.getStatus() == ReleaseStatus.APPROVED
                        ? publicationPreview.warnings(release.getOrganizationId(), release.getProjectId(), release.getId(), notes)
                        : List.of(),
                ReleaseView.glossaries(notes),
                review.linkedIssues(),
                review.linkedIssueRead(),
                review.foldingSuggestions(),
                review.foldDecisions(),
                review.missingNarratives(),
                ReleaseView.ChangeAfterApproval.of(release.getSummaryChangerName(), release.getSummaryChangedAt()),
                ReleaseView.ChangeAfterApproval.of(release.getUpgradeGuideChangerName(), release.getUpgradeGuideChangedAt())
        );
    }

    private static RuntimeException translate(DataIntegrityViolationException exception) {
        if (violates(exception, VERSION_CONSTRAINT)) {
            return new ReleaseVersionTakenException();
        }
        return exception;
    }

    private static boolean violates(DataIntegrityViolationException exception, String constraint) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(constraint)) {
                return true;
            }
        }
        return false;
    }
}
