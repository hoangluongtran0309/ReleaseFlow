-- ADR-0036, amended 2026-12-22 (#112): the words a Vietnamese note's translations may have left
-- in another language, such as "skript", each once and as DeepL wrote it, for reviewers. NULL means
-- not checked: another language, a note or revision a person wrote, or one written before V47,
-- which is not backfilled; an empty array means checked and nothing found.

ALTER TABLE release_audience_notes
    ADD COLUMN foreign_words TEXT[],
    -- What a person wrote is not a translation to check.
    ADD CONSTRAINT release_audience_notes_foreign_words_rendered CHECK (foreign_words IS NULL OR auto_rerender);

ALTER TABLE release_note_revisions
    ADD COLUMN foreign_words TEXT[],
    ADD CONSTRAINT release_note_revisions_foreign_words_rendered CHECK (
        foreign_words IS NULL OR origin IN ('RENDERED', 'TRANSLATED')
    );
