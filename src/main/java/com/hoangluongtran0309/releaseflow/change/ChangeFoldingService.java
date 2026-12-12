package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.jira.LinkedIssue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * What folding a tracker change into a code change of the same release needs from changes
 * (ADR-0041): the pairs a person confirmed as duplicates, and keeping a folded issue as a
 * code change's linked context. Every query is scoped by Organization and Project.
 */
@Service
public class ChangeFoldingService {

    private final ChangeRepository changeRepository;
    private final DuplicateCandidateRepository duplicateRepository;
    private final LockedChanges lockedChanges;

    ChangeFoldingService(
            ChangeRepository changeRepository,
            DuplicateCandidateRepository duplicateRepository,
            LockedChanges lockedChanges
    ) {
        this.changeRepository = changeRepository;
        this.duplicateRepository = duplicateRepository;
        this.lockedChanges = lockedChanges;
    }

    /** A pair of changes a person confirmed as possible duplicates (ADR-0013). */
    public record ConfirmedDuplicate(UUID changeId, UUID duplicateOfId, String deciderName) {

        public boolean pairs(UUID first, UUID second) {
            return (changeId.equals(first) && duplicateOfId.equals(second))
                    || (changeId.equals(second) && duplicateOfId.equals(first));
        }
    }

    /** The confirmed duplicates both of whose changes are among these. */
    @Transactional(readOnly = true)
    public List<ConfirmedDuplicate> confirmedDuplicates(UUID organizationId, UUID projectId, Collection<UUID> changeIds) {
        Set<UUID> among = Set.copyOf(changeIds);
        return duplicateRepository
                .findAllByOrganizationIdAndProjectIdAndStatus(organizationId, projectId, DuplicateCandidateStatus.CONFIRMED)
                .stream()
                .filter(candidate -> among.contains(candidate.getChangeId()) && among.contains(candidate.getDuplicateOfId()))
                .map(candidate -> new ConfirmedDuplicate(candidate.getChangeId(), candidate.getDuplicateOfId(),
                        candidate.getDeciderName()))
                .toList();
    }

    /**
     * Locks a fold's code change and tracker change, in ascending ID (ADR-0048): a transaction that
     * locks more than one change takes them in that order, after the release. Answers both as they
     * are under the locks, keyed by ID, so the fold reads their flags only once nothing else can
     * review them.
     */
    @Transactional
    public Map<UUID, ChangeView> lockForFold(UUID organizationId, UUID projectId, UUID codeChangeId, UUID trackerChangeId) {
        Map<UUID, ChangeView> locked = new HashMap<>();
        for (UUID changeId : Stream.of(codeChangeId, trackerChangeId).sorted().toList()) {
            locked.put(changeId, ChangeView.from(lockedChanges.lock(changeId, organizationId, projectId)));
        }
        return locked;
    }

    /** Keeps the issue as the code change's linked context, unless it already holds it. */
    @Transactional
    public ChangeView foldIssue(UUID organizationId, UUID projectId, UUID codeChangeId, LinkedIssue issue) {
        Change change = changeRepository.lockByIdAndOrganizationIdAndProjectId(codeChangeId, organizationId, projectId)
                .orElseThrow(ChangeNotFoundException::new);
        change.foldIssue(issue);
        return ChangeView.from(change);
    }
}
