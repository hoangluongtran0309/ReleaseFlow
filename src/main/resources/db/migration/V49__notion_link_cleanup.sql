-- #238, ADR-0024 amended 2026-12-31: Notion turns names such as README.md into links the note
-- doesn't have. After a Notion delivery or correction succeeded, the worker removes them in a step
-- of its own, whose state is recorded here beside the delivery and never changes its status.
-- NULL means there was no such step: the note names nothing Notion links, the action is not a
-- Notion one, or the delivery is from before this column. No existing row changes, so no page
-- already in Notion is touched.

ALTER TABLE automation_action_runs
    ADD COLUMN link_cleanup_status       VARCHAR(20),
    ADD COLUMN link_cleanup_removed      INTEGER,
    ADD COLUMN link_cleanup_remaining    INTEGER,
    ADD COLUMN link_cleanup_reason       VARCHAR(100),
    ADD COLUMN link_cleanup_claimed_at   TIMESTAMPTZ,
    ADD COLUMN link_cleanup_completed_at TIMESTAMPTZ,
    ADD CONSTRAINT automation_action_runs_link_cleanup_of_a_notion_delivery
        CHECK (link_cleanup_status IS NULL OR (action_type = 'NOTION' AND status = 'SUCCEEDED')),
    -- What each state says. SUPERSEDED: a correction wrote the whole page again before the step ran.
    -- A step that left links gives a reason; how many is unknown when the page was not read to its
    -- end, and what it removed is unknown when its worker stopped.
    ADD CONSTRAINT automation_action_runs_link_cleanup_consistent CHECK (CASE link_cleanup_status
        WHEN 'PENDING' THEN num_nonnulls(link_cleanup_removed, link_cleanup_remaining, link_cleanup_reason,
            link_cleanup_claimed_at, link_cleanup_completed_at) = 0
        WHEN 'RUNNING' THEN link_cleanup_claimed_at IS NOT NULL
            AND num_nonnulls(link_cleanup_removed, link_cleanup_remaining, link_cleanup_reason,
                link_cleanup_completed_at) = 0
        WHEN 'CLEAN' THEN link_cleanup_claimed_at IS NOT NULL AND link_cleanup_completed_at IS NOT NULL
            AND link_cleanup_removed IS NOT NULL AND link_cleanup_removed >= 0
            AND num_nonnulls(link_cleanup_remaining, link_cleanup_reason) = 0
        WHEN 'LINKS_REMAIN' THEN link_cleanup_claimed_at IS NOT NULL AND link_cleanup_completed_at IS NOT NULL
            AND link_cleanup_reason IS NOT NULL
            AND COALESCE(link_cleanup_removed, 0) >= 0 AND COALESCE(link_cleanup_remaining, 1) > 0
        WHEN 'SUPERSEDED' THEN link_cleanup_completed_at IS NOT NULL
            AND num_nonnulls(link_cleanup_removed, link_cleanup_remaining, link_cleanup_reason,
                link_cleanup_claimed_at) = 0
        ELSE link_cleanup_status IS NULL
            AND num_nonnulls(link_cleanup_removed, link_cleanup_remaining, link_cleanup_reason,
                link_cleanup_claimed_at, link_cleanup_completed_at) = 0
    END);

-- The few steps still to be taken or under way, for the worker's claim and its stale check.
CREATE INDEX automation_action_runs_link_cleanup_idx
    ON automation_action_runs (link_cleanup_status, completed_at)
    WHERE link_cleanup_status IN ('PENDING', 'RUNNING');
