// Static assets under content-hashed URLs (#120): a page links each stylesheet and script by
// the hash of its content, that URL is cached as immutable, and the next page a person opens
// takes them from the browser's cache instead of the network.
import { test, expect } from '@playwright/test';

const ASSET = /^\/(css|js|webjars)\/.+-[0-9a-f]{32}\.(css|js)$/;

/** The stylesheets and scripts the current document loaded, with what each cost over the network. */
async function loadedAssets(page) {
  return page.evaluate(() => performance.getEntriesByType('resource')
    .map((entry) => ({ path: new URL(entry.name).pathname, transferSize: entry.transferSize }))
    .filter((entry) => /^\/(css|js|webjars)\//.test(entry.path)));
}

test('a second page takes its stylesheet and scripts from the cache', async ({ page }) => {
  const hashed = [];
  page.on('response', (response) => {
    const path = new URL(response.url()).pathname;
    if (ASSET.test(path)) {
      hashed.push({ path, cacheControl: response.headers()['cache-control'] });
    }
  });

  await page.goto('/login');
  await page.waitForLoadState('load');
  const first = await loadedAssets(page);
  expect(first.map((asset) => asset.path).every((path) => ASSET.test(path)), JSON.stringify(first)).toBe(true);
  expect(first.length, 'a stylesheet, the application script, and Alpine').toBeGreaterThanOrEqual(3);
  for (const asset of hashed) {
    expect(asset.cacheControl, asset.path).toBe('max-age=31536000, public, immutable');
  }

  await page.goto('/register');
  await page.waitForLoadState('load');
  const second = await loadedAssets(page);
  expect(second.map((asset) => asset.path).sort()).toEqual(first.map((asset) => asset.path).sort());
  for (const asset of second) {
    expect(asset.transferSize, `${asset.path} came over the network`).toBe(0);
  }
});
