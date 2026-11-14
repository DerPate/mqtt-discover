import { expect, test } from '@playwright/test';

test('homepage actions lead to downloads and guides, with a loaded app image', async ({ page }) => {
  await page.goto('/');
  const brand = page.getByRole('link', { name: 'MQTT Discover home', exact: true });
  const logo = brand.locator('img');
  await expect(logo).toBeVisible();
  await expect.poll(() => logo.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  const image = page.getByRole('img', { name: /sample factory topic tree/ });
  await expect(image).toBeVisible();
  await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBe(1440);
  await page.getByRole('main').getByRole('link', { name: 'Downloads', exact: false }).first().click();
  await expect(page).toHaveURL(/\/downloads\/$/);
  await page.getByRole('navigation', { name: 'Main navigation', exact: true }).getByRole('link', { name: 'Guides', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Guides');
  await expect(page.getByRole('link', { name: 'MQTT Discover home', exact: true }).locator('img')).toBeVisible();
  await page.getByRole('link', { name: 'MQTT Discover home', exact: true }).click();
  await expect(page).toHaveURL((url) => url.pathname === '/');
});

test('documentation search finds and opens connection guidance using local build assets', async ({ page }) => {
  await page.goto('/guides/getting-started/');
  const input = page.locator('.pagefind-ui__search-input');
  // Starlight loads the search UI on idle; exercise the shortcut after it is ready.
  await input.waitFor({ state: 'attached' });
  await page.keyboard.press('Control+k');
  await expect(input).toBeVisible();
  await expect(input).toBeFocused();
  await page.keyboard.type('WebSocket');
  const result = page.locator('.pagefind-ui__result-link[href*="/guides/connections/"]').first();
  await expect(result).toBeVisible();
  await result.press('Enter');
  await expect(page).toHaveURL(/\/guides\/connections\//);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Connections & security');
});

test('documentation keeps the approved dark appearance on systems that prefer light mode', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto('/guides/');
  await page.waitForLoadState('networkidle');
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
});

test('documentation navigation remains usable on mobile and desktop', async ({ page }, testInfo) => {
  await page.goto('/guides/');
  if (testInfo.project.name !== 'desktop') {
    await page.getByRole('button', { name: 'Menu', exact: true }).click();
  }
  await page.locator('#starlight__sidebar').getByRole('link', { name: 'Publishing', exact: true }).click();
  await expect(page).toHaveURL(/\/guides\/publishing\/$/);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Publishing');
});

test('public pages fit the viewport and preserve readable content', async ({ page }, testInfo) => {
  for (const route of ['/', '/downloads/', '/guides/getting-started/', '/guides/connections/', '/guides/publishing/', '/releases/']) {
    await page.goto(route);
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow, `${route} must not scroll horizontally`).toBeLessThanOrEqual(1);
    const header = await page.locator('header').first().boundingBox();
    for (const link of await page.getByRole('navigation', { name: 'Main navigation', exact: true }).getByRole('link').all()) {
      if (!await link.isVisible()) continue;
      const bounds = await link.boundingBox();
      expect(bounds!.y + bounds!.height, `${route} navigation must fit inside the header`).toBeLessThanOrEqual(header!.y + header!.height + 1);
    }
  }
  await page.goto('/');
  await page.screenshot({ path: `test-results/home-${testInfo.project.name}.png`, fullPage: true });
  await page.goto('/guides/getting-started/');
  await page.screenshot({ path: `test-results/guides-${testInfo.project.name}.png`, fullPage: true });
});

test('missing URLs return a useful HTTP 404 rather than the homepage', async ({ page }) => {
  const response = await page.goto('/a-page-that-does-not-exist/');
  expect(response?.status()).toBe(404);
  await expect(page.getByRole('heading', { level: 1 })).toContainText('topic');
  await expect(page.getByRole('link', { name: 'Read the guides', exact: true })).toBeVisible();
});
