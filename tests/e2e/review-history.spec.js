// ADR-0048 through the pages: a change reviewed in the Change Inbox and again by a release's
// decision lists every review under "Reviews (n)", on the Inbox and on the Review tab, with the
// entry V45 wrote for a change reviewed before ReleaseFlow kept every review. Run in both
// interface languages; the projects run it at both sizes, in both themes. On the way, the Review
// tab's narratives beside the evidence (#111) are opened and checked the same way.
import { createHmac, randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { createProject, expectNoAccessibilityViolations, registerAndSignIn, runSql, unique } from './support.js';

const WORDS = {
  en: {
    reviews: 'Reviews (3)',
    narratives: 'Narratives (4)',
    beforeHistory: /^Recorded when ReleaseFlow began keeping every review: the change as it stood then, last reviewed by Owner on .+ UTC\. Earlier reviews were not kept\.$/,
    inbox: 'in the Inbox',
    decision: 'deciding release v1.0.0: approved',
    corrected: 'Corrected the classification',
    confirmed: 'Confirmed the classification',
  },
  vi: {
    reviews: 'Các lần review (3)',
    narratives: 'Narrative (4)',
    beforeHistory: /^Ghi lại khi ReleaseFlow bắt đầu lưu mọi lần review: thay đổi như lúc đó, lần review gần nhất bởi Owner vào .+ UTC\. Các lần review trước đó không được lưu\.$/,
    inbox: 'trong Hộp thay đổi',
    decision: 'khi quyết định release v1.0.0: đã duyệt',
    corrected: 'Sửa lại phân loại',
    confirmed: 'Xác nhận phân loại',
  },
};

for (const language of ['en', 'vi']) {
  test(`every review of a change is listed on the Inbox and the Review tab (${language})`,
    async ({ page, context, request, baseURL }) => {
      test.setTimeout(120_000);
      const words = WORDS[language];
      await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
      await registerAndSignIn(page);
      const source = await projectWithGitHubSource(page);
      await deliver(request, source, 1, 'feat: add the vault');
      await waitUntilProcessed(page, source.project.id, 1);

      // A review in the Inbox corrects the category.
      const card = page.locator('li[id^="change-"]', { hasText: 'add the vault' });
      const changeId = (await card.getAttribute('id')).replace('change-', '');
      // A change that still needs review shows its form; a settled one keeps it under a disclosure.
      const edit = card.locator('summary', { hasText: /^(edit classification|sửa phân loại)$/i });
      if (await edit.count()) {
        await edit.click();
      }
      const form = card.getByRole('form', { name: /^(review classification|review phân loại)$/i });
      await form.getByRole('combobox', { name: 'Category' }).selectOption('FIX');
      await form.getByRole('button', { name: /^(confirm review|xác nhận review)$/i }).click();
      await expect(page.locator(`#review-history-${changeId} summary`)).toHaveText(/\(1\)$/);

      // What V45 wrote for a change reviewed before 1.5.0: its last review then, without a
      // mark, and older than anything kept since. Only the migration writes one.
      recordBeforeHistory(baseURL, source.project.id);

      // A release's decision approves it as shown, which confirms what the Inbox left.
      await page.goto(`/releases?project=${source.project.id}`);
      await page.getByLabel(/^version|phiên bản/i).fill('v1.0.0');
      await page.getByRole('button', { name: /create release|tạo release/i }).click();
      await expect(page.locator('h1.page-heading')).toHaveText('v1.0.0');
      await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
      await page.getByRole('button', { name: /^(request review|yêu cầu review)$/i }).click();
      const review = page.locator(`#review-${changeId}`);

      // #111, part (a): a narrative a person wrote stands beside the evidence, as plain text.
      await review.locator(`#summary-${changeId} > summary`).click();
      await review.locator('textarea[name="narratives[operator].body"]').fill('Reads <b>backups</b> **faster**.');
      await review.getByRole('button', { name: /^(save summary|lưu tóm tắt)$/i }).click();
      const narratives = page.locator(`#narratives-${changeId}`);
      await expect(narratives.locator(':scope > summary')).toHaveText(words.narratives);
      await narratives.locator(':scope > summary').click();
      await expect(narratives.locator(`#narrative-${changeId}-operator`)).toContainText('Reads <b>backups</b> **faster**.');
      await expectNoAccessibilityViolations(page, `narratives beside the evidence (${language})`);

      await review.getByRole('button', { name: /^(approve as shown|duyệt đúng như hiển thị)$/i }).click();

      await expectHistory(page, changeId, words);
      await expectNoAccessibilityViolations(page, `every review of a change on the Review tab (${language})`);

      await page.goto(`/changes?project=${source.project.id}`);
      await expectHistory(page, changeId, words);
      await expectNoAccessibilityViolations(page, `every review of a change in the Change Inbox (${language})`);
    });
}

/** Opens "Reviews (3)" and reads its three entries, newest first. */
async function expectHistory(page, changeId, words) {
  const history = page.locator(`#review-history-${changeId}`);
  await expect(history).not.toHaveAttribute('open');
  await history.locator('summary').click();
  await expect(history).toHaveAttribute('open');
  await expect(history.locator('summary')).toHaveText(words.reviews);
  const entries = history.locator('ol > li');
  await expect(entries).toHaveCount(3);
  await expect(entries.nth(0)).toContainText(words.decision);
  await expect(entries.nth(0)).toContainText(words.confirmed);
  await expect(entries.nth(1)).toContainText(words.inbox);
  await expect(entries.nth(1)).toContainText(words.corrected);
  await expect(entries.nth(2).locator('p').first()).toHaveText(words.beforeHistory);
  // It names no mark: nobody knows what it changed.
  await expect(entries.nth(2)).not.toContainText(words.corrected);
  await expect(entries.nth(2)).not.toContainText(words.confirmed);
}

function recordBeforeHistory(baseURL, projectId) {
  expect(projectId).toMatch(/^[0-9a-f-]{36}$/);
  runSql(baseURL, `
    INSERT INTO change_reviews (id, change_id, organization_id, project_id, reviewer_id, reviewer_name,
        reviewed_at, origin, category, category_display_name, category_group, breaking, security, corrected)
    SELECT gen_random_uuid(), id, organization_id, project_id, reviewed_by, reviewer_name,
        reviewed_at - interval '30 days', 'RECORDED_BEFORE_HISTORY', 'FEATURE', 'Feature', 'FEATURE',
        false, false, NULL
    FROM changes WHERE project_id = '${projectId}' AND reviewed_at IS NOT NULL;`);
}

/** A new Project with a GitHub source, and the credentials its webhook was given. */
async function projectWithGitHubSource(page) {
  const project = await createProject(page);
  const repository = unique('vault');
  await page.goto('/projects');
  await page.getByLabel(/repository owner|chủ repository/i).fill('acme');
  await page.getByLabel(/repository name|tên repository/i).fill(repository);
  await page.getByRole('button', { name: /generate webhook credentials|sinh thông tin webhook/i }).click();
  const webhookPath = await page.getByRole('textbox', { name: /webhook path|đường dẫn webhook/i }).inputValue();
  const secret = await page.getByRole('textbox', { name: /webhook secret/i }).inputValue();
  return { project, repository, webhookPath, secret };
}

/** Delivers one merged pull request, signed with the source's secret, as GitHub would. */
async function deliver(request, source, number, title) {
  const payload = JSON.stringify({
    action: 'closed',
    repository: { full_name: `acme/${source.repository}` },
    pull_request: {
      number,
      merged: true,
      title,
      body: 'A change delivered by the browser suite.',
      user: { login: 'octocat' },
      labels: [],
      base: { ref: 'main' },
      merge_commit_sha: String(number).repeat(40).slice(0, 40),
      merged_at: new Date().toISOString(),
      html_url: `https://github.com/acme/${source.repository}/pull/${number}`,
    },
  });
  const delivered = await request.post(source.webhookPath, {
    data: payload,
    headers: {
      'Content-Type': 'application/json',
      'X-GitHub-Event': 'pull_request',
      'X-GitHub-Delivery': randomUUID(),
      'X-Hub-Signature-256': `sha256=${createHmac('sha256', source.secret).update(payload).digest('hex')}`,
    },
  });
  expect(delivered.status()).toBe(200);
}

// The Inbox offers a change's forms once the worker has finished processing it.
async function waitUntilProcessed(page, projectId, count) {
  await expect(async () => {
    await page.goto(`/changes?project=${projectId}`);
    await expect(page.locator('li[id^="change-"] summary', { hasText: /exclude from releases|loại khỏi release/i }))
      .toHaveCount(count, { timeout: 1000 });
  }).toPass({ timeout: 30_000 });
}
