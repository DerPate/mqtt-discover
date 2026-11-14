import { expect, test as base } from '@playwright/test';
import type { Page } from '@playwright/test';

export const test = base.extend<{ googleRequests: string[] }>({
  googleRequests: [async ({ context }, use) => {
    const requests: string[] = [];
    await context.route(/^https:\/\/(?:[^/]+\.)?(?:googletagmanager\.com|google-analytics\.com|analytics\.google\.com)\//, async (route) => {
      requests.push(route.request().url());
      // Verify our script-loading boundary without sending test traffic to Google.
      await route.fulfill({ status: 200, contentType: 'text/javascript', body: '' });
    });
    await use(requests);
  }, { auto: true }],
});

export { expect };

export function googleCommands(page: Page) {
  return page.evaluate(() => {
    const data = (window as Window & { dataLayer?: ArrayLike<unknown>[] }).dataLayer ?? [];
    return data.map((entry) => Array.from(entry));
  });
}
