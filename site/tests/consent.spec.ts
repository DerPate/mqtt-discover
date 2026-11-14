import { expect, googleCommands, test } from './fixtures';

const tagUrl = 'https://www.googletagmanager.com/gtag/js?id=G-N4J5QGY48M';
const denied = { ad_storage: 'denied', ad_user_data: 'denied', ad_personalization: 'denied', analytics_storage: 'denied' };

test('a fresh visit waits for consent and a rejection stays effective on guide pages', async ({ page, context, googleRequests }) => {
  await page.goto('/');
  const banner = page.getByRole('region', { name: 'We use cookies', exact: true });
  await expect(banner).toBeVisible();
  expect(googleRequests).toEqual([]);
  await expect(page.getByRole('button', { name: 'Accept all', exact: true })).toBeVisible();
  await banner.getByRole('button', { name: 'Reject all', exact: true }).click();
  await expect(banner).not.toBeVisible();
  const cookie = (await context.cookies()).find((entry) => entry.name === 'mqtt_discover_consent');
  expect(JSON.parse(decodeURIComponent(cookie!.value)).categories).toEqual(['necessary']);
  await page.goto('/guides/');
  await page.waitForLoadState('networkidle');
  await expect(page.getByRole('region', { name: 'We use cookies', exact: true })).not.toBeVisible();
  expect(googleRequests).toEqual([]);
});

test('a first visit directly to a guide has the same consent controls and no Google requests', async ({ page, googleRequests }) => {
  await page.goto('/guides/getting-started/');
  const banner = page.getByRole('region', { name: 'We use cookies', exact: true });
  await expect(banner).toBeVisible();
  await expect(banner.getByRole('button', { name: 'Manage preferences', exact: true })).toBeVisible();
  expect(googleRequests).toEqual([]);
  const bounds = await banner.boundingBox();
  const viewport = page.viewportSize()!;
  expect(bounds!.x).toBeGreaterThanOrEqual(0);
  expect(bounds!.x + bounds!.width).toBeLessThanOrEqual(viewport.width);
});

test('acceptance loads the shared Google tag once and is honored across page navigation', async ({ page, googleRequests }) => {
  await page.goto('/');
  await page.getByRole('region', { name: 'We use cookies', exact: true }).getByRole('button', { name: 'Accept all', exact: true }).click();
  await expect.poll(() => googleRequests.filter((url) => url === tagUrl).length).toBe(1);
  const commands = await googleCommands(page);
  expect(commands.filter((entry) => entry[0] === 'config')).toEqual([['config', 'G-N4J5QGY48M']]);
  expect(commands.find((entry) => entry[0] === 'consent' && entry[1] === 'default')).toEqual(['consent', 'default', denied]);
  expect(commands.find((entry) => entry[0] === 'consent' && entry[1] === 'update')).toEqual(['consent', 'update', { ...denied, analytics_storage: 'granted' }]);
  await page.goto('/guides/');
  await expect.poll(() => googleRequests.filter((url) => url === tagUrl).length).toBe(2);
  await expect(page.getByRole('region', { name: 'We use cookies', exact: true })).not.toBeVisible();
});

test('preferences leave analytics off until the visitor enables it', async ({ page, googleRequests }) => {
  await page.goto('/');
  await page.getByRole('button', { name: 'Manage preferences', exact: true }).click();
  const preferences = page.getByRole('dialog', { name: 'Manage cookie preferences', exact: true });
  await expect(preferences).toBeVisible();
  await expect(preferences.locator('input[value="necessary"]')).toBeChecked();
  await expect(preferences.locator('input[value="necessary"]')).toBeDisabled();
  await expect(preferences.locator('input[value="analytics"]')).not.toBeChecked();
  await preferences.getByRole('button', { name: 'Save preferences', exact: true }).click();
  expect(googleRequests).toEqual([]);
  await page.getByRole('button', { name: 'Cookie preferences', exact: true }).click();
  await preferences.locator('input[value="analytics"]').check();
  await preferences.getByRole('button', { name: 'Save preferences', exact: true }).click();
  await expect.poll(() => googleRequests.filter((url) => url === tagUrl).length).toBe(1);
});

test('withdrawal disables analytics and clears its cookies without duplicating the tag on reacceptance', async ({ page, context, googleRequests }) => {
  await page.goto('/');
  await page.getByRole('region', { name: 'We use cookies', exact: true }).getByRole('button', { name: 'Accept all', exact: true }).click();
  await expect.poll(() => googleRequests.length).toBe(1);
  await context.addCookies([
    { name: '_ga_TEST', value: 'fixture', url: 'http://127.0.0.1:4322/' },
    { name: '_gid', value: 'fixture', url: 'http://127.0.0.1:4322/' },
  ]);
  await page.getByRole('button', { name: 'Cookie preferences', exact: true }).click();
  const preferences = page.getByRole('dialog', { name: 'Manage cookie preferences', exact: true });
  await preferences.locator('input[value="analytics"]').uncheck();
  await preferences.getByRole('button', { name: 'Save preferences', exact: true }).click();
  await expect.poll(() => page.evaluate(() => (window as unknown as Record<string, unknown>)['ga-disable-G-N4J5QGY48M'])).toBe(true);
  expect((await googleCommands(page)).at(-1)).toEqual(['consent', 'update', denied]);
  expect((await context.cookies()).filter((cookie) => /^_ga|^_gid$/.test(cookie.name))).toEqual([]);
  await page.getByRole('button', { name: 'Cookie preferences', exact: true }).click();
  await preferences.locator('input[value="analytics"]').check();
  await preferences.getByRole('button', { name: 'Save preferences', exact: true }).click();
  await expect.poll(() => page.evaluate(() => (window as unknown as Record<string, unknown>)['ga-disable-G-N4J5QGY48M'])).toBe(false);
  expect(googleRequests.filter((url) => url === tagUrl)).toHaveLength(1);
  expect((await googleCommands(page)).filter((entry) => entry[0] === 'config')).toHaveLength(1);
});

test('withdrawal also clears parent-domain Google cookies on the production subdomain', async ({ page, context, googleRequests }) => {
  // Serve the local build under the production hostname without contacting the live server.
  await context.route('https://mqtt-discover.dominikbreu.dev/**', async (route) => {
    const url = new URL(route.request().url());
    const response = await page.request.get(`http://127.0.0.1:4322${url.pathname}${url.search}`);
    await route.fulfill({ response });
  });
  await page.goto('https://mqtt-discover.dominikbreu.dev/');
  await page.getByRole('region', { name: 'We use cookies', exact: true }).getByRole('button', { name: 'Accept all', exact: true }).click();
  await expect.poll(() => googleRequests.length).toBe(1);
  await context.addCookies([
    { name: '_ga_PARENT', value: 'fixture', domain: '.dominikbreu.dev', path: '/', secure: true },
    { name: '_gid', value: 'fixture', domain: '.dominikbreu.dev', path: '/', secure: true },
    { name: '_ga_CHILD', value: 'fixture', domain: 'mqtt-discover.dominikbreu.dev', path: '/', secure: true },
  ]);
  await page.getByRole('button', { name: 'Cookie preferences', exact: true }).click();
  const preferences = page.getByRole('dialog', { name: 'Manage cookie preferences', exact: true });
  await preferences.locator('input[value="analytics"]').uncheck();
  await preferences.getByRole('button', { name: 'Save preferences', exact: true }).click();
  expect((await context.cookies()).filter((cookie) => /^_ga|^_gid$/.test(cookie.name))).toEqual([]);
});

test('a parent-site consent cookie cannot bypass the prompt or override withdrawal', async ({ page, context, googleRequests }) => {
  // Create a valid accepted cookie using the real library, then simulate the main site's cookie.
  await page.goto('/');
  await page.getByRole('button', { name: 'Accept all', exact: true }).click();
  await expect.poll(() => googleRequests.length).toBe(1);
  const acceptedCookie = (await context.cookies()).find((cookie) => cookie.name === 'mqtt_discover_consent')!;
  await context.clearCookies();
  await context.addCookies([{ name: 'cc_cookie', value: acceptedCookie.value, domain: '.dominikbreu.dev', path: '/', secure: true }]);
  await context.route('https://mqtt-discover.dominikbreu.dev/**', async (route) => {
    const url = new URL(route.request().url());
    const response = await page.request.get(`http://127.0.0.1:4322${url.pathname}${url.search}`);
    await route.fulfill({ response });
  });
  await page.goto('https://mqtt-discover.dominikbreu.dev/');
  const banner = page.getByRole('region', { name: 'We use cookies', exact: true });
  await expect(banner).toBeVisible();
  expect(googleRequests).toHaveLength(1);
  await banner.getByRole('button', { name: 'Accept all', exact: true }).click();
  await expect.poll(() => googleRequests.length).toBe(2);
  await page.getByRole('button', { name: 'Cookie preferences', exact: true }).click();
  await page.getByRole('dialog', { name: 'Manage cookie preferences', exact: true }).getByRole('button', { name: 'Reject all', exact: true }).click();
  await page.reload();
  await page.waitForLoadState('networkidle');
  await page.goto('https://mqtt-discover.dominikbreu.dev/guides/');
  await page.waitForLoadState('networkidle');
  await expect(banner).not.toBeVisible();
  expect(googleRequests).toHaveLength(2);
  expect(await page.evaluate(() => (window as unknown as Record<string, unknown>)['ga-disable-G-N4J5QGY48M'])).toBe(true);
  const parentCookie = (await context.cookies()).find((cookie) => cookie.name === 'cc_cookie' && cookie.domain === '.dominikbreu.dev');
  expect(parentCookie!.value).toBe(acceptedCookie.value);
});
