-- ADR-0048: every review of a change is kept. A change's own reviewed_by, reviewer_name, and
-- reviewed_at stay, and always equal its latest row here.

CREATE TABLE change_reviews (
    id UUID PRIMARY KEY,
    change_id UUID NOT NULL,
    organization_id UUID NOT NULL,
    project_id UUID NOT NULL,
    reviewer_id UUID NOT NULL,
    reviewer_name VARCHAR(120) NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    origin VARCHAR(30) NOT NULL,
    -- The release's ID and its version then, with no foreign key: a discarded release still
    -- reads as the version it had.
    release_id UUID,
    release_version VARCHAR(50),
    decision VARCHAR(10),
    note TEXT,
    folded_change_id UUID,
    category VARCHAR(64) NOT NULL,
    category_display_name VARCHAR(120) NOT NULL,
    category_group VARCHAR(20) NOT NULL,
    breaking BOOLEAN NOT NULL,
    security BOOLEAN NOT NULL,
    corrected BOOLEAN,
    -- No ON DELETE action: nothing in the product deletes a change or a member (ADR-0048).
    CONSTRAINT change_reviews_change_fk
        FOREIGN KEY (change_id, organization_id, project_id)
        REFERENCES changes (id, organization_id, project_id),
    CONSTRAINT change_reviews_reviewer_fk
        FOREIGN KEY (reviewer_id, organization_id)
        REFERENCES app_users (id, organization_id),
    -- A fold's row names only a change of the same Project, as V36's does.
    CONSTRAINT change_reviews_folded_change_fk
        FOREIGN KEY (folded_change_id, organization_id, project_id)
        REFERENCES changes (id, organization_id, project_id),
    CONSTRAINT change_reviews_origin_known CHECK (
        origin IN ('INBOX', 'RELEASE_DECISION', 'RELEASE_FOLD', 'RECORDED_BEFORE_HISTORY')
    ),
    CONSTRAINT change_reviews_origin_columns CHECK (
        (release_id IS NOT NULL) = (origin IN ('RELEASE_DECISION', 'RELEASE_FOLD'))
        AND (release_id IS NULL) = (release_version IS NULL)
        AND (decision IS NOT NULL) = (origin = 'RELEASE_DECISION')
        AND (note IS NULL OR origin = 'RELEASE_DECISION')
        AND (folded_change_id IS NOT NULL) = (origin = 'RELEASE_FOLD')
    ),
    CONSTRAINT change_reviews_decision_known CHECK (decision IN ('APPROVE', 'EDIT')),
    CONSTRAINT change_reviews_note_valid CHECK (
        note IS NULL OR (BTRIM(note) <> '' AND char_length(note) <= 2000)
    ),
    CONSTRAINT change_reviews_category_valid CHECK (
        category ~ '^[A-Z][A-Z0-9_]*$'
        AND BTRIM(category_display_name) <> ''
        AND category_group IN ('FEATURE', 'FIX', 'PERFORMANCE', 'DOCUMENTATION', 'MAINTENANCE', 'OTHER')
        AND (category <> 'UNKNOWN' OR category_group = 'OTHER')
    ),
    CONSTRAINT change_reviews_corrected_recorded CHECK (
        (corrected IS NULL) = (origin = 'RECORDED_BEFORE_HISTORY')
    )
);

CREATE INDEX change_reviews_change_time ON change_reviews (change_id, reviewed_at DESC);

-- Every change reviewed before history began, as it stands now, under its latest review.
INSERT INTO change_reviews (
    id, change_id, organization_id, project_id, reviewer_id, reviewer_name, reviewed_at, origin,
    category, category_display_name, category_group, breaking, security
)
SELECT gen_random_uuid(), id, organization_id, project_id, reviewed_by, reviewer_name, reviewed_at,
       'RECORDED_BEFORE_HISTORY', category, category_display_name, category_group, breaking, security
FROM changes
WHERE reviewed_at IS NOT NULL;

-- A review is never changed or removed, whatever asks: an update, a delete, or a delete some
-- other table's cascade would make.
CREATE FUNCTION reject_change_review_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'Change reviews are append-only (review % of change %).', OLD.id, OLD.change_id
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER change_reviews_append_only
    BEFORE UPDATE OR DELETE ON change_reviews
    FOR EACH ROW EXECUTE FUNCTION reject_change_review_mutation();

-- A change whose review takes a new value commits only with the history row of that review.
CREATE FUNCTION require_change_review_recorded() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM change_reviews
        WHERE change_id = NEW.id
          AND reviewed_at = NEW.reviewed_at
          AND reviewer_id = NEW.reviewed_by
          AND reviewer_name = NEW.reviewer_name
    ) THEN
        RAISE EXCEPTION 'The review of change % at % has no history row.', NEW.id, NEW.reviewed_at
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER changes_review_in_history
    AFTER UPDATE OF reviewed_at, reviewed_by ON changes
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
    WHEN (NEW.reviewed_at IS NOT NULL
        AND (OLD.reviewed_at IS DISTINCT FROM NEW.reviewed_at OR OLD.reviewed_by IS DISTINCT FROM NEW.reviewed_by))
    EXECUTE FUNCTION require_change_review_recorded();
