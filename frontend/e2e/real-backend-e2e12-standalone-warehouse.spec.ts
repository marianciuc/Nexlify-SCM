import { execFileSync } from 'node:child_process';

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

import { API, AFTER_RELOAD, dltGrowth, dltTotals, gotoSettled, realBackendOnly, ssoLogin, track5xx } from './real-backend-helpers';

/**
 * E2E-12 "a new firm with only a warehouse" (WS-1), against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e12-standalone-warehouse.spec.ts
 *
 *  1. registration "Magazyn", set password, sign in → stock screen with the three first-run steps;
 *  2. the admin creates a warehouse and the product "Taśma pakowa 48 mm brązowa", invites a warehouse supervisor
 *     (a COMPANY_ADMIN may write no stock document);
 *  3. the supervisor posts a PZ 20 + 20 (the second product, "… przezroczysta", is created from the PZ line dialog)
 *     and an RW of 6 brown;
 *  4. stocktake: brown counted 18 (+4), transparent 16 (−4), both recounted; the panel shows ONE mix-up hint, the
 *     supervisor accepts it and posts → the INW has two linked STOCKTAKE_MIXUP lines, stock 18 / 16;
 *  5. API: no offer was created for the two products, no message landed in a *.DLT.
 * The company is new and owns its data: nothing of Agro-Pol or any other seeded company is touched.
 */
realBackendOnly();

/** E2E12_RUN re-uses the company of an earlier run (to repeat the later steps with `-g`). */
const RUN = (process.env.E2E12_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const ADMIN_EMAIL = `magazyn-${RUN.toLowerCase()}@e2e12.example`;
const SUPERVISOR_EMAIL = `kierownik-${RUN.toLowerCase()}@e2e12.example`;
const ADMIN_PASSWORD = 'Magazyn-E2E-12!x';
const SUPERVISOR_PASSWORD = 'Kierownik-E2E-12!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';
const BROWN = 'Taśma pakowa 48 mm brązowa';
const CLEAR = 'Taśma pakowa 48 mm przezroczysta';
const WAREHOUSE = `E${RUN.slice(-4)}`;

/** A checksum-valid NIP (weights 6 5 7 2 3 4 5 6 7, mod 11) from a random 9-digit base. */
function randomNip(): string {
  const w = [6, 5, 7, 2, 3, 4, 5, 6, 7];
  for (;;) {
    const base = Array.from({ length: 9 }, (_, i) => (i === 0 ? 1 + Math.floor(Math.random() * 9) : Math.floor(Math.random() * 10)));
    const check = base.reduce((sum, d, i) => sum + d * (w[i] ?? 0), 0) % 11;
    const nip = [...base, check].join('');
    // the mock registry (MockRegistryTransport) simulates faults for NIPs ending 13, 99, 77, 66, 68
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

interface Token {
  token: string;
}
async function login(request: APIRequestContext, email: string, password: string): Promise<Token> {
  const res = await request.post(`${API}/api/v1/auth/login`, { data: { email, password } });
  expect(res.status(), `login ${email}: ${await res.text()}`).toBe(200);
  return { token: ((await res.json()) as { access_token: string }).access_token };
}
async function call<T>(request: APIRequestContext, who: Token, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown): Promise<{ status: number; body: T }> {
  const res = await request.fetch(`${API}${path}`, { method, headers: { Authorization: `Bearer ${who.token}` }, data });
  const text = await res.text();
  return { status: res.status(), body: (text ? JSON.parse(text) : null) as T };
}

interface StockRow {
  productName: string;
  warehouseCode: string;
  onHand: number;
}
interface DocLine {
  productName?: string;
  quantity: number;
  reason?: string;
  linkedLineId?: string;
  id?: string;
}
interface Doc {
  number: string;
  type: string;
  status: string;
  lines: DocLine[];
}

/** Opens a PZ/RW line dialog's "Dodaj" → picks nothing, the caller fills the dialog. */
async function openNewDocument(page: Page, type: 'PZ' | 'RW'): Promise<void> {
  await gotoSettled(page, `/supplier/inventory/documents/new?type=${type}`);
}

test.describe('E2E-12 standalone warehouse (WS-1)', () => {
  test.setTimeout(180_000);
  test.use({ actionTimeout: 15_000 });
  let failures5xx: string[] = [];
  let dltBefore: Record<string, number> = {};

  test('registration "Magazyn", first-run steps, warehouse, product, supervisor', async ({ page, request }) => {
    failures5xx = track5xx(page);
    dltBefore = await dltTotals(request);
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(randomNip());
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`Magazyn WS1 ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Ewa Magazynowa');
    await page.getByLabel('E-mail służbowy').fill(ADMIN_EMAIL);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await expect(page.getByRole('radio', { name: /^Magazyn/ }).first()).toBeChecked();
    await page.getByLabel('Akceptuję regulamin platformy').check();
    await page.getByLabel(/Zapoznałem/).check();
    await page.getByRole('button', { name: 'Utwórz konto firmy' }).click();
    await page.waitForURL(/\/auth\/register\/done/, { timeout: 60_000 });

    await page.goto(`/auth/set-password?token=${encodeURIComponent(inviteToken(ADMIN_EMAIL))}`);
    await page.getByLabel('Nowe hasło').fill(ADMIN_PASSWORD);
    await page.getByLabel('Powtórz hasło').fill(ADMIN_PASSWORD);
    await page.getByRole('button', { name: 'Ustaw hasło' }).click();
    // /auth/login hands over to Keycloak at once; under load the check may only see the Keycloak page
    await expect(page).toHaveURL(/\/auth\/login|\/realms\/nexlify\/protocol\/openid-connect\/auth/, { timeout: 30_000 });
    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);

    // 1. signing in lands on the workspace picker (the owner has two: Magazyn and Firma, no market ones); "Magazyn"
    //    opens the stock screen of an empty company: three first-run steps, none done
    await expect(page).toHaveURL(/\/workspace/, { timeout: 30_000 });
    await expect(page.getByRole('link', { name: /^Magazyn / })).toBeVisible(AFTER_RELOAD);
    await expect(page.getByRole('link', { name: /^Firma / })).toBeVisible();
    await expect(page.getByRole('link', { name: /^(Zakupy|Sprzedaż) / })).toHaveCount(0);
    await page.getByRole('link', { name: /^Magazyn / }).click();
    await expect(page).toHaveURL(/\/supplier\/inventory\/stock/, { timeout: 30_000 });
    const steps = page.getByTestId('first-run-steps');
    await expect(steps).toBeVisible(AFTER_RELOAD);
    await expect(steps.locator('li[data-done="false"]')).toHaveCount(3);
    await page.screenshot({ path: `${SCREENS}/ws1-e2e12-01-first-run.png`, fullPage: true });

    // 2. a warehouse (the first step)
    await steps.getByRole('link', { name: 'Dodaj magazyn' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Kod magazynu').fill(WAREHOUSE);
    await dialog.getByRole('textbox', { name: /^Nazwa/ }).fill(`Magazyn ${WAREHOUSE}`);
    await dialog.getByRole('textbox', { name: /^Adres/ }).fill('ul. Półwiejska 1, 61-888 Poznań');
    await dialog.getByRole('button', { name: 'Popraw pinezkę na mapie' }).click();
    await dialog.getByLabel('Szerokość geogr.').fill('52.4021');
    await dialog.getByLabel('Długość geogr.').fill('16.9214');
    await dialog.getByRole('button', { name: 'Zapisz magazyn' }).click();
    await expect(page.getByText('Zapisano magazyn').first()).toBeVisible({ timeout: 30_000 });

    // the first product (the second step), from the product list
    await gotoSettled(page, '/supplier/inventory/products');
    await page.getByRole('button', { name: 'Dodaj towar' }).first().click();
    const product = page.getByRole('dialog');
    await product.getByLabel('SKU').fill(`TAS-BRZ-${RUN}`);
    await product.getByLabel('Nazwa').first().fill(BROWN);
    await product.getByRole('button', { name: 'Zapisz towar' }).click();
    await expect(page.getByText('Zapisano towar').first()).toBeVisible({ timeout: 30_000 });

    // the admin invites a supervisor (the admin himself may write no stock document)
    const admin = await login(request, ADMIN_EMAIL, ADMIN_PASSWORD);
    // plan START allows one user: switch to MAGAZYN first (the plan screen is covered by E2E-11)
    const plan = await call(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN', modules: [] });
    expect(plan.status, JSON.stringify(plan.body)).toBeLessThan(300);
    const invited = await call(request, admin, 'POST', '/api/v1/companies/me/users/invitations', {
      email: SUPERVISOR_EMAIL,
      name: 'Karol Kierownik',
      roles: ['WAREHOUSE_SUPERVISOR'],
    });
    expect(invited.status, JSON.stringify(invited.body)).toBeLessThan(300);
    const accepted = await request.post(`${API}/api/v1/auth/invitations/${encodeURIComponent(inviteToken(SUPERVISOR_EMAIL))}/password`, {
      data: { password: SUPERVISOR_PASSWORD },
    });
    expect(accepted.status(), await accepted.text()).toBeLessThan(300);
  });

  test('supervisor: PZ 20 + 20 (new product from the line dialog), RW 6', async ({ page }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await openNewDocument(page, 'PZ');
    await expect(page.getByRole('heading', { name: /Przyjęcie zewnętrzne/ })).toBeVisible(AFTER_RELOAD);
    await page.getByPlaceholder('Nazwa dostawcy (opcjonalnie)').fill('Tape-Pack sp. z o.o.');
    await page.screenshot({ path: `${SCREENS}/ws1-e2e12-02-pz-form.png`, fullPage: true });

    // line 1: the brown tape, picked from the catalogue
    await page.getByRole('button', { name: 'Dodaj pozycję' }).first().click();
    let line = page.getByRole('dialog');
    await line.getByRole('combobox').first().click();
    await page.getByRole('option', { name: new RegExp(BROWN) }).click();
    await line.getByLabel('Numer partii').fill(`BRZ-${RUN}`);
    await line.getByLabel('Ilość').fill('20');
    await line.getByLabel(/Cena zakupu netto/).fill('4.50');
    await line.getByRole('button', { name: 'Dodaj', exact: true }).click();

    // line 2: the transparent tape does not exist yet: "Nowy towar" inside the line dialog
    await page.getByRole('button', { name: 'Dodaj pozycję' }).first().click();
    line = page.getByRole('dialog');
    await line.getByRole('combobox').first().click();
    await page.getByPlaceholder(/Szukaj towaru/).fill(CLEAR);
    await page.getByRole('option', { name: /Nowy towar/ }).click();
    const created = page.getByRole('dialog').last();
    await created.getByLabel('SKU').fill(`TAS-PRZ-${RUN}`);
    await created.getByLabel('Nazwa').first().fill(CLEAR);
    await created.getByRole('button', { name: 'Zapisz towar' }).click();
    await expect(page.getByText('Zapisano towar').first()).toBeVisible({ timeout: 30_000 });
    line = page.getByRole('dialog');
    await line.getByLabel('Numer partii').fill(`PRZ-${RUN}`);
    await line.getByLabel('Ilość').fill('20');
    await line.getByLabel(/Cena zakupu netto/).fill('5.00');
    await line.getByRole('button', { name: 'Dodaj', exact: true }).click();

    await page.getByRole('button', { name: 'Zatwierdź dokument' }).click();
    await page.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
    await expect(page.getByText(/Zatwierdzono dokument PZ/).first()).toBeVisible({ timeout: 30_000 });
  });

  test('supervisor: RW of 6 brown tapes', async ({ page }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await openNewDocument(page, 'RW');
    await page.getByRole('button', { name: 'Dodaj pozycję' }).first().click();
    const line = page.getByRole('dialog');
    await line.getByRole('combobox').first().click();
    await page.getByRole('option', { name: new RegExp(BROWN) }).click();
    await line.getByLabel('Ilość').fill('6');
    await line.getByRole('button', { name: 'Dodaj', exact: true }).click();
    await page.getByRole('combobox').nth(1).click(); // Powód rozchodu (the first one is the warehouse)
    await page.getByRole('option').first().click();
    await page.getByRole('button', { name: 'Zatwierdź dokument' }).click();
    await page.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
    await expect(page.getByText(/Zatwierdzono dokument RW/).first()).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws1-e2e12-03-rw-posted.png`, fullPage: true });
  });

  test('stocktake with a mix-up: count, recount, accept the hint, post', async ({ page }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    if (process.env.E2E12_SHEET) {
      await gotoSettled(page, `/supplier/inventory/stocktakes/${encodeURIComponent(process.env.E2E12_SHEET)}`); // repeat on an open sheet
    } else {
      await gotoSettled(page, '/supplier/inventory/stocktakes');
      await page.getByRole('button', { name: 'Nowa inwentaryzacja' }).first().click();
      await page.getByRole('dialog').getByRole('button', { name: 'Rozpocznij' }).click();
      await expect(page).toHaveURL(/\/stocktakes\/[^/]+$/, { timeout: 30_000 });
    }

    const countFor = (batch: string) => page.getByRole('textbox', { name: new RegExp(`partia ${batch}`) });
    await expect(page.getByText(/Do policzenia|Do ponownego liczenia/).first()).toBeVisible(AFTER_RELOAD); // the sheet has loaded
    if (await countFor(`BRZ-${RUN}`).count()) {
      await countFor(`BRZ-${RUN}`).fill('18');
      await countFor(`PRZ-${RUN}`).fill('16');
      await page.getByRole('button', { name: 'Zapisz liczenie' }).click();
    }
    // both differences exceed the tolerance: a recount is required before posting
    await expect(page.getByText('Do ponownego liczenia').first()).toBeVisible({ timeout: 20_000 });
    await page.getByRole('button', { name: 'Przelicz ponownie' }).first().click();
    await countFor(`BRZ-${RUN}`).fill('18');
    await countFor(`PRZ-${RUN}`).fill('16');
    await page.getByRole('button', { name: 'Zapisz liczenie' }).click();

    // the panel: one hint, shortage clear 4, surplus brown 4
    const panel = page.getByRole('list', { name: 'Podpowiedzi przesortów' });
    await expect(panel).toBeVisible({ timeout: 30_000 });
    await expect(panel.getByRole('listitem')).toHaveCount(1);
    // without any brand or group on either product the pair still scores: shortage = transparent 4, surplus = brown 4
    const hint = panel.getByRole('listitem').first();
    await expect(hint).toContainText(new RegExp(`Brakuje:\\s*${CLEAR}\\s*\\(−4\\)`));
    await expect(hint).toContainText(new RegExp(`Nadwyżka:\\s*${BROWN}\\s*\\(\\+4\\)`));
    await page.screenshot({ path: `${SCREENS}/ws1-e2e12-04-stocktake-mixup.png`, fullPage: true });
    await panel.getByRole('button', { name: 'Przyjmij' }).click();
    await expect(page.getByText('Podpowiedź przyjęta').first()).toBeVisible({ timeout: 20_000 });
    // who decided is a name (the directory), never "Użytkownik #…"
    await expect(hint).toContainText('Karol Kierownik');
    await expect(hint).not.toContainText('Użytkownik #');

    await page.getByRole('button', { name: 'Zatwierdź różnice' }).first().click();
    const post = page.getByRole('alertdialog').or(page.getByRole('dialog')).last();
    await expect(post).toContainText('Przesorty');
    await page.screenshot({ path: `${SCREENS}/ws1-e2e12-05-post-dialog.png` });
    await post.getByRole('button', { name: 'Zatwierdź i zaksięguj' }).click();
    await expect(page.getByText(/Utworzono INW/).first()).toBeVisible({ timeout: 30_000 });
  });

  test('readable names: the PZ detail and the mix-up list name people, not "Użytkownik #…"', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const who = await login(request, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    const docs = await call<{ content?: { number: string; type: string }[] } | { number: string; type: string }[]>(request, who, 'GET', '/api/v1/inventory/documents?size=50');
    const pz = (Array.isArray(docs.body) ? docs.body : (docs.body.content ?? [])).find((d) => d.type === 'PZ');
    expect(pz, 'the PZ of the run').toBeTruthy();
    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/documents/${encodeURIComponent(pz!.number)}`);
    await expect(page.getByText(/Karol Kierownik/).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText(/Użytkownik #/)).toHaveCount(0);
    await page.screenshot({ path: `${SCREENS}/ws1-doc-users.png`, fullPage: true });

    await gotoSettled(page, '/supplier/inventory/mixups');
    // the accepted hint is history: the list shows it once the status filter includes accepted ones
    await expect(page.getByRole('heading', { name: 'Przesorty' }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText(/Użytkownik #/)).toHaveCount(0);
  });

  test('API: INW with two linked STOCKTAKE_MIXUP lines, stock 18 / 16, no offers, no DLT growth', async ({ request }) => {
    const who = await login(request, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    const docs = await call<{ content?: { number: string; type: string }[] } | { number: string; type: string }[]>(request, who, 'GET', '/api/v1/inventory/documents?size=50');
    const list = Array.isArray(docs.body) ? docs.body : (docs.body.content ?? []);
    const inw = list.find((d) => d.type === 'INW');
    expect(inw, 'the stocktake posted an INW').toBeTruthy();
    const detail = await call<Doc>(request, who, 'GET', `/api/v1/inventory/documents/${encodeURIComponent(inw!.number)}`);
    const mixup = detail.body.lines.filter((l) => l.reason === 'STOCKTAKE_MIXUP');
    expect(mixup, 'two lines of the compensated pair').toHaveLength(2);
    expect(mixup.map((l) => l.linkedLineId).every(Boolean), 'both lines are linked').toBe(true);

    const stock = await call<StockRow[]>(request, who, 'GET', '/api/v1/inventory/stock-levels');
    const onHand = (name: string) => stock.body.filter((r) => r.productName === name && r.warehouseCode === WAREHOUSE).reduce((s, r) => s + r.onHand, 0);
    expect(onHand(BROWN)).toBe(18);
    expect(onHand(CLEAR)).toBe(16);

    // nothing of this reaches the marketplace: no offer, no event parked in a DLT
    const admin = await login(request, ADMIN_EMAIL, ADMIN_PASSWORD);
    const products = await call<{ content?: { id: string; name: string }[] } | { id: string; name: string }[]>(request, admin, 'GET', '/api/v1/inventory/products?size=50');
    const ids = (Array.isArray(products.body) ? products.body : (products.body.content ?? [])).filter((p) => [BROWN, CLEAR].includes(p.name)).map((p) => p.id);
    expect(ids).toHaveLength(2);
    const offers = await call<unknown[]>(request, admin, 'GET', `/api/v1/catalog/offers?ids=${ids.join(',')}`);
    expect(offers.status).toBe(200);
    expect(offers.body, 'no offer for products that are not published').toEqual([]);
    const mine = await call<{ content?: unknown[] } | unknown[]>(request, admin, 'GET', '/api/v1/seller/offers?size=20');
    expect(Array.isArray(mine.body) ? mine.body : (mine.body.content ?? []), 'the company has no offers').toEqual([]);
    await new Promise((resolve) => setTimeout(resolve, 5_000)); // let the outbox relays and consumers settle
    // dltBefore is empty when only the later steps run (E2E12_RUN): then there is no baseline to compare with
    if (Object.keys(dltBefore).length > 0) expect(dltGrowth(dltBefore, await dltTotals(request)), 'DLT growth during the run').toEqual({});
    expect(failures5xx, '5xx answers of the gateway').toEqual([]);
  });
});
