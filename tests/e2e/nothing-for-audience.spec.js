// Follow a publication action from its preview on the approved release to the worker's
// recorded outcome. Check both interface languages and the browser projects under Axe.
import { createHmac, randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { createProject, expectNoAccessibilityViolations, registerAndSignIn, unique } from './support.js';

for (const language of ['en', 'vi']) {
  test(`an action whose note has nothing for its audience is skipped, and the run page says why (${language})`,
    async ({ page, context, request, baseURL }) => {
      test.setTimeout(120_000);
      await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
      await registerAndSignIn(page);
      const source = await projectWithGitHubSource(page);
      await deliver(request, source, 1, 'feat: add table export');
      await waitUntilProcessed(page, source.project.id);

      // Nothing in the release concerns end users, by a person's choice.
      await page.goto(`/releases?project=${source.project.id}`);
      await page.getByLabel(/^version|phiên bản/i).fill('1.4.1');
      await page.getByRole('button', { name: /create release|tạo release/i }).click();
      await expect(page.locator('h1.page-heading')).toHaveText('1.4.1');
      await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
      await page.getByRole('button', { name: /^(request review|yêu cầu review)$/i }).click();
      const details = page.locator('details[id^="summary-"]');
      if (!(await details.evaluate((element) => element.open))) {
        await details.locator('summary').first().click();
      }
      const form = page.getByRole('form', { name: /edit change summary|sửa tóm tắt thay đổi/i });
      await form.getByRole('group', { name: /^(for|cho) (end user|người dùng cuối)$/i })
        .getByRole('combobox', { name: /^(relevance|mức liên quan)$/i }).selectOption('NONE');
      await form.getByRole('button', { name: /save summary|lưu tóm tắt/i }).click();
      await approve(page);
      const releaseUrl = page.url();
      const warnings = page.locator('#publication-action-warnings');
      await expect(warnings).toHaveCount(0);
      await expectNoAccessibilityViolations(page, `approved release without warnings (${language})`);

      // A rule that would write the end users' note to the public changelog.
      const ruleName = unique('Changelog');
      await page.goto('/automation');
      await page.locator('#name').fill(ruleName);
      await page.locator('#triggerType').selectOption('RELEASE_PUBLISHED');
      await page.locator('#projectId').selectOption(source.project.id);
      await page.locator('select[name="actions[0].actionType"]').selectOption('PUBLIC_CHANGELOG');
      const endUser = await page.locator('select[name="actions[0].audienceId"] option', { hasText: /end user|người dùng cuối/i })
        .getAttribute('value');
      await page.locator('select[name="actions[0].audienceId"]').selectOption(endUser);
      await page.locator('select[name="actions[0].language"]').selectOption('en');
      await page.getByRole('button', { name: /add rule|thêm quy tắc/i }).click();
      const row = page.locator('tr[id^="rule-"]', { hasText: ruleName });
      await row.getByRole('button', { name: /enable|bật/i }).click();

      await page.goto(releaseUrl);
      await expect(warnings.getByRole('heading', { name: ruleName })).toBeVisible();
      const action = warnings.locator('li');
      await expect(action).toHaveCount(1);
      await expect(action).toContainText(language === 'en' ? 'Would skip.' : 'Sẽ bỏ qua.');
      const ruleActionId = await action.getAttribute('data-rule-action-id');
      const releaseResponse = await page.request.get(`/api${new URL(releaseUrl).pathname}`);
      expect(releaseResponse.ok()).toBeTruthy();
      expect((await releaseResponse.json()).publicationActionWarnings).toMatchObject([{
        ruleActionId, ruleName, actionType: 'PUBLIC_CHANGELOG', language: 'en', reason: 'nothing_for_audience',
      }]);
      await expectNoAccessibilityViolations(page, `approved release with a publication warning (${language})`);
      await page.locator('#publish-release summary').click();
      await page.locator('#publish-release button[type="submit"]').click();
      await expect(page.locator('#publish-release')).toHaveCount(0);
      await expect(warnings).toHaveCount(0);
      await expectNoAccessibilityViolations(page, `published release (${language})`);

      // The worker skips the action; the run succeeds with nothing delivered, and says why.
      const run = page.locator('tr[id^="run-"]', { hasText: ruleName });
      await expect(async () => {
        await page.goto('/automation');
        await expect(run.locator('li[id^="action-run-"]')).toContainText(/skipped|bỏ qua/i, { timeout: 1000 });
      }).toPass({ timeout: 30_000 });
      await expect(run.locator('li[id^="action-run-"] code')).toHaveText('nothing_for_audience');
      await expect(run.locator('li[id^="action-run-"]')).toContainText(
        /nothing in this release concerns its audience, so nothing was sent|không có thay đổi nào liên quan tới audience của nó, nên không gửi gì/i);
      await expect(run.locator('li[id^="action-run-"]')).not.toContainText(/audience is retired|đã ngừng dùng/i);
      await expectNoAccessibilityViolations(page, `run with a skipped action (${language})`);
    });
}

for (const language of ['en', 'vi']) {
  test(`the actions behind a missing note are listed as not reached, and the run leaves them pending (${language})`,
    async ({ page, context, request, baseURL }) => {
      test.setTimeout(120_000);
      await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
      await registerAndSignIn(page);
      const source = await projectWithGitHubSource(page);
      await deliver(request, source, 1, 'feat: add table export');
      await waitUntilProcessed(page, source.project.id);
      await page.goto(`/releases?project=${source.project.id}`);
      await page.getByLabel(/^version|phiên bản/i).fill('2.0.0');
      await page.getByRole('button', { name: /create release|tạo release/i }).click();
      await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
      await page.getByRole('button', { name: /^(request review|yêu cầu review)$/i }).click();
      await approve(page);
      const releaseUrl = page.url();

      // An audience added after approval has no note in this release.
      const partners = unique('Partners');
      await page.goto('/audiences/new');
      await page.locator('#code').fill(`partners_${Date.now()}`);
      await page.locator('#displayName').fill(partners);
      await page.locator('#templateBody').fill('- **{{whatChanged}}**');
      await page.getByRole('button', { name: /^(create audience|tạo audience)$/i }).click();
      await expect(page.locator('#audience-list a', { hasText: partners })).toBeVisible();

      const ruleName = unique('Announce');
      await page.goto('/automation');
      await page.locator('#name').fill(ruleName);
      await page.locator('#triggerType').selectOption('RELEASE_PUBLISHED');
      await page.locator('#projectId').selectOption(source.project.id);
      // The missing note comes first, so the end users' action behind it is never reached.
      for (const [index, audience] of [partners, /end user|người dùng cuối/i].entries()) {
        const row = `actions[${index}]`;
        await page.locator(`select[name="${row}.actionType"]`).selectOption('PUBLIC_CHANGELOG');
        const value = await page.locator(`select[name="${row}.audienceId"] option`, { hasText: audience })
          .getAttribute('value');
        await page.locator(`select[name="${row}.audienceId"]`).selectOption(value);
        await page.locator(`select[name="${row}.language"]`).selectOption('en');
      }
      await page.getByRole('button', { name: /add rule|thêm quy tắc/i }).click();
      await page.locator('tr[id^="rule-"]', { hasText: ruleName }).getByRole('button', { name: /enable|bật/i }).click();

      await page.goto(releaseUrl);
      const warnings = page.locator('#publication-action-warnings');
      const actions = warnings.locator('li');
      await expect(actions).toHaveCount(2);
      await expect(actions.first()).toContainText(language === 'en' ? 'Would fail.' : 'Sẽ thất bại.');
      await expect(actions.last()).toContainText(language === 'en' ? "Won't run." : 'Sẽ không chạy.');
      await expect(warnings).toContainText(language === 'en'
        ? 'Retrying the run sends the failed action again'
        : 'Chạy lại lượt chạy sẽ gửi lại Action thất bại');
      const notReached = await actions.last().getAttribute('data-rule-action-id');
      const releaseResponse = await page.request.get(`/api${new URL(releaseUrl).pathname}`);
      expect(releaseResponse.ok()).toBeTruthy();
      const listed = (await releaseResponse.json()).publicationActionWarnings;
      expect(listed).toMatchObject([
        { ruleName, position: 0, outcome: 'FAILED', reason: 'release_note_missing', stopsLaterActions: true },
        { ruleName, position: 1, ruleActionId: notReached, outcome: 'NOT_REACHED', stopsLaterActions: false },
      ]);
      expect(listed[1].reason).toBeNull();
      await expectNoAccessibilityViolations(page, `approved release with an action not reached (${language})`);
      await page.locator('#publish-release summary').click();
      await page.locator('#publish-release button[type="submit"]').click();
      await expect(page.locator('#publish-release')).toHaveCount(0);

      // The run fails at the missing note and never attempts the action behind it.
      const run = page.locator('tr[id^="run-"]', { hasText: ruleName });
      await expect(async () => {
        await page.goto('/automation');
        await expect(run.locator('li[id^="action-run-"] code').first()).toHaveText('release_note_missing', { timeout: 1000 });
      }).toPass({ timeout: 30_000 });
      const runs = await page.request.get('/api/automation/runs');
      const recorded = (await runs.json()).items.find((item) => item.ruleName === ruleName);
      expect(recorded.status).toBe('FAILED');
      expect(recorded.actions).toMatchObject([
        { status: 'FAILED', errorCode: 'release_note_missing' },
        { ruleActionId: notReached, status: 'PENDING', attempts: 0 },
      ]);
      await expectNoAccessibilityViolations(page, `run stopped at a missing note (${language})`);
    });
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
      body: 'Exports any table as a CSV file, for the people who asked for spreadsheets.',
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
