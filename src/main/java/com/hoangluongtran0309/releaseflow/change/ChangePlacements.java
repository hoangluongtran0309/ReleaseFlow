package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.jira.LinkedIssue;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Says where each change went (ADR-0041, amended 2026-11-30): its release, the folds that took a
 * tracker change out of one, and the published code changes that already carry a tracker
 * change's work. Read from stored rows of the change's own Organization and Project; it calls no
 * provider, and it decides nothing.
 */
@Service
public class ChangePlacements {

    private static final String PUBLISHED = "PUBLISHED";

    private final ChangeRepository changeRepository;
    private final DuplicateCandidateRepository duplicateRepository;

    ChangePlacements(ChangeRepository changeRepository, DuplicateCandidateRepository duplicateRepository) {
        this.changeRepository = changeRepository;
        this.duplicateRepository = duplicateRepository;
    }

    /** The same changes, in the same order, each with its placement. */
    @Transactional(readOnly = true)
    public List<ChangeView> place(UUID organizationId, UUID projectId, List<ChangeView> changes) {
        if (changes.isEmpty()) {
            return List.of();
        }
        Map<UUID, Placed> placed = new HashMap<>();
        for (Object[] row : changeRepository.findReleasePlacements(organizationId, projectId)) {
            placed.put((UUID) row[0], new Placed(new ChangePlacement.InRelease((UUID) row[1], (String) row[2],
                    (String) row[3]), instant(row[4])));
        }
        boolean anyTracker = changes.stream().anyMatch(ChangePlacements::tracker);
        List<Object[]> foldRows = anyTracker ? changeRepository.findAcceptedFolds(organizationId, projectId) : List.of();

        // The code changes a tracker change's evidence can name: published ones, and folded-into ones.
        Set<UUID> published = placed.entrySet().stream()
                .filter(entry -> PUBLISHED.equals(entry.getValue().release().status()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        Set<UUID> wanted = new HashSet<>(anyTracker ? published : Set.of());
        foldRows.forEach(row -> wanted.add((UUID) row[3]));
        Map<UUID, ChangeView> code = wanted.isEmpty() ? Map.of() : changeRepository
                .findAllByOrganizationIdAndProjectIdAndIdInOrderByMergedAtAscIdAsc(organizationId, projectId, wanted)
                .stream()
                .map(ChangeView::from)
                .collect(Collectors.toMap(ChangeView::id, view -> view));

        Map<UUID, List<ChangePlacement.FoldedOut>> folds = new LinkedHashMap<>();
        for (Object[] row : foldRows) {
            ChangeView into = code.get((UUID) row[3]);
            folds.computeIfAbsent((UUID) row[0], key -> new ArrayList<>()).add(new ChangePlacement.FoldedOut(
                    (UUID) row[1], (String) row[2], (UUID) row[3], into == null ? null : into.reference(),
                    (String) row[4], (String) row[5], (String) row[6], instant(row[7])));
        }
        List<ChangeView> shippedCode = anyTracker ? published.stream()
                .map(code::get)
                .filter(view -> view != null && !tracker(view))
                .sorted(Comparator.comparing((ChangeView view) -> placed.get(view.id()).publishedAt(),
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ChangeView::mergedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ChangeView::id))
                .toList() : List.of();
        List<DuplicateCandidate> duplicates = shippedCode.isEmpty() ? List.of() : duplicateRepository
                .findAllByOrganizationIdAndProjectIdAndStatus(organizationId, projectId, DuplicateCandidateStatus.CONFIRMED);

        List<ChangeView> result = new ArrayList<>(changes.size());
        for (ChangeView change : changes) {
            Placed where = placed.get(change.id());
            List<ChangePlacement.ShippedWith> shipped = tracker(change)
                    ? shippedWith(change, shippedCode, duplicates, placed)
                    : List.of();
            result.add(change.withPlacement(new ChangePlacement(where == null ? null : where.release(),
                    folds.getOrDefault(change.id(), List.of()), shipped)));
        }
        return List.copyOf(result);
    }

    /** One change with its placement. */
    @Transactional(readOnly = true)
    public ChangeView place(UUID organizationId, UUID projectId, ChangeView change) {
        return place(organizationId, projectId, List.of(change)).getFirst();
    }

    // A published code change holds the tracker change's key from the same tracker, or a person
    // confirmed the two as duplicates. An accepted fold adds the key, so a folded story counts.
    private static List<ChangePlacement.ShippedWith> shippedWith(ChangeView tracker, List<ChangeView> shippedCode,
                                                                 List<DuplicateCandidate> duplicates,
                                                                 Map<UUID, Placed> placed) {
        String key = tracker.reference();
        String trackerType = tracker.sourceType() == SourceType.LINEAR ? LinkedIssue.LINEAR : LinkedIssue.JIRA;
        List<ChangePlacement.ShippedWith> shipped = new ArrayList<>();
        for (ChangeView code : shippedCode) {
            boolean linked = code.linkedIssues().stream()
                    .anyMatch(issue -> issue.key().equalsIgnoreCase(key) && issue.trackerOrJira().equals(trackerType));
            boolean duplicate = duplicates.stream().anyMatch(candidate ->
                    (candidate.getChangeId().equals(tracker.id()) && candidate.getDuplicateOfId().equals(code.id()))
                            || (candidate.getChangeId().equals(code.id()) && candidate.getDuplicateOfId().equals(tracker.id())));
            if (linked || duplicate) {
                ChangePlacement.InRelease release = placed.get(code.id()).release();
                shipped.add(new ChangePlacement.ShippedWith(code.id(), code.reference(), release.id(), release.version()));
            }
        }
        return List.copyOf(shipped);
    }

    private static boolean tracker(ChangeView change) {
        return change.sourceType() == SourceType.JIRA || change.sourceType() == SourceType.LINEAR;
    }

    private static Instant instant(Object value) {
        return switch (value) {
            case null -> null;
            case Instant instant -> instant;
            case OffsetDateTime offset -> offset.toInstant();
            case Timestamp timestamp -> timestamp.toInstant();
            default -> throw new IllegalStateException("Unexpected time " + value.getClass());
        };
    }

    private record Placed(ChangePlacement.InRelease release, Instant publishedAt) {
    }
}
