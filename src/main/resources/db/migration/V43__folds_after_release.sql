-- ADR-0041, amended 2026-11-30 (#110, #74): a fold a reviewer chooses, and a reason for every
-- accepted fold, whichever its removal.

-- A reviewer's own fold has no evidence of its own: the person chose the code change.
ALTER TABLE release_fold_decisions DROP CONSTRAINT release_fold_decisions_evidence_known;
ALTER TABLE release_fold_decisions ADD CONSTRAINT release_fold_decisions_evidence_known
    CHECK (evidence IN ('LINKED_KEY', 'CONFIRMED_DUPLICATE', 'CHOSEN'));

-- A dismissal ends a tracker change's suggestions in its release, yet a person may still fold it
-- into another code change, so a decision is one per pair, and an acceptance one per tracker
-- change and release.
ALTER TABLE release_fold_decisions DROP CONSTRAINT release_fold_decisions_pk;
ALTER TABLE release_fold_decisions ADD CONSTRAINT release_fold_decisions_pk
    PRIMARY KEY (release_id, tracker_change_id, code_change_id);
CREATE UNIQUE INDEX release_fold_decisions_one_acceptance
    ON release_fold_decisions (release_id, tracker_change_id)
    WHERE decision = 'ACCEPTED';

-- What V35 checked stays checked over every row: an acceptance has a removal, a dismissal has
-- neither a removal nor a reason, and an exclusion has a reason.
ALTER TABLE release_fold_decisions DROP CONSTRAINT release_fold_decisions_removal;
ALTER TABLE release_fold_decisions ADD CONSTRAINT release_fold_decisions_removal CHECK (
    (decision = 'ACCEPTED') = (removal IS NOT NULL)
    AND (removal IS NULL OR removal IN ('REJECTED', 'EXCLUDED'))
    AND (removal IS NOT NULL OR reason IS NULL)
    AND (removal IS DISTINCT FROM 'EXCLUDED' OR reason IS NOT NULL)
);

-- Every acceptance has a reason from now on, a reject included. NOT VALID: Postgres checks it on
-- every row inserted or updated from here, and not on the rows already there, so a reject
-- recorded before keeps the empty reason it was decided with rather than one nobody gave. It is
-- never validated, since that would fail on those rows.
ALTER TABLE release_fold_decisions ADD CONSTRAINT release_fold_decisions_acceptance_reason
    CHECK (decision <> 'ACCEPTED' OR reason IS NOT NULL) NOT VALID;
