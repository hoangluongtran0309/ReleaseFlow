-- #112, ADR-0049 as amended on 2027-01-01: a term check compares one release's texts with their
-- translations in one language, in one AI request an administrator asks for. An ask writes its row
-- and the worker completes it; the row holds the request's hash, estimate, and reported tokens, and
-- the terms it found with the texts they cite. It is evidence for reviewers: nothing reads it but
-- the release page and the authenticated API. No existing row or column changes.

CREATE TABLE release_term_checks (
    id                  UUID PRIMARY KEY,
    organization_id     UUID         NOT NULL,
    project_id          UUID         NOT NULL,
    release_id          UUID         NOT NULL,
    source_language     VARCHAR(16)  NOT NULL,
    target_language     VARCHAR(16)  NOT NULL,
    status              VARCHAR(20)  NOT NULL,
    -- SHA-256 of the user message alone, so a new version of the prompt does not make a stored
    -- result look as if the translations had changed.
    input_hash          VARCHAR(64)  NOT NULL,
    text_count          INTEGER      NOT NULL,
    estimated_tokens    INTEGER      NOT NULL,
    requested_by        UUID         NOT NULL,
    requester_name      VARCHAR(120) NOT NULL,
    requested_at        TIMESTAMPTZ  NOT NULL,
    claimed_at          TIMESTAMPTZ,
    completed_at        TIMESTAMPTZ,
    ai_provider         VARCHAR(20),
    ai_model            VARCHAR(200),
    -- As the provider reported them, for a failed check too: an answer that was refused or cut
    -- off may still be billed.
    input_tokens        BIGINT,
    output_tokens       BIGINT,
    -- The cited texts, each once, and the terms whose forms cite them by ID.
    terms               JSONB,
    -- The terms the glossary already holds, each with the entry that left it out.
    left_out            JSONB,
    failure_code        VARCHAR(40),
    failure_http_status INTEGER,
    CONSTRAINT release_term_checks_release_fk FOREIGN KEY (release_id, organization_id, project_id)
        REFERENCES releases (id, organization_id, project_id) ON DELETE CASCADE,
    CONSTRAINT release_term_checks_requester_fk FOREIGN KEY (requested_by, organization_id)
        REFERENCES app_users (id, organization_id),
    CONSTRAINT release_term_checks_status_known CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT release_term_checks_languages_differ CHECK (source_language <> target_language),
    CONSTRAINT release_term_checks_input_hash_hex CHECK (input_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT release_term_checks_sizes_positive CHECK (text_count > 0 AND estimated_tokens > 0),
    CONSTRAINT release_term_checks_tokens_not_negative CHECK (input_tokens >= 0 AND output_tokens >= 0),
    CONSTRAINT release_term_checks_provider_known CHECK (ai_provider IN ('openai', 'anthropic', 'deepseek')),
    CONSTRAINT release_term_checks_claim CHECK (
        (claimed_at IS NULL) = (ai_provider IS NULL) AND (claimed_at IS NULL) = (ai_model IS NULL)
    ),
    CONSTRAINT release_term_checks_failure_known CHECK (failure_code IN (
        'TIMEOUT', 'UNREACHABLE', 'HTTP_STATUS', 'REFUSED', 'INCOMPLETE', 'INVALID', 'TEXTS_CHANGED', 'STALLED'
    )),
    CONSTRAINT release_term_checks_http_status CHECK (
        (failure_http_status IS NOT NULL) = (failure_code IS NOT NULL AND failure_code = 'HTTP_STATUS')
    ),
    CONSTRAINT release_term_checks_state CHECK (
        CASE status
            WHEN 'PENDING' THEN claimed_at IS NULL AND completed_at IS NULL AND terms IS NULL
                AND left_out IS NULL AND failure_code IS NULL
            WHEN 'RUNNING' THEN claimed_at IS NOT NULL AND completed_at IS NULL AND terms IS NULL
                AND left_out IS NULL AND failure_code IS NULL
            WHEN 'SUCCEEDED' THEN claimed_at IS NOT NULL AND completed_at IS NOT NULL AND terms IS NOT NULL
                AND left_out IS NOT NULL AND failure_code IS NULL
            WHEN 'FAILED' THEN completed_at IS NOT NULL AND terms IS NULL AND left_out IS NULL
                AND failure_code IS NOT NULL
        END
    )
);

-- One check per release and language at a time.
CREATE UNIQUE INDEX release_term_checks_one_running ON release_term_checks (release_id, target_language)
    WHERE status IN ('PENDING', 'RUNNING');
-- What the worker claims next, and closes when it stalled.
CREATE INDEX release_term_checks_open_idx ON release_term_checks (requested_at)
    WHERE status IN ('PENDING', 'RUNNING');
-- The latest check of each language, which the release page shows.
CREATE INDEX release_term_checks_latest_idx ON release_term_checks (release_id, target_language, requested_at DESC);
