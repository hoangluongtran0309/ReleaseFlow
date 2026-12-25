-- The presets print a migration step whatever the relevance, and the end-user one prints a
-- conditional step (ADR-0035, amended 2026-12-25). A preset's template that is still exactly the
-- one shipped from 1.1.0 to 1.5.1, in any language, becomes the new one. This replaces text
-- somebody may have read, so nothing but an exact match changes: not a template that differs by
-- one character, not one from 1.0.x, and not a custom audience's, even one identical to a shipped
-- one. A retired preset's template is replaced like any other. Names, intents, footers, and the
-- templates that notes keep are untouched, and updated_at stays, since no person edited anything.
CREATE TEMPORARY TABLE shipped_templates (old_body TEXT PRIMARY KEY, new_body TEXT NOT NULL) ON COMMIT DROP;

WITH labels (why, detail, implementation, limitations, required, conditional, recommended, unspecified) AS (
    VALUES
        ('Why', 'Detail', 'Implementation', 'Limitations',
         'Required step', 'If it applies to you', 'Recommended step', 'Migration'),
        ('Lý do', 'Chi tiết', 'Cách triển khai', 'Giới hạn',
         'Bước bắt buộc', 'Nếu áp dụng cho bạn', 'Bước khuyến nghị', 'Cách chuyển đổi')
),
parts AS (
    SELECT
        E'- **{{headline}}**{{#narrative}} — {{.}}{{/narrative}}\n' AS headline,
        E'- **{{headline}}** ([{{reference}}]({{pullRequestUrl}})){{#narrative}} — {{.}}{{/narrative}}\n' AS linked,
        E'{{^brief}}\n' AS full_only,
        E'{{/brief}}\n' AS end_full_only,
        E'{{#whyChanged}}\n  - ' || why || E': {{.}}\n{{/whyChanged}}\n' AS why,
        E'{{#technicalDetail}}\n  - ' || detail || E': {{.}}\n{{/technicalDetail}}\n' AS detail,
        E'{{#technicalDetail}}\n  - ' || implementation || E': {{.}}\n{{/technicalDetail}}\n' AS implementation,
        E'{{#limitations}}\n  - ' || limitations || E': {{.}}\n{{/limitations}}\n' AS limitations,
        E'{{#migrationRequired}}\n  - ' || required || E': {{migrationStep}}\n{{/migrationRequired}}\n' AS required,
        E'{{#migrationConditional}}\n  - ' || conditional || E': {{migrationStep}}\n{{/migrationConditional}}\n' AS conditional,
        E'{{#migrationRecommended}}\n  - ' || recommended || E': {{migrationStep}}\n{{/migrationRecommended}}\n'
            || E'{{#migrationUnspecified}}\n  - ' || unspecified || E': {{migrationStep}}\n{{/migrationUnspecified}}\n' AS others
    FROM labels
)
INSERT INTO shipped_templates (old_body, new_body)
-- operator
SELECT linked || full_only || why || detail || limitations || end_full_only
           || required || full_only || conditional || others || end_full_only,
       linked || full_only || why || detail || limitations || end_full_only
           || required || conditional || others
FROM parts
UNION ALL
-- contributor
SELECT linked || full_only || why || implementation || limitations || end_full_only
           || required || full_only || conditional || others || end_full_only,
       linked || full_only || why || implementation || limitations || end_full_only
           || required || conditional || others
FROM parts
UNION ALL
-- support
SELECT linked || required || full_only || conditional || others || limitations || end_full_only,
       linked || required || conditional || others || full_only || limitations || end_full_only
FROM parts
UNION ALL
-- end_user
SELECT headline || required,
       headline || required || conditional
FROM parts;

UPDATE audience_definitions a
SET template_body = t.new_body
FROM shipped_templates t
WHERE a.preset
  AND a.template_body = t.old_body;

UPDATE audience_template_variants v
SET template_body = t.new_body
FROM audience_definitions a, shipped_templates t
WHERE a.id = v.audience_id
  AND a.preset
  AND v.template_body = t.old_body;

DROP TABLE shipped_templates;
