import { expect, test } from '@playwright/test';

/**
 * Browser SSO on the k3d stand at its configured Traefik port (HTTP_PORT, k8s/scripts/stand.sh): portal → Keycloak
 * login page (auth.nexlify.localhost:<port>, realm `nexlify`, redirect URI of the realm rendered for that port by
 * k8s/scripts/prepare.sh) → code exchange by users → back on the portal with a session whose API calls succeed.
 *   STAND_URL=http://app.nexlify.localhost:8880 corepack pnpm exec playwright test -c playwright.stand.config.ts
 */
const STAND = process.env.STAND_URL ?? '';
const EMAIL = process.env.STAND_USER ?? 'purchaser@baltyk.pl';
const PASSWORD = process.env.E2E_PASSWORD ?? 'Demo1234!';
const SHOTS = process.env.STAND_SHOTS ?? '../docs/superpowers/k3d-screens';

test.skip(!STAND, 'set STAND_URL (k3d stand, e.g. http://app.nexlify.localhost:8880)');

test('SSO login through Keycloak on the stand port', async ({ page }) => {
  test.setTimeout(180_000);
  const app = new URL(STAND);
  const authOrigin = `${app.protocol}//auth.${app.hostname.replace(/^app\./, '')}${app.port ? `:${app.port}` : ''}`;
  const apiCalls: string[] = [];
  const failures: string[] = [];
  page.on('response', (r) => {
    if (!r.url().includes('/api/v1/')) return;
    apiCalls.push(`${r.status()} ${r.request().method()} ${new URL(r.url()).pathname}`);
    if (r.status() >= 400 && r.status() !== 401) failures.push(`${r.status()} ${r.request().method()} ${r.url()}`);
  });
  page.on('console', (m) => { if (m.type() === 'error') console.log(`[console] ${m.text()}`); });

  await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
  await page.goto(new URL('/auth/login', STAND).toString());
  // The login screen redirects to Keycloak once the discovery document answered ("Spróbuj ponownie" otherwise).
  const retry = page.getByRole('button', { name: 'Spróbuj ponownie' });
  await expect
    .poll(async () => {
      if (page.url().startsWith(`${authOrigin}/realms/nexlify/`)) return true;
      if (await retry.isVisible().catch(() => false)) await retry.click({ timeout: 2_000 }).catch(() => undefined);
      return false;
    }, { timeout: 60_000, intervals: [1_000, 2_000] })
    .toBe(true);
  const kc = new URL(page.url());
  console.log(`keycloak login page: ${kc.origin}${kc.pathname}`);
  console.log(`redirect_uri: ${kc.searchParams.get('redirect_uri')}`);
  expect(kc.searchParams.get('redirect_uri')).toBe(`${app.origin}/auth/callback`);
  await page.screenshot({ path: `${SHOTS}/stand-sso-1-keycloak.png` });

  await page.fill('#username', EMAIL);
  await page.fill('#password', PASSWORD);
  await Promise.all([
    page.waitForURL((u) => u.origin === app.origin && !u.pathname.startsWith('/auth'), { timeout: 90_000 }),
    page.click('#kc-login'),
  ]);
  console.log(`landed on: ${page.url()}`);
  // A signed-in page: the user menu shows the account, and the portal's API calls went through the gateway.
  await expect(page.getByText(EMAIL).or(page.getByText('Bałtyk')).first()).toBeVisible({ timeout: 30_000 });
  // Authenticated data calls of the SPA (Bearer token, cross-origin app → api on the same port: CORS) answer 200.
  await page.waitForResponse((r) => /\/api\/v1\/(orders|analytics)/.test(r.url()) && r.status() === 200, { timeout: 30_000 });
  await page.goto(new URL('/buyer/catalog', STAND).toString());
  await expect(page.getByText(/Paleta EUR/).first()).toBeVisible({ timeout: 30_000 });
  await page.screenshot({ path: `${SHOTS}/stand-sso-2-portal.png`, fullPage: true });
  console.log(`api calls: ${[...new Set(apiCalls)].slice(0, 15).join(' | ')}`);
  expect(apiCalls).toContain('200 POST /api/v1/auth/exchange-code');
  expect(failures).toEqual([]);
});
