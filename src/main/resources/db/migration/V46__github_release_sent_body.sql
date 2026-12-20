-- ADR-0046, amended 2026-12-13, part 9: the SHA-256 of the body a GitHub Release action run
-- sends, in lowercase hexadecimal over the body with \n line endings, recorded with its outcome
-- whenever the write was made. A correction compares the release it reads with the delivery it
-- corrects by it, so an upgrade that rewords the correction line never refuses a release nobody
-- touched. Only a GitHub Release action run has one, and no existing row changes: a delivery
-- from before this column was a first delivery, whose body a correction rebuilds.

ALTER TABLE automation_action_runs ADD COLUMN sent_body_sha256 VARCHAR(64);

ALTER TABLE automation_action_runs ADD CONSTRAINT automation_action_runs_sent_body_check
    CHECK (sent_body_sha256 IS NULL
        OR (action_type = 'GITHUB_RELEASE' AND sent_body_sha256 ~ '^[0-9a-f]{64}$'));
