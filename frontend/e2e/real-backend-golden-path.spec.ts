import { expect, test, type Page } from '@playwright/test';

import { ensureStock, retryWhileAtUnpaidLimit } from './real-backend-helpers';

/**
 * Golden path against the REAL backend (no fixtures). Opt-in:
 *
 *   backend/scripts/dev-up.sh                                   # 10 services + gateway, profile local
 *   cd frontend && VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 pnpm dev   # UI on :3000
 *   E2E_REAL_BACKEND=1 pnpm exec playwright test e2e/real-backend-golden-path.spec.ts
 *
 * Sign-in goes through Keycloak SSO (realm `nexlify`, demo password Demo1234!). The spec covers the buyer half of
 * the flow: catalog → cart with two sellers → checkout (saga reserves stock) → card payment on the FAKE gateway's
 * simulated Stripe page → both orders leave AWAITING_PAYMENT. Warehouse, planning and driver steps are documented in
 * docs/superpowers/b7-screens (they depend on the planning day and are driven manually / by API).
 */
const BASE = process.env.E2E_BASE_URL ?? 'http://localhost:3000';
// Every page.goto is a full reload: the SPA first restores the session (POST /auth/refresh rotates the opaque tokens
// and refreshes the Keycloak tokens, ~1–2.5 s) before any data query, so first-paint assertions get a longer budget.
const AFTER_RELOAD = { timeout: 20_000 };
const PASSWORD = process.env.E2E_PASSWORD ?? 'Demo1234!';

test.skip(process.env.E2E_REAL_BACKEND !== '1', 'set E2E_REAL_BACKEND=1 (needs dev-up.sh + vite with VITE_FIXTURES=false)');
test.use({ baseURL: BASE, locale: 'pl-PL' });
test.describe.configure({ mode: 'serial' });

async function ssoLogin(page: Page, email: string): Promise<void> {
  await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
  await page.goto('/auth/login');
  await page.waitForURL(/\/realms\/nexlify\//, { timeout: 20_000 });
  await page.fill('#username', email);
  await page.fill('#password', PASSWORD);
  await Promise.all([page.waitForURL(/localhost:3000\/(?!auth)/, { timeout: 30_000 }), page.click('#kc-login')]);
}

async function addToCart(page: Page, product: string): Promise<void> {
  await page.getByRole('button', { name: `Dodaj do koszyka — ${product}` }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Dodaj do koszyka', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
}

/** Stock the two cart lines need: the shared stand is drained by every run (precondition, like the other specs). */
const STOCK = [
  { email: 'warehouse@agropol.pl', productName: 'Nawóz NPK 15-15-15 25 kg', warehouseCode: 'STG1', minAvailable: 100, unitPrice: '62.00' },
  { email: 'warehouse@megatrade.pl', productName: 'Paleta EUR 1200×800', warehouseCode: 'GDY1', minAvailable: 100, unitPrice: '41.00' },
];

test('purchaser buys from two sellers and pays both orders', async ({ page, request }) => {
  test.setTimeout(240_000);
  for (const { email, ...stock } of STOCK) {
    const received = await ensureStock(request, email, { ...stock, spec: 'GOLDEN' });
    if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} ${stock.productName} into ${stock.warehouseCode} (precondition)` });
  }
  const failures: string[] = [];
  page.on('response', (r) => {
    if (r.url().includes(':8090/api/') && r.status() >= 500) failures.push(`${r.status()} ${r.request().method()} ${r.url()}`);
  });

  await ssoLogin(page, 'purchaser@baltyk.pl');
  await page.goto('/buyer/catalog');
  await addToCart(page, 'Nawóz NPK 15-15-15 25 kg'); // Agro-Pol
  await addToCart(page, 'Paleta EUR 1200×800'); // Mega-Trade

  await page.goto('/buyer/cart');
  await expect(page.getByText(/2 pozycje od 2 sprzedawców/)).toBeVisible(AFTER_RELOAD);
  await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
  // The buyer is shared with the parallel checkout specs: a checkout at its unpaid-orders limit (R4) is repeated.
  const placedRes = await retryWhileAtUnpaidLimit('checkout of the golden path', async () => {
    const placed = page.waitForResponse((r) => r.request().method() === 'POST' && /\/api\/v1\/checkout$/.test(r.url()));
    await page.getByRole('button', { name: 'Złóż zamówienia' }).click();
    const res = await placed;
    return { status: res.status(), body: await res.text() };
  });
  expect(placedRes.status, placedRes.body).toBeLessThan(300);
  const placedBody = JSON.parse(placedRes.body) as { orders: { number: string }[] };
  const numbers = placedBody.orders.map((o) => o.number);
  expect(numbers).toHaveLength(2);

  await page.waitForURL(/\/buyer\/checkout\/done\?group=/, { timeout: 30_000 });
  const groupUrl = page.url();
  await expect(page.getByRole('button', { name: 'Opłać teraz' })).toBeVisible({ timeout: 60_000 });

  for (let i = 0; i < 2; i++) {
    await page.goto(groupUrl);
    await page.getByRole('button', { name: 'Opłać teraz' }).click();
    await page.getByRole('button', { name: 'Przejdź do płatności' }).click();
    await page.waitForURL(/\/buyer\/payments\/stripe/, { timeout: 20_000 });
    await page.getByRole('button', { name: 'Zapłać' }).click();
    await page.waitForURL(/\/buyer\/payments\/return/, { timeout: 30_000 });
    await expect(page.getByText('Płatność przyjęta', { exact: true })).toBeVisible({ timeout: 30_000 });
  }

  await page.goto('/buyer/orders');
  for (const number of numbers) {
    const row = page.getByRole('row', { name: new RegExp(number.replace(/\//g, '\\/')) });
    await expect(row).toBeVisible(AFTER_RELOAD);
    await expect(row).not.toContainText('Do zapłaty');
  }
  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
