// Shared steps. Every test brings its own Organization, so one suite run never depends
// on what another left behind and the tests can be read in any order.
import { execFileSync } from 'node:child_process';
import { createHmac, randomUUID } from 'node:crypto';
import { expect } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';

const PASSWORD = 'a-secure-e2e-password';

/** A name nothing else in the database will collide with. */
export function unique(prefix) {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
}

/** Registers a new Organization through the form and signs its administrator in. */
export async function registerAndSignIn(page) {
  const email = `${unique('owner')}@example.test`;
  await page.goto('/register');
  await page.getByLabel(/organization name|tên organization/i).fill(unique('Acme'));
  await page.getByLabel(/^your name|tên của bạn/i).fill('Owner');
  await page.getByLabel(/^email/i).fill(email);
  await page.getByLabel(/^password|mật khẩu/i).fill(PASSWORD);
  await page.getByRole('button', { name: /create organization|tạo organization/i }).click();

  await expect(page).toHaveURL(/\/login/);
  await signIn(page, email);
  return { email, password: PASSWORD };
}

export async function signIn(page, email, password = PASSWORD) {
  await page.goto('/login');
  await page.getByLabel(/^email/i).fill(email);
  await page.getByLabel(/^password|mật khẩu/i).fill(password);
  await page.getByRole('button', { name: /^sign in|đăng nhập$/i }).click();
  await expect(page).toHaveURL(/\/$/);
}

/** Creates a Project and answers its id, read from the card the page renders. */
export async function createProject(page, name = unique('Checkout')) {
  await page.goto('/projects');
  await page.getByPlaceholder(/project name|tên project/i).fill(name);
  await page.getByRole('button', { name: /create project|tạo project/i }).click();
  await expect(page.getByRole('heading', { name })).toBeVisible();
  const card = page.locator('article[id^="project-"]', { hasText: name });
  const id = (await card.first().getAttribute('id')).replace('project-', '');
  return { id, name };
}

/**
 * Fails on any accessibility violation the listed WCAG levels define. The tags are the
 * ones the reference workspace was held to; everything they cover is a rule a browser
 * or a screen reader can check without knowing what the page means.
 */
export async function expectNoAccessibilityViolations(page, context) {
  // A click that navigates waits only for the new document to commit, and Axe measures
  // sizes and colours, so it must not run before the stylesheet applies (#118).
  await page.waitForLoadState('load');
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();

  const described = results.violations.map((violation) => ({
    id: violation.id,
    impact: violation.impact,
    help: violation.help,
    nodes: violation.nodes.map((node) => node.target.join(' ')),
  }));
  expect(described, `accessibility violations on ${context}`).toEqual([]);
}

// The Compose project `npm run e2e` starts: docker-compose.demo.yml names itself.
const SUITE_PROJECT = 'releaseflow';
// Stacks the suite never writes to, whatever it is told.
const REFUSED_PROJECTS = ['rflab'];

/**
 * Runs SQL in the database of the stack under test, for the one state no page or endpoint
 * can make: something only a migration writes. The stack is named, never guessed: the one
 * `npm run e2e` started, or, when RELEASEFLOW_E2E_BASE_URL points at a stack started
 * elsewhere, the project RELEASEFLOW_E2E_COMPOSE_PROJECT names (rfe2e for the local wrapper).
 * It refuses the lab's project outright, and any project whose `app` container does not
 * publish the address the suite is testing, so a wrong name cannot reach another database.
 * psql signs in with the container's own variables, so nothing here names them.
 */
export function runSql(baseURL, sql) {
  const project = stackProject();
  if (REFUSED_PROJECTS.includes(project.toLowerCase())) {
    throw new Error(`runSql never writes to Compose project ${project}`);
  }
  const db = onlyContainer(project, 'db');
  const app = onlyContainer(project, 'app');
  const port = new URL(baseURL).port;
  const published = execFileSync('docker', ['port', app, '8080/tcp'], { encoding: 'utf8' })
    .trim().split('\n').map((binding) => binding.slice(binding.lastIndexOf(':') + 1));
  if (!published.includes(port)) {
    throw new Error(`Compose project ${project} does not serve ${baseURL}, the stack under test`);
  }
  execFileSync('docker', ['exec', '-i', db,
    'sh', '-c', 'psql -v ON_ERROR_STOP=1 -q -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],
  { input: sql, stdio: ['pipe', 'ignore', 'inherit'] });
}

function stackProject() {
  if (!process.env.RELEASEFLOW_E2E_BASE_URL) {
    return SUITE_PROJECT;
  }
  const named = process.env.RELEASEFLOW_E2E_COMPOSE_PROJECT;
  if (!named) {
    throw new Error('RELEASEFLOW_E2E_BASE_URL names a stack the suite did not start: '
      + 'name its Compose project in RELEASEFLOW_E2E_COMPOSE_PROJECT');
  }
  return named;
}

function onlyContainer(project, service) {
  const containers = execFileSync('docker', ['ps', '--quiet',
    '--filter', `label=com.docker.compose.project=${project}`,
    '--filter', `label=com.docker.compose.service=${service}`], { encoding: 'utf8' })
    .trim().split(/\s+/).filter(Boolean);
  if (containers.length !== 1) {
    throw new Error(`Compose project ${project} runs ${containers.length} ${service} containers, not one`);
  }
  return containers[0];
}

/** A new Project with a GitHub source, and the credentials its webhook was given. */
export async function projectWithGitHubSource(page) {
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
export async function deliver(request, source, number, title, body = 'A change delivered by the browser suite.') {
  const payload = JSON.stringify({
    action: 'closed',
    repository: { full_name: `acme/${source.repository}` },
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
export async function waitUntilProcessed(page, projectId, count) {
  await expect(async () => {
    await page.goto(`/changes?project=${projectId}`);
    await expect(page.locator('li[id^="change-"] summary', { hasText: /exclude from releases|loại khỏi release/i }))
      .toHaveCount(count, { timeout: 1000 });
  }).toPass({ timeout: 30_000 });
}
