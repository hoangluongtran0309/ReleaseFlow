// #242 and #111: a change's files through the pages. The Change Inbox lists at most a hundred and
// links to all of them; a release's narratives stand beside the files and the description, in a
// column that scrolls on its own. Run in both interface languages; the projects run it at both
// sizes, in both themes. Only a provider reports files, so the test writes them itself.
import { test, expect } from '@playwright/test';
import {
  deliver, expectNoAccessibilityViolations, projectWithGitHubSource, registerAndSignIn, runSql, waitUntilProcessed,
} from './support.js';

const WORDS = {
  en: {
    cut: 'Showing 100 of 999 files.', all: 'See all 999 files', heading: 'Changed files (999)',
    back: 'Back to this change in the Change Inbox', narratives: 'Narratives (3 of 4)', evidence: 'Evidence for #1',
    description: 'Description', descriptionCut: 'Showing the first 4,000 characters; the Change Inbox has the whole description.',
  },
  vi: {
    cut: 'Đang hiển thị 100 trong số 999 tệp.', all: 'Xem tất cả 999 tệp', heading: 'Tệp đã thay đổi (999)',
    back: 'Quay lại thay đổi này trong Hộp thay đổi', narratives: 'Narrative (3/4)', evidence: 'Bằng chứng của #1',
    description: 'Mô tả', descriptionCut: 'Đang hiển thị 4.000 ký tự đầu; Hộp thay đổi có toàn bộ mô tả.',
  },
};

for (const language of ['en', 'vi']) {
  test(`a change's files and description beside its narratives (${language})`, async ({ page, context, request, baseURL }) => {
    test.setTimeout(120_000);
    const words = WORDS[language];
    await context.addCookies([{ name: 'releaseflow_lang', value: language, url: baseURL }]);
    const { projectId, changeId } = await longChange(page, request, baseURL);

    // The Inbox: a hundred paths, after the line that says so.
    await page.goto(`/changes?project=${projectId}`);
    const files = page.locator(`#files-${changeId}`);
    await files.locator('summary').click();
    await expect(files.locator('li')).toHaveCount(100);
    await expect(files.locator('.files-cut')).toContainText(words.cut);
    await expectNoSidewaysScroll(page);
    await expectNoAccessibilityViolations(page, `a cut file list in the Change Inbox (${language})`);

    // The page of the change's files: all of them, and the way back.
    await files.getByRole('link', { name: words.all }).click();
    await expect(page.locator('h1')).toHaveText(words.heading);
    await expect(page.locator('#changed-files li')).toHaveCount(999);
    await expectNoSidewaysScroll(page);
    await expectNoAccessibilityViolations(page, `every file of a change (${language})`);
    await page.getByRole('link', { name: words.back }).click();
    await expect(page.locator(`#change-${changeId}`)).toBeInViewport();

    // The release's Review tab, with a hundred files shown and the long description opened.
    await requestReview(page, projectId);
    const panel = page.locator(`#narratives-${changeId}`);
    await expect(panel.locator(':scope > summary')).toHaveText(words.narratives);
    await panel.locator(':scope > summary').click();
    const evidence = panel.getByRole('region', { name: words.evidence });
    await evidence.locator(`#narratives-${changeId}-more-files > summary`).click();
    await evidence.getByText(words.description, { exact: true }).click();
    await expect(evidence.getByText(words.descriptionCut)).toBeVisible();
    await expect(evidence.locator('li')).toHaveCount(100);
    await expectNoSidewaysScroll(page);

    const narratives = panel.locator('[id^="narrative-"]');
    const lastFile = evidence.locator('li').last();
    if (page.viewportSize().width >= 1024) {
      await expectEvidenceScrollsBesideNarratives(page, evidence, narratives, lastFile);
    } else {
      // One column: the evidence, then the narratives, and nothing scrolls inside the page.
      expect(await evidence.evaluate((column) => getComputedStyle(column).overflowY)).toBe('visible');
      const evidenceBox = await evidence.boundingBox();
      expect((await narratives.first().boundingBox()).y).toBeGreaterThan(evidenceBox.y + evidenceBox.height);
    }
    await expectNoAccessibilityViolations(page, `files and description beside the narratives (${language})`);
  });
}

test('the files and the description open without JavaScript', async ({ page, request, browser, baseURL }) => {
  test.setTimeout(120_000);
  const { projectId, changeId } = await longChange(page, request, baseURL);
  await requestReview(page, projectId);
  const context = await browser.newContext({
    baseURL, javaScriptEnabled: false, viewport: page.viewportSize(), storageState: await page.context().storageState(),
  });
  const plain = await context.newPage();

  await plain.goto(page.url());
  const panel = plain.locator(`#narratives-${changeId}`);
  await panel.locator(':scope > summary').click();
  await panel.locator(`#narratives-${changeId}-more-files > summary`).click();
  await panel.locator(`#narratives-${changeId}-description > summary`).click();
  await expect(panel.locator(`#narratives-${changeId}-files li`).last()).toBeVisible();
  await expect(panel.locator(`#narratives-${changeId}-description > p`).last()).toBeVisible();
  await panel.locator('.files-cut a').click();
  await expect(plain.locator('#changed-files li')).toHaveCount(999);

  await plain.goto(`/changes?project=${projectId}`);
  await plain.locator(`#files-${changeId} > summary`).click();
  await expect(plain.locator(`#files-${changeId} li`).last()).toBeVisible();
  await context.close();
});

/**
 * Beside the narratives, the column is never taller than the space below the sticky page header,
 * the keyboard reaches and scrolls it without moving the page, and its last file can be read next
 * to the first narrative, and next to the last one.
 */
async function expectEvidenceScrollsBesideNarratives(page, evidence, narratives, lastFile) {
  // Opening the sections scrolled the page, and a column that is already stuck does not scroll
  // into view, so the page goes back to where both columns start.
  const header = await page.locator('header.app-header').boundingBox();
  await evidence.evaluate((column, top) => {
    window.scrollBy({ top: column.parentElement.getBoundingClientRect().top - top, behavior: 'instant' });
  }, header.y + header.height + 16);
  const column = await evidence.boundingBox();
  expect(column.y).toBeGreaterThanOrEqual(header.y + header.height);
  expect(column.y + column.height).toBeLessThanOrEqual(page.viewportSize().height);

  await evidence.evaluate((element) => { element.scrollTop = 0; });
  const pageTop = await page.evaluate(() => window.scrollY);
  // Shift+Tab from its first link or section lands on the column itself: it is a tab stop.
  await evidence.locator('a, summary').first().focus();
  await page.keyboard.press('Shift+Tab');
  await expect(evidence).toBeFocused();
  await page.keyboard.press('End');
  // The key scrolls smoothly: a position set before the column is at its end drifts on with it.
  await expect.poll(() => evidence.evaluate(
    (element) => element.scrollTop + element.clientHeight - element.scrollHeight)).toBeGreaterThanOrEqual(-1);
  expect(await page.evaluate(() => window.scrollY)).toBe(pageTop);

  // Only the column scrolls, as a reader's wheel over it would: Playwright's own scroll into view
  // centers the element in every scroller, the page included.
  await lastFile.evaluate((file) => {
    const column = file.closest('[role="region"]');
    column.scrollTop += file.getBoundingClientRect().bottom - column.getBoundingClientRect().bottom + 40;
  });
  expect(await page.evaluate(() => window.scrollY)).toBe(pageTop);
  await expect(lastFile).toBeInViewport({ ratio: 1 });
  await expect(narratives.first()).toBeInViewport({ ratio: 1 });

  await narratives.last().scrollIntoViewIfNeeded();
  await expect(narratives.last()).toBeInViewport({ ratio: 1 });
  await expect(lastFile).toBeInViewport({ ratio: 1 });
}

async function expectNoSidewaysScroll(page) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBe(0);
}

/** A change of 999 files with a long description, and narratives for three of the four audiences. */
async function longChange(page, request, baseURL) {
  await registerAndSignIn(page);
  const source = await projectWithGitHubSource(page);
  await deliver(request, source, 1, 'feat: move every service to the new client',
    Array.from({ length: 90 }, (_, n) => `${n + 1}. Moves one more service to the new client, and removes the old one.`).join('\n'));
  await waitUntilProcessed(page, source.project.id, 1);
  const projectId = source.project.id;
  expect(projectId).toMatch(/^[0-9a-f-]{36}$/);
  const body = 'Every service now calls the new client, with the same timeouts and retries as before. '.repeat(6).trim();
  const narrative = JSON.stringify({ relevance: 'FULL', headline: 'Services use the new client.', body });
  runSql(baseURL, `
    UPDATE changes SET changed_file_status = 'COLLECTED', ai_status = 'SUCCEEDED', ai_provider = 'openai',
        ai_model = 'stand-in', ai_attempted_at = now(),
        changed_files = (SELECT jsonb_agg(jsonb_build_object('path',
            'services/checkout/src/main/java/com/example/checkout/client/Service' || lpad(n::text, 3, '0') || 'Client.java',
            'kind', 'MODIFIED') ORDER BY n) FROM generate_series(1, 999) n),
        neutral_summary = '{"whatChanged":"Every service calls the new client.","whyChanged":"","technicalDetail":"","migrationStep":"","migrationKind":"NONE","limitations":""}',
        content_language = 'en',
        audience_narratives = '{"operator":${narrative},"contributor":${narrative},"support":${narrative},
            "end_user":{"relevance":"NONE","headline":"","body":""}}'
    WHERE project_id = '${projectId}';`);
  await page.goto(`/changes?project=${projectId}`);
  const changeId = (await page.locator('li[id^="change-"]').getAttribute('id')).replace('change-', '');
  return { projectId, changeId };
}

async function requestReview(page, projectId) {
  await page.goto(`/releases?project=${projectId}`);
  await page.getByLabel(/^version|phiên bản/i).fill('v1.0.0');
  await page.getByRole('button', { name: /create release|tạo release/i }).click();
  await expect(page.locator('h1.page-heading')).toHaveText('v1.0.0');
  await page.getByRole('button', { name: /^(add all available|thêm tất cả)$/i }).click();
  await page.getByRole('button', { name: /^(request review|yêu cầu review)$/i }).click();
  await expect(page.locator('[id^="review-"]').first()).toBeVisible();
}
