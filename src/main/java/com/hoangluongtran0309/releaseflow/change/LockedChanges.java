package com.hoangluongtran0309.releaseflow.change;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Locks a change and reads it again under the lock (ADR-0048). A change this transaction already
 * loaded would otherwise keep the values it was first read with, so a review committed by another
 * transaction before the lock was taken would be overwritten, and its history row would say the
 * wrong thing. What this transaction changed is written first, so the second read keeps it.
 */
@Component
class LockedChanges {

    private final ChangeRepository changeRepository;

    @PersistenceContext
    private EntityManager entityManager;

    LockedChanges(ChangeRepository changeRepository) {
        this.changeRepository = changeRepository;
    }

    Change lock(UUID changeId, UUID organizationId, UUID projectId) {
        Change change = changeRepository.findByIdAndOrganizationIdAndProjectId(changeId, organizationId, projectId)
                .orElseThrow(ChangeNotFoundException::new);
        entityManager.flush();
        entityManager.refresh(change, LockModeType.PESSIMISTIC_WRITE);
        return change;
    }
}
