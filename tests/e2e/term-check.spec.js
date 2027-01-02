// Terms translated more than one way (ADR-0049, #112), on the release page. Every AI provider stays
// unconfigured in the suite, so a check is written as its worker would leave it: one under way, whose
// page reloads by itself when the answer arrives, then its result, then a failure. Nothing offers to
// ask without a provider. Run in both interface languages, each state checked by Axe.
import { test, expect } from '@playwright/test';
import {
  deliver, expectNoAccessibilityViolations, projectWithGitHubSource, registerAndSignIn, runSql, waitUntilProcessed,
} from './support.js';

const FINDINGS = {
  texts: [
    { id: 't1', source: 'The client checks the store before it starts.', translation: 'Máy khách kiểm tra kho trước khi bắt đầu.' },
    { id: 't2', source: 'Clients retry a lost connection.', translation: 'Khách hàng thử lại khi mất kết nối.' },
  ],
  terms: [{ term: 'client', forms: [{ form: 'Máy khách', texts: ['t1'] }, { form: 'Khách hàng', texts: ['t2'] }] }],
};

for (const language of ['en', 'vi']) {
  test(`a term check is followed to its result and its failure (${language})`, async ({ page, request, context, baseURL }) => {
    test.setTimeout(180_000);
    const en = language === 'en';
    await registerAndSignIn(page);
    await page.goto('/audiences');
    await page.locator('#targetLanguages').fill('en, vi');
    await page.locator('#release-languages button[type="submit"]').click();
    const source = await projectWithGitHubSource(page);
    await deliver(request, source, 1, 'feat: add a table export');
    await waitUntilProcessed(page, source.project.id, 1);

    await page.goto(`/releases?project=${source.project.id}`);
    await page.getByLabel(/^version/i).fill('1.0.0');
    await page.getByRole('button', { name: /create release/i }).click();
    await page.getByRole('button', { name: /^add all available$/i }).click();
    await page.getByRole('button', { name: /^request review$/i }).click();
    const releaseUrl = page.url();
    const details = page.locator('details[id^="summary-"]').first();
    if (!(await details.evaluate((element) => element.open))) {
      await details.locator('summary').first().click();
    }
    const form = page.getByRole('form', { name: /edit change summary/i });
    await form.locator('textarea[name="whatChanged"]').fill('The client checks the store before it starts.');
    await form.getByRole('button', { name: /save summary/i }).click();
    await page.locator('li[id^="review-"]').first().getByRole('button', { name: /^approve as shown$/i }).click();
    await page.locator('#approve-release summary').click();
    await page.locator('#approve-release button[type="submit"]').click();
    await expect(async () => {
      const notes = await (await page.request.get(`/api${new URL(releaseUrl).pathname}/notes`)).json();
      expect(notes.length).toBeGreaterThan(0);
      expect(notes.every((note) => note.translationStatus === 'READY')).toBe(true);
    }).toPass({ timeout: 90_000 });

    // With no provider and no earlier check, the page says nothing of it.
    await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
    await page.goto(releaseUrl);
    await expect(page.locator('#term-checks')).toHaveCount(0);

    const releaseId = new URL(releaseUrl).pathname.split('/').pop();
    runSql(baseURL, `INSERT INTO release_term_checks (id, organization_id, project_id, release_id, source_language,
        target_language, status, input_hash, text_count, estimated_tokens, requested_by, requester_name, requested_at,
        claimed_at, ai_provider, ai_model)
      SELECT gen_random_uuid(), r.organization_id, r.project_id, r.id, 'en', 'vi', 'RUNNING', repeat('a', 64), 2, 900,
        u.id, u.display_name, now(), now(), 'openai', 'gpt-test'
      FROM releases r JOIN app_users u ON u.organization_id = r.organization_id WHERE r.id = '${releaseId}';`);
    await page.goto(releaseUrl);
    const section = page.locator('#term-check-vi');
    await expect(section).toContainText(en ? 'Checking terms in Vietnamese.' : 'Đang kiểm tra thuật ngữ cho tiếng Việt.');
    await expectNoAccessibilityViolations(page, `a term check under way (${language})`);

    // The page follows it: nobody reloads it.
    runSql(baseURL, `UPDATE release_term_checks SET status = 'SUCCEEDED', completed_at = now(), input_tokens = 1200,
      output_tokens = 80, terms = '${JSON.stringify(FINDINGS)}', left_out = '[{"term":"stores","entry":"store"}]'
      WHERE release_id = '${releaseId}';`);
    await expect(section.getByText('client', { exact: true })).toBeVisible({ timeout: 30_000 });
    const way = section.locator('details', { hasText: 'Máy khách' }).first();
    await expect(way.getByText('Máy khách kiểm tra kho trước khi bắt đầu.')).toBeHidden();
    await way.locator('summary').click();
    await expect(way.getByText('Máy khách kiểm tra kho trước khi bắt đầu.')).toBeVisible();
    await expect(section).toContainText(en ? 'stores: the glossary holds store' : 'stores: bảng thuật ngữ đã có store');
    await expect(section).toContainText(en ? 'The notes have changed since.' : 'Các note đã thay đổi kể từ đó.');
    await expect(section.getByRole('button')).toHaveCount(0);
    await expectNoAccessibilityViolations(page, `a term check's result (${language})`);

    // Each way fills in the glossary's own form, and only saving adds it.
    await section.getByRole('link', { name: en ? 'Add to the glossary: client as Máy khách' : 'Thêm vào bảng thuật ngữ: client thành Máy khách' }).click();
    await expect(page.locator('#sourceTerm')).toHaveValue('client');
    await expect(page.locator('#targetTerm')).toHaveValue('Máy khách');
    await expect(page.locator('#sourceLanguage')).toHaveValue('en');
    await expect(page.locator('#targetLanguage')).toHaveValue('vi');
    await expect(page.locator('#filled-from-term-check')).toContainText(en ? 'not saved yet' : 'chưa được lưu');
    await expect(page.locator('tr[id^="translation-"]')).toHaveCount(0);
    await expectNoAccessibilityViolations(page, `the glossary's form filled from a term check (${language})`);
    await page.locator('#targetTerm').fill('máy khách');
    await page.locator('#fixed-translations form[action$="/glossary/translations"] button[type="submit"]').click();
    await expect(page.locator('tr[id^="translation-"]')).toContainText('máy khách');

    // A later check that fails leaves the list standing beside what became of it.
    runSql(baseURL, `INSERT INTO release_term_checks (id, organization_id, project_id, release_id, source_language,
        target_language, status, input_hash, text_count, estimated_tokens, requested_by, requester_name, requested_at,
        claimed_at, completed_at, ai_provider, ai_model, failure_code)
      SELECT gen_random_uuid(), r.organization_id, r.project_id, r.id, 'en', 'vi', 'FAILED', repeat('a', 64), 2, 900,
        u.id, u.display_name, now(), now(), now(), 'openai', 'gpt-test', 'TIMEOUT'
      FROM releases r JOIN app_users u ON u.organization_id = r.organization_id WHERE r.id = '${releaseId}';`);
    await page.goto(releaseUrl);
    await expect(section).toContainText(en ? 'OpenAI did not answer in time.' : 'OpenAI không trả lời kịp thời gian.');
    await expect(section.getByText('client', { exact: true })).toBeVisible();
    await expectNoAccessibilityViolations(page, `a term check that failed (${language})`);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBe(0);
  });
}
