-- ADR-0036, amended 2026-11-30 (#126): how many texts used the glossary, beside whether they all did.
-- A text is one field a translation job holds. Nothing is backfilled: a count recorded before
-- V44 is unknown, and stays null, so those releases read as they always have.

-- A job's texts are its input; this counts those translated without the glossary it asked for.
ALTER TABLE translation_jobs
    ADD COLUMN glossary_texts_without INTEGER,
    ADD CONSTRAINT translation_jobs_glossary_texts_without_counted CHECK (
        glossary_texts_without IS NULL
        OR (glossary_texts_without >= 0
            AND glossary_outcome IS NOT NULL
            AND (glossary_outcome <> 'applied' OR glossary_texts_without = 0))
    );

-- A note and a revision keep the counts of the translations behind them beside their status.
ALTER TABLE release_audience_notes
    ADD COLUMN glossary_texts INTEGER,
    ADD COLUMN glossary_texts_without INTEGER,
    ADD CONSTRAINT release_audience_notes_glossary_texts_counted CHECK (
        (glossary_texts IS NULL) = (glossary_texts_without IS NULL)
        AND (glossary_texts IS NULL
            OR (glossary_texts_without BETWEEN 0 AND glossary_texts
                AND glossary_status IN ('APPLIED', 'NOT_APPLIED')
                AND (glossary_status <> 'APPLIED' OR glossary_texts_without = 0)))
    );

ALTER TABLE release_note_revisions
    ADD COLUMN glossary_texts INTEGER,
    ADD COLUMN glossary_texts_without INTEGER,
    ADD CONSTRAINT release_note_revisions_glossary_texts_counted CHECK (
        (glossary_texts IS NULL) = (glossary_texts_without IS NULL)
        AND (glossary_texts IS NULL
            OR (glossary_texts_without BETWEEN 0 AND glossary_texts
                AND glossary_status IN ('APPLIED', 'NOT_APPLIED')
                AND (glossary_status <> 'APPLIED' OR glossary_texts_without = 0)))
    );
