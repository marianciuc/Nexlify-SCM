import { execFileSync } from 'node:child_process';

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

import { API, AFTER_RELOAD, api, apiLogin, apiOk, gotoSettled, poll, realBackendOnly, ssoLogin, track5xx, type ApiSession } from './real-backend-helpers';

/**
 * E2E-18 — API keys as a way to log in (WS-0b), against the REAL backend.
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e18-api-keys.spec.ts
 *
 * 1. Agro-Pol (Magazyn Pro): the company admin issues a key in the UI; the secret is shown once. A machine calls the
 *    gateway with `Authorization: ApiKey …` (and `X-Api-Key`): imports and exports work, anything else is 403
 *    API_KEY_SCOPE_DENIED, another connection of the company is 403 API_KEY_CONNECTION_MISMATCH, a forged identity
 *    header changes nothing; "last used" shows up on the connection. The admin generates a new key in the UI with an
 *    overlap (both work), then without overlap (the older ones stop at once), then revokes it (401 at once).
 * 2. A brand-new company without the feature API: the screen shows the plan gate, issuing a key is 402
 *    FEATURE_NOT_IN_PLAN. After the upgrade to Magazyn Pro the key works; after the downgrade the SAME key answers
 *    402 again (the plan event reaches integration and the gateway's registry), and works again after the next upgrade.
 *
 * The company of part 2 is created by the spec (nothing seeded is touched); keys of part 1 are revoked at the end.
 */
realBackendOnly();

const RUN = Date.now().toString(36).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const SELLER_ADMIN = 'admin@agropol.pl';
const SELLER_OTHER_CONNECTION = 'c0000000-0000-0000-0000-000000000201'; // ERP Comarch Optima of the same company
const NEW_EMAIL = `api-${RUN.toLowerCase()}@e18.example`;
const NEW_PASSWORD = 'ApiKeys-E2E-18!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';

const CSV = ['sku;nazwa;ean;cena_netto;moq;magazyn', `E18-${RUN};Towar testowy (E2E-18);;12,50;5;SZC1`, ''].join('\r\n');

interface Connection {
  id: string;
  status: string;
  keyMask: string;
  lastUsedAt: string | null;
  rotatedAt: string | null;
}
interface Created {
  connection: Connection;
  secret: string;
}
interface Job {
  id: string;
  status: string;
}

/** A checksum-valid NIP (weights 6 5 7 2 3 4 5 6 7, mod 11) the mock registry accepts. */
function randomNip(): string {
  const w = [6, 5, 7, 2, 3, 4, 5, 6, 7];
  for (;;) {
    const base = Array.from({ length: 9 }, (_, i) => (i === 0 ? 1 + Math.floor(Math.random() * 9) : Math.floor(Math.random() * 10)));
    const check = base.reduce((sum, d, i) => sum + d * (w[i] ?? 0), 0) % 11;
    const nip = [...base, check].join('');
    if (check !== 10 && !/(13|99|77|66|68)$/.test(nip)) return nip;
  }
}

function inviteToken(email: string): string {
  const out = execFileSync(
    'docker',
    ['exec', POSTGRES_CONTAINER, 'psql', '-U', 'postgres', '-d', 'nexlify', '-tAc', `select invite_token from users.users where email = '${email}'`],
    { encoding: 'utf8' }
  ).trim();
  expect(out, `invite token of ${email}`).not.toBe('');
  return out;
}

async function login(request: APIRequestContext, email: string, password: string): Promise<ApiSession> {
  const res = await request.post(`${API}/api/v1/auth/login`, { data: { email, password } });
  expect(res.status(), `login ${email}: ${await res.text()}`).toBe(200);
  const body = (await res.json()) as { access_token: string; user: { id: string; companyId?: string } };
  return { email, token: body.access_token, userId: body.user.id, companyId: body.user.companyId ?? '' };
}

/** A call authenticated by an API key (no session at all). */
async function byKey(
  request: APIRequestContext,
  secret: string,
  method: 'GET' | 'POST',
  path: string,
  body?: unknown,
  headers: Record<string, string> = {}
): Promise<{ status: number; body: Record<string, unknown> & unknown[]; text: string }> {
  const res = await request.fetch(`${API}${path}`, { method, headers: { Authorization: `ApiKey ${secret}`, ...headers }, data: body });
  const text = await res.text();
  let parsed: unknown = null;
  try {
    parsed = text ? JSON.parse(text) : null;
  } catch {
    parsed = text;
  }
  return { status: res.status(), body: parsed as Record<string, unknown> & unknown[], text };
}

const startImport = (connectionId: string, tag: string) => ({
  connectionId,
  kind: 'OFFERS',
  fileName: `e18-${RUN}-${tag}.csv`,
  sizeBytes: CSV.length,
  rows: 1,
  idempotencyKey: `e18-${RUN}-${tag}`,
  dryRun: true,
  content: CSV,
});

/** Reads the secret the one-time dialog shows, then closes it with "Zapisałem klucz". */
async function readSecretAndConfirm(page: Page, screenshot?: string): Promise<string> {
  const well = page.getByTestId('api-key-secret');
  await expect(well).toBeVisible({ timeout: 30_000 });
  const secret = ((await well.textContent()) ?? '').trim().match(/nx_live_[A-Za-z0-9]+/)?.[0] ?? '';
  expect(secret, 'secret shown in the dialog').toMatch(/^nx_live_[A-Za-z0-9]{32}$/);
  await expect(page.getByText('Zapisz klucz teraz')).toBeVisible();
  await expect(page.locator('body')).toContainText(`Authorization: ApiKey ${secret}`);
  if (screenshot) await page.screenshot({ path: `${SCREENS}/${screenshot}`, fullPage: true });
  await page.getByTestId('api-key-confirm').click();
  await expect(well).toBeHidden();
  return secret;
}

test.describe.serial('E2E-18 API keys (WS-0b)', () => {
  test.setTimeout(240_000);
  test.use({ actionTimeout: 15_000 });
  let failures5xx: string[] = [];
  const issued: string[] = [];
  let connectionId = '';
  let key1 = '';

  test('admin of a Pro company issues a key in the UI; the secret is shown once', async ({ page, request }) => {
    failures5xx = track5xx(page);
    await ssoLogin(page, SELLER_ADMIN);
    await gotoSettled(page, '/company/integrations');
    await expect(page.getByRole('button', { name: 'Nowe połączenie' })).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId('api-plan-notice')).toHaveCount(0);

    await page.getByRole('button', { name: 'Nowe połączenie' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Nazwa').fill(`API E2E-18 ${RUN}`);
    await dialog.getByRole('button', { name: 'Utwórz' }).click();
    key1 = await readSecretAndConfirm(page, 'ws0b-e18-01-key-shown-once.png');

    await expect(page).toHaveURL(/\/company\/integrations\/[0-9a-f-]{36}/, { timeout: 30_000 });
    connectionId = page.url().match(/integrations\/([0-9a-f-]{36})/)![1]!;
    issued.push(connectionId);
    // the secret is gone for good: the screen shows only the mask
    await expect(page.locator('body')).not.toContainText(key1);
    await expect(page.locator('body')).toContainText(`nx_live_…${key1.slice(-4)}`);

    const admin = await apiLogin(request, SELLER_ADMIN);
    const list = await apiOk<Connection[]>(request, admin, 'GET', '/api/v1/integrations/connections');
    const mine = list.find((c) => c.id === connectionId)!;
    expect(mine.status).toBe('ACTIVE');
    expect(mine.keyMask).toBe(`nx_live_…${key1.slice(-4)}`);
    expect(JSON.stringify(list)).not.toContain(key1);
  });

  test('the key logs a machine in: imports and exports work, everything else is refused', async ({ request }) => {
    // Gateway → Redis registry: published right after the commit
    const listed = await poll(async () => {
      const r = await byKey(request, key1, 'GET', '/api/v1/imports');
      return r.status === 200 ? r : null;
    }, 'the new key is accepted by the gateway');
    expect(Array.isArray(listed.body)).toBe(true);

    // a forged identity next to the key changes nothing: the tenant comes from the key
    const forged = await byKey(request, key1, 'GET', '/api/v1/imports', undefined, {
      'X-Tenant-Id': '00000000-0000-0000-0000-000000000099',
      'X-User-Id': '99999999-9999-9999-9999-999999999999',
      'X-Acting-Company-Id': '00000000-0000-0000-0000-000000000099',
    });
    expect(forged.status).toBe(200);

    // the same key through X-Api-Key, on exports
    const viaHeader = await request.fetch(`${API}/api/v1/exports`, { headers: { 'X-Api-Key': key1 } });
    expect(viaHeader.status(), await viaHeader.text()).toBe(200);

    const started = await byKey(request, key1, 'POST', '/api/v1/imports', startImport(connectionId, 'own'));
    expect(started.status, started.text).toBeLessThan(300);
    const job = await poll(async () => {
      const j = await byKey(request, key1, 'GET', `/api/v1/imports/${(started.body as unknown as Job).id}`);
      return j.status === 200 && /COMPLETED|FAILED|REJECTED/.test((j.body as unknown as Job).status) ? (j.body as unknown as Job) : null;
    }, 'dry-run import by key finished');
    expect(job.status).toMatch(/COMPLETED/);

    // another connection of the same company: a key acts on its own connection only
    const other = await byKey(request, key1, 'POST', '/api/v1/imports', startImport(SELLER_OTHER_CONNECTION, 'other'));
    expect(other.status).toBe(403);
    expect(other.body.code).toBe('API_KEY_CONNECTION_MISMATCH');

    // anything that is not import / export: refused at the gateway
    for (const path of ['/api/v1/orders', '/api/v1/integrations/connections', '/api/v1/companies/me', '/api/v1/auth/login']) {
      const r = await byKey(request, key1, 'GET', path);
      expect([path, r.status, r.body.code]).toEqual([path, 403, 'API_KEY_SCOPE_DENIED']);
    }
    const post = await byKey(request, key1, 'POST', '/api/v1/exports', { format: 'CSV', scope: 'OFFERS' });
    expect(post.status).toBe(403);

    // garbage is 401 and says nothing about why
    const bad = await byKey(request, `nx_live_${'x'.repeat(32)}`, 'GET', '/api/v1/imports');
    expect(bad.status).toBe(401);
    expect(bad.body.code).toBe('API_KEY_INVALID');
    expect((await request.fetch(`${API}/api/v1/imports`, { headers: { Authorization: 'ApiKey nope' } })).status()).toBe(401);
  });

  test('"last used" shows up on the connection (gateway marker → database)', async ({ page, request }) => {
    const admin = await apiLogin(request, SELLER_ADMIN);
    const seen = await poll(
      async () => {
        const c = await apiOk<Connection>(request, admin, 'GET', `/api/v1/integrations/connections/${connectionId}`);
        return c.lastUsedAt ? c : null;
      },
      'lastUsedAt set from the gateway marker',
      90_000
    );
    expect(Date.now() - Date.parse(seen.lastUsedAt!)).toBeLessThan(5 * 60_000);
    await ssoLogin(page, SELLER_ADMIN);
    await gotoSettled(page, `/company/integrations/${connectionId}`);
    await expect(page.getByText('Ostatnie użycie')).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('jeszcze nie użyto')).toHaveCount(0);
  });

  test('"Wygeneruj nowy klucz": with overlap both keys work, without it the old ones stop at once', async ({ page, request }) => {
    await ssoLogin(page, SELLER_ADMIN);
    await gotoSettled(page, `/company/integrations/${connectionId}`);
    await page.getByTestId('rotate-key').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByTestId('rotate-grace').click();
    await page.getByRole('option', { name: '1 godzinę' }).click();
    await page.screenshot({ path: `${SCREENS}/ws0b-e18-02-rotate-dialog.png`, fullPage: true });
    await dialog.getByRole('button', { name: 'Wygeneruj klucz' }).click();
    const key2 = await readSecretAndConfirm(page);
    expect(key2).not.toBe(key1);
    await expect(page.getByText('Nowy klucz wygenerowano')).toBeVisible(AFTER_RELOAD);

    expect((await byKey(request, key2, 'GET', '/api/v1/imports')).status).toBe(200);
    expect((await byKey(request, key1, 'GET', '/api/v1/imports')).status, 'old key inside the overlap').toBe(200);

    // without overlap: key2 and key1 both end at once
    const admin = await apiLogin(request, SELLER_ADMIN);
    const third = await apiOk<Created>(request, admin, 'POST', `/api/v1/integrations/connections/${connectionId}/rotate`, { graceMinutes: 0 });
    const key3 = third.secret;
    expect(key3).not.toBe(key2);
    expect(third.connection.rotatedAt).not.toBeNull();
    expect((await byKey(request, key3, 'GET', '/api/v1/imports')).status).toBe(200);
    for (const old of [key1, key2]) {
      const r = await byKey(request, old, 'GET', '/api/v1/imports');
      expect([r.status, r.body.code]).toEqual([401, 'API_KEY_INVALID']);
    }

    // revoke: the key stops on the next call
    const revoked = await apiOk<Connection>(request, admin, 'POST', `/api/v1/integrations/connections/${connectionId}/revoke`);
    expect(revoked.status).toBe('REVOKED');
    const after = await byKey(request, key3, 'GET', '/api/v1/imports');
    expect([after.status, after.body.code]).toEqual([401, 'API_KEY_INVALID']);
    const rotateRevoked = await api(request, admin, 'POST', `/api/v1/integrations/connections/${connectionId}/rotate`, { graceMinutes: 0 });
    expect(rotateRevoked.status).toBe(409);
  });

  test('a company without the feature API: plan gate in the UI, 402 on issuing; the plan decides, also for an existing key', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(randomNip());
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`API keys E2E-18 ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Adam Api');
    await page.getByLabel('E-mail służbowy').fill(NEW_EMAIL);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Akceptuję regulamin platformy').check();
    await page.getByLabel(/Zapoznałem/).check();
    await page.getByRole('button', { name: 'Utwórz konto firmy' }).click();
    await page.waitForURL(/\/auth\/register\/done/, { timeout: 60_000 });
    await page.goto(`/auth/set-password?token=${encodeURIComponent(inviteToken(NEW_EMAIL))}`);
    await page.getByLabel('Nowe hasło').fill(NEW_PASSWORD);
    await page.getByLabel('Powtórz hasło').fill(NEW_PASSWORD);
    await page.getByRole('button', { name: 'Ustaw hasło' }).click();
    await expect(page).toHaveURL(/\/auth\/login|\/realms\/nexlify\/protocol\/openid-connect\/auth/, { timeout: 30_000 });
    await ssoLogin(page, NEW_EMAIL, NEW_PASSWORD);

    // the plan gate on the screen; "Nowe połączenie" opens the upgrade dialog instead of a form that would fail
    await gotoSettled(page, '/company/integrations');
    await expect(page.getByTestId('api-plan-notice')).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Dostęp przez API jest w planie Magazyn Pro')).toBeVisible();
    await page.getByRole('button', { name: 'Nowe połączenie' }).click();
    await expect(page.getByTestId('plan-upgrade-dialog')).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws0b-e18-03-plan-gate.png`, fullPage: true });
    await page.getByRole('button', { name: 'Zamknij' }).first().click();

    // and the backend says the same
    const admin = await login(request, NEW_EMAIL, NEW_PASSWORD);
    const body = { name: `API ${RUN}`, type: 'CSV_API', scopes: ['OFFERS'] };
    const refused = await api<{ code: string }>(request, admin, 'POST', '/api/v1/integrations/connections', body);
    expect([refused.status, refused.body.code]).toEqual([402, 'FEATURE_NOT_IN_PLAN']);

    // upgrade → key → works
    const up = await api(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN_PRO', modules: [] });
    expect(up.status, up.text).toBeLessThan(300);
    const created = await poll(async () => {
      const r = await api<Created>(request, admin, 'POST', '/api/v1/integrations/connections', body);
      return r.status === 201 ? r.body : null;
    }, 'a key can be issued after the upgrade (entitlements event reached integration)');
    const key = created.secret;
    expect((await poll(async () => {
      const r = await byKey(request, key, 'GET', '/api/v1/imports');
      return r.status === 200 ? r : null;
    }, 'the key works on Magazyn Pro')).status).toBe(200);

    // downgrade → the SAME key is refused with 402 (plan event → integration → registry flag)
    const down = await api(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN', modules: [] });
    expect(down.status, down.text).toBeLessThan(300);
    const gated = await poll(async () => {
      const r = await byKey(request, key, 'GET', '/api/v1/imports');
      return r.status === 402 ? r : null;
    }, 'the key answers 402 after the downgrade', 60_000);
    expect(gated.body.code).toBe('FEATURE_NOT_IN_PLAN');
    const rotateGated = await api<{ code: string }>(request, admin, 'POST', `/api/v1/integrations/connections/${created.connection.id}/rotate`, { graceMinutes: 0 });
    expect([rotateGated.status, rotateGated.body.code]).toEqual([402, 'FEATURE_NOT_IN_PLAN']);

    // upgrade again → the key works again; then it is revoked (a revoked key does not come back with the plan)
    const again = await api(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN_PRO', modules: [] });
    expect(again.status, again.text).toBeLessThan(300);
    await poll(async () => ((await byKey(request, key, 'GET', '/api/v1/imports')).status === 200 ? true : null), 'the key works again', 60_000);
    await apiOk(request, admin, 'POST', `/api/v1/integrations/connections/${created.connection.id}/revoke`);
    expect((await byKey(request, key, 'GET', '/api/v1/imports')).status).toBe(401);
  });

  test.afterAll(async ({ request }) => {
    // part 1's connection is already revoked; revoke defensively when a failed run left it active
    try {
      const admin = await apiLogin(request, SELLER_ADMIN);
      for (const id of issued) await api(request, admin, 'POST', `/api/v1/integrations/connections/${id}/revoke`);
    } catch {
      // best effort
    }
    expect(failures5xx, 'no 5xx from the gateway').toEqual([]);
  });
});
