// A fold after the release, and a fold without evidence (ADR-0041, amended 2026-11-30): a reject
// in a fold says why, a reviewer folds a Linear issue into the pull request they choose, the
// Inbox says where each change went, and the next release marks the stories whose work shipped,
// leaves them out of Add all available, names them, and lets an administrator exclude them.
// The issues come from signed Linear deliveries to the suite's stand-in workspace; the pair
// that is suggested is a confirmed duplicate. Run in both interface languages, every page on the
// path checked by Axe.
import { createHmac, randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { createProject, expectNoAccessibilityViolations, registerAndSignIn, unique } from './support.js';

// The stand-in's workspace (provider-stand-in.mjs): a delivery must name it to be proven.
const LINEAR_WORKSPACE = '22222222-2222-4222-8222-222222222222';
const ROTATION = 'Rotates the S3 credentials the integration tests use, because the old key leaked into a CI log.';

for (const language of ['en', 'vi']) {
  test(`a story folded by hand ships with its pull request and is marked in the next release (${language})`,
    async ({ page, request, context, baseURL }) => {
      test.setTimeout(180_000);
      const en = language === 'en';
      await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
      await registerAndSignIn(page);
      const project = await createProject(page);
      const github = await connectGitHub(page);
      const linear = await connectLinear(page);

      await deliverPullRequest(request, github, 1, 'docs: add the S3 storage guide',
        'Explains how to send backups to an S3-compatible store, with a worked MinIO example.');
      await deliverPullRequest(request, github, 2, 'ci: rotate the S3 test credentials', ROTATION);
      await deliverIssue(request, linear, 7, 'Document S3-compatible storage for customers',
        'Customers keep asking how to store their backups outside the server.');
      await deliverIssue(request, linear, 8, 'ci: rotate the S3 test credentials', ROTATION);
      await waitUntilProcessed(page, project.id, 4);

      // The issue and the pull request worded alike are a possible duplicate; a person confirms it.
      await page.goto(`/changes?project=${project.id}`);
      await page.getByRole('button', { name: en ? /^confirm duplicate$/i : /^xác nhận trùng$/i }).first().click();
      await expect(page.getByRole('button', { name: en ? /^confirm duplicate$/i : /^xác nhận trùng$/i })).toHaveCount(0);

      await page.goto(`/releases?project=${project.id}`);
      await page.getByLabel(/^version|phiên bản/i).fill('1.0.0');
      await page.getByRole('button', { name: /create release|tạo release/i }).click();
      await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
      await page.getByRole('button', { name: /^(request review|yêu cầu review)$/i }).click();

      // Point 1: the suggestion says what each removal leaves, and a reject takes a reason.
      const suggestion = page.locator('#folding-suggestions > ul > li');
      await expect(suggestion).toHaveCount(1);
      await expect(suggestion).toContainText(en
        ? 'Reject keeps OPS-8 available to later releases, which mark it as shipped with #2.'
        : 'Từ chối thì OPS-8 vẫn còn cho các release sau, nơi nó được đánh dấu là đã phát hành cùng #2.');
      await expectNoAccessibilityViolations(page, `folding suggestion and Fold into (${language})`);
      await suggestion.getByRole('textbox').fill('');
      await suggestion.getByRole('button', { name: en ? 'Fold, and reject OPS-8 from this release' : 'Gộp, và từ chối OPS-8 khỏi release này' }).click();
      await expect(page.locator('#folding-suggestions > ul > li textarea[aria-invalid="true"]')).toHaveCount(1);
      await expectNoAccessibilityViolations(page, `fold refused without a reason (${language})`);
      await page.locator('#folding-suggestions > ul > li textarea').fill('OPS-8 is tracked by #2, which carries the release-note entry.');
      await page.locator('#folding-suggestions > ul > li').getByRole('button', {
        name: en ? 'Fold, and reject OPS-8 from this release' : 'Gộp, và từ chối OPS-8 khỏi release này',
      }).click();
      await expect(page.locator('#folding-suggestions')).toHaveCount(0);

      // Point 5: nothing ties OPS-7 to #1 but the reviewer's choice.
      const story = reviewItem(page, 'OPS-7');
      const foldInto = story.locator('details[id^="fold-into-"]');
      await foldInto.locator('summary').click();
      const choice = foldInto.getByRole('combobox');
      const guide = await choice.locator('option', { hasText: '#1 ' }).getAttribute('value');
      await choice.selectOption(guide);
      await foldInto.getByRole('textbox').fill('OPS-7 is the guide #1 adds.');
      await expectNoAccessibilityViolations(page, `Fold into, open (${language})`);
      await foldInto.getByRole('button', { name: en ? 'Fold, and reject OPS-7 from this release' : 'Gộp, và từ chối OPS-7 khỏi release này' }).click();
      await expect(reviewItem(page, 'OPS-7')).toHaveCount(0);
      await expect(reviewItem(page, '#1')).toContainText(en
        ? 'OPS-7 was folded in by Owner, who chose this change: OPS-7 is the guide #1 adds.'
        : 'OPS-7 đã được Owner gộp vào, người đã chọn thay đổi này: OPS-7 is the guide #1 adds.');
      await expectNoAccessibilityViolations(page, `a chosen fold on the Review tab (${language})`);
      await approveAndPublish(page);

      // Point 4: the Inbox says where each change went.
      await page.goto(`/changes?project=${project.id}`);
      const folded = page.locator('li[id^="change-"]', { hasText: 'OPS-7' }).locator('p[id^="folded-out-"]');
      await expect(folded).toContainText(en
        ? 'Folded into #1 in 1.0.0 and rejected from it, so it stays available, by'
        : 'Đã gộp vào #1 trong 1.0.0 và bị từ chối khỏi release đó, nên vẫn còn để thêm, bởi');
      await expect(folded).toContainText('OPS-7 is the guide #1 adds.');
      await expect(page.locator('li[id^="change-"]', { hasText: 'docs: add the S3 storage guide' })
        .locator('p[id^="in-release-"]')).toContainText(en ? 'In 1.0.0 (Published)' : 'Trong 1.0.0 (');
      await expectNoAccessibilityViolations(page, `Inbox cards with their release and folds (${language})`);

      // Points 2 and 3: the next release marks both stories, leaves them out, and names them.
      await page.goto(`/releases?project=${project.id}`);
      await page.getByLabel(/^version|phiên bản/i).fill('1.1.0');
      await page.getByRole('button', { name: /create release|tạo release/i }).click();
      await expect(page.locator('p[id^="available-shipped-"]')).toHaveCount(2);
      await expect(page.locator('#available-changes').locator('..')).toContainText(en
        ? 'OPS-7: its work shipped in 1.0.0 with #1.'
        : 'OPS-7: phần việc của nó đã được phát hành trong 1.0.0 cùng #1.');
      await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
      await expect(page.getByRole('status').first()).toContainText(en
        ? 'Left out 2 tracker changes whose work already shipped: OPS-7 (#1, 1.0.0), OPS-8 (#2, 1.0.0).'
        : 'Đã bỏ ra 2 thay đổi tracker có phần việc đã được phát hành: OPS-7 (#1, 1.0.0), OPS-8 (#2, 1.0.0).');
      await expect(page.locator('li[id^="included-"]')).toHaveCount(0);
      await expectNoAccessibilityViolations(page, `the next release with its shipped stories (${language})`);

      const exclude = page.locator('details[id^="exclude-shipped-"]', { hasText: 'OPS-7' });
      await exclude.locator('summary').click();
      await expect(exclude.getByRole('textbox')).toHaveValue(en
        ? 'OPS-7 shipped with #1 in 1.0.0, which carries its release-note entry.'
        : 'OPS-7 đã được phát hành cùng #1 trong 1.0.0, thay đổi mang mục release note của nó.');
      await expectNoAccessibilityViolations(page, `Exclude: already shipped, open (${language})`);
      await exclude.getByRole('button').click();
      await expect(page.locator('p[id^="available-shipped-"]')).toHaveCount(1);
      expect(new URL(page.url()).hash).toBe('#available-changes');

      // Excluded since its fold rejected it: the card says what the exclusion does.
      await page.goto(`/changes?project=${project.id}`);
      const excluded = page.locator('li[id^="change-"]', { hasText: 'OPS-7' }).locator('p[id^="folded-out-"]');
      await expect(excluded).toContainText(en
        ? 'Folded into #1 in 1.0.0 and rejected from it, then excluded from releases, so no release offers it again.'
        : 'Đã gộp vào #1 trong 1.0.0 và bị từ chối khỏi release đó, rồi bị loại khỏi mọi release, nên không release nào đưa ra nó nữa.');
      await expect(excluded).not.toContainText(en ? 'so it stays available' : 'nên vẫn còn để thêm');
      await expectNoAccessibilityViolations(page, `Inbox card of a story excluded after its fold (${language})`);
    });
}

/** A change's item on the Review tab, by its own link: another item may name it in a fold. */
function reviewItem(page, reference) {
  return page.locator('li[id^="review-"]').filter({ has: page.getByRole('link', { name: new RegExp(`^${reference} `) }) });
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

/** A Linear team of the stand-in's workspace, with its signing secret and an API key. */
async function connectLinear(page) {
  const teamId = randomUUID();
  const secret = `lin_wh_${randomUUID()}`;
  await page.goto('/projects');
  await page.getByRole('combobox', { name: /^source type$|^loại nguồn$/i }).selectOption('LINEAR');
  await page.getByLabel(/^team id/i).fill(teamId);
  await page.getByLabel(/webhook signing secret|secret ký webhook/i).fill(secret);
  await page.getByLabel(/^api key/i).fill('lin_api_e2e-key');
  await page.getByRole('button', { name: /connect the team|kết nối team/i }).click();
  const webhookPath = await page.getByRole('textbox', { name: /webhook path|đường dẫn webhook/i }).inputValue();
  return { teamId, secret, webhookPath };
}

async function deliverPullRequest(request, github, number, title, body) {
  const payload = JSON.stringify({
    action: 'closed',
    repository: { full_name: `acme/${github.repository}` },
    pull_request: {
      number,
      merged: true,
      title,
      body,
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

async function deliverIssue(request, linear, number, title, description) {
  const payload = JSON.stringify({
    type: 'Issue',
    action: 'update',
    createdAt: new Date().toISOString(),
    webhookTimestamp: Date.now(),
    organizationId: LINEAR_WORKSPACE,
    updatedFrom: { stateType: 'started' },
    data: {
      id: randomUUID(),
      number,
      title,
      description,
      stateType: 'completed',
      teamId: linear.teamId,
      creator: { name: 'Mai Tran' },
      url: `https://linear.app/acme/issue/OPS-${number}`,
    },
  });
  const delivered = await request.post(linear.webhookPath, {
    data: payload,
    headers: {
      'Content-Type': 'application/json',
      'Linear-Delivery': randomUUID(),
      'Linear-Signature': createHmac('sha256', linear.secret).update(payload).digest('hex'),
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
  }).toPass({ timeout: 45_000 });
}

/** From a release in review: approves each change as shown, approves, and publishes. */
async function approveAndPublish(page) {
  const changes = await page.locator('li[id^="review-"]').count();
  for (let index = 0; index < changes; index++) {
    await page.locator('li[id^="review-"]').nth(index)
      .getByRole('button', { name: /^(approve as shown|duyệt đúng như hiển thị)$/i }).click();
  }
  await page.locator('#approve-release summary').click();
  await page.locator('#approve-release button[type="submit"]').click();
  await expect(page.locator('#publish-release')).toBeAttached();
  await page.locator('#publish-release summary').click();
  await page.locator('#publish-release button[type="submit"]').click();
  await expect(page.locator('#publish-release')).toHaveCount(0);
}
