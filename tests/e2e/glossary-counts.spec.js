// What the glossary did for a language whose one text DeepL answered in English (ADR-0036,
// amended 2026-11-30, #126; dbvault finding 42). The suite's DeepL stand-in sends back as it
// was any text that holds "kept in English" when a glossary goes with it, so ReleaseFlow
// translates that text again without the glossary. The release page then says how many texts
// used the glossary, why one did not, and that a retry would most likely end the same way,
// offering none. Run in both interface languages, the page checked by Axe.
import { createHmac, randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { createProject, expectNoAccessibilityViolations, registerAndSignIn, unique } from './support.js';

for (const language of ['en', 'vi']) {
  test(`a language where DeepL answered one text in English says how many texts used the glossary (${language})`,
    async ({ page, request, context, baseURL }) => {
      test.setTimeout(180_000);
      const en = language === 'en';
      await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
      await registerAndSignIn(page);
      await page.goto('/audiences');
      await page.locator('#targetLanguages').fill('en, vi');
      await page.locator('#release-languages button[type="submit"]').click();
      await page.goto('/glossary');
      await page.getByLabel(en ? 'Term to keep' : 'Thuật ngữ cần giữ').fill('dbvault');
      await page.getByRole('button', { name: en ? 'Keep term' : 'Giữ thuật ngữ' }).click();

      const project = await createProject(page);
      const github = await connectGitHub(page);
      await deliver(request, github, 1, 'feat: add a table export');
      await waitUntilProcessed(page, project.id);

      await page.goto(`/releases?project=${project.id}`);
      await page.getByLabel(/^version|phiên bản/i).fill('1.0.0');
      await page.locator('textarea[name="summary"]').fill('This summary is kept in English by the stand-in on purpose.');
      await page.getByRole('button', { name: /create release|tạo release/i }).click();
      await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
      await page.getByRole('button', { name: /^(request review|yêu cầu review)$/i }).click();
      const releaseUrl = page.url();

      // A person's summary is what a change without AI has to translate.
      const details = page.locator('details[id^="summary-"]').first();
      if (!(await details.evaluate((element) => element.open))) {
        await details.locator('summary').first().click();
      }
      const form = page.getByRole('form', { name: /edit change summary|sửa tóm tắt thay đổi/i });
      await form.locator('textarea[name="whatChanged"]').fill('Exports any table as a spreadsheet file for dbvault users.');
      await form.locator('textarea[name="whyChanged"]').fill('Customers keep asking for spreadsheets of their backups.');
      await form.getByRole('button', { name: /save summary|lưu tóm tắt/i }).click();
      await approve(page);

      // The glossary is synced and the notes translated after approval, by the workers.
      const glossary = page.locator('#glossary-vi');
      await expect(async () => {
        await page.goto(releaseUrl);
        await expect(glossary).toContainText(en ? /Applied to \d+ of \d+ texts/ : /Đã áp dụng cho \d+ trên \d+ đoạn văn bản/,
          { timeout: 1000 });
      }).toPass({ timeout: 90_000 });

      const release = await (await page.request.get(`/api${new URL(releaseUrl).pathname}`)).json();
      const vi = release.glossaries.find((entry) => entry.language === 'vi');
      expect(vi).toMatchObject({ status: 'NOT_APPLIED', reason: 'glossary_answer_untranslated', textsWithoutGlossary: 1 });
      await expect(glossary).toContainText(en
        ? `Applied to ${vi.texts - 1} of ${vi.texts} texts`
        : `Đã áp dụng cho ${vi.texts - 1} trên ${vi.texts} đoạn văn bản`);
      await expect(glossary).toContainText(en
        ? '1 text was translated without it: with the glossary, DeepL answered in the source language.'
        : '1 đoạn văn bản được dịch không dùng bảng thuật ngữ: khi có bảng thuật ngữ, DeepL trả lời bằng ngôn ngữ nguồn.');
      await expect(page.locator('#glossary-fallback-advice')).toBeVisible();
      await expect(page.locator('#glossary-retry')).toHaveCount(0);
      await expectNoAccessibilityViolations(page, `a language where one text went without the glossary (${language})`);
    });
}

/** A GitHub repository with webhook credentials; no access token, so nothing reads its files. */
async function connectGitHub(page) {
  const repository = unique('vault');
  await page.goto('/projects');
  await page.getByLabel(/repository owner|chủ repository/i).fill('acme');
  await page.getByLabel(/repository name|tên repository/i).fill(repository);
  await page.getByRole('button', { name: /generate webhook credentials|sinh thông tin webhook/i }).click();
  const webhookPath = await page.getByRole('textbox', { name: /webhook path|đường dẫn webhook/i }).inputValue();
  const secret = await page.getByRole('textbox', { name: /webhook secret/i }).inputValue();
  return { repository, webhookPath, secret };
}

async function deliver(request, github, number, title) {
  const payload = JSON.stringify({
    action: 'closed',
    repository: { full_name: `acme/${github.repository}` },
    pull_request: {
      number,
      merged: true,
      title,
      body: 'Exports any table as a CSV file, for the people who asked for spreadsheets.',
      user: { login: 'octocat' },
      labels: [],
      base: { ref: 'main' },
      merge_commit_sha: String(number).repeat(40).slice(0, 40),
      merged_at: new Date().toISOString(),
      html_url: `https://github.com/acme/${github.repository}/pull/${number}`,
    },
  });
  const delivered = await request.post(github.webhookPath, {
    data: payload,
    headers: {
      'Content-Type': 'application/json',
      'X-GitHub-Event': 'pull_request',
      'X-GitHub-Delivery': randomUUID(),
      'X-Hub-Signature-256': `sha256=${createHmac('sha256', github.secret).update(payload).digest('hex')}`,
    },
  });
  expect(delivered.status()).toBe(200);
}

// The Inbox offers a change's forms once the worker has finished processing it.
async function waitUntilProcessed(page, projectId) {
  await expect(async () => {
    await page.goto(`/changes?project=${projectId}`);
    await expect(page.locator('li[id^="change-"] summary', { hasText: /exclude from releases|loại khỏi release/i }))
      .toHaveCount(1, { timeout: 1000 });
  }).toPass({ timeout: 30_000 });
}

/** From a release in review: approves each change as shown, then approves the release. */
async function approve(page) {
  const changes = await page.locator('li[id^="review-"]').count();
  for (let index = 0; index < changes; index++) {
    await page.locator('li[id^="review-"]').nth(index)
      .getByRole('button', { name: /^(approve as shown|duyệt đúng như hiển thị)$/i }).click();
  }
  await page.locator('#approve-release summary').click();
  await page.locator('#approve-release button[type="submit"]').click();
  await expect(page.locator('#publish-release')).toBeAttached();
}
