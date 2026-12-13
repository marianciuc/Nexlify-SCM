import { execFileSync } from 'node:child_process';

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

import { API, AFTER_RELOAD, api, apiOk, dltGrowth, dltTotals, gotoSettled, poll, realBackendOnly, session, ssoLogin, track5xx, type ApiSession } from './real-backend-helpers';

/**
 * E2E-16 "analytics and forecast" (WS-5), against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e16-analytics-forecast.spec.ts
 *
 * Part A, a new company per run (`E16_RUN` repeats later steps with `-g`):
 *  1. registration on "Magazyn" (no FORECAST): "Analiza -> Zapasy martwe" opens, "Uzupełnianie i prognoza" is a lock
 *     with the plan dialog, `GET /analytics/replenishment` is 402 FEATURE_NOT_IN_PLAN;
 *  2. plan "Magazyn Pro" (`PUT /companies/me/subscription`), the plan projection makes `replenishment` answer 200;
 *  3. supplier, customer, PO 100 x 10.00 sent and received (PZ), PO 50 x 11.00 received, sales order of 30 issued (WZ);
 *     the purchase history of the product holds both receipts;
 *  4. "Ceny zakupu i koszty": last price 11,0000, +10,00 %; "Zapasy martwe": available 120, last sale today;
 *  5. "Przelicz teraz" -> the run in "Historia przeliczeń" with the author's e-mail, the product is "Za mało historii";
 *     a second click -> FORECAST_RUN_TOO_SOON;
 *  6. the warehouse operator has no group "Analiza" and gets 403 on `GET /analytics/stock-health`.
 * Part B, Agro-Pol (stand seed), read and reversible actions (everything is put back in `afterAll`):
 *  7. A01: recalculation (a 409 is tolerated: the latest run of the stand is used) -> >= 7 rows, "Zamów teraz", "Martwy zapas";
 *  8. A02 FS-23-500: chart, method with seasonality, forecast error, seasonality, ROP formula;
 *  9. lead time 21 days -> a bigger ROP, the audit row "-> 21" with the e-mail, then cleared;
 * 10. "Ustaw punkt zamówienia" in SZC1 -> history `FORECAST`, then the previous value is restored with the same dialog;
 * 11. "Zamów" of an "Zamów teraz" product -> a draft purchase order with supplier and quantity = recommended, cancelled;
 * 12. A04 "Wydatki" and "Koszty i marża" render; no 5xx answer, no message in a *.DLT.
 * Stand statuses are not asserted beyond what the run guarantees (real marketplace E2E/k6 orders move RN-M-100).
 */
realBackendOnly();

const RUN = (process.env.E16_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const ADMIN_EMAIL = `admin-${RUN.toLowerCase()}@e2e16.example`;
const SUPERVISOR_EMAIL = `kierownik-${RUN.toLowerCase()}@e2e16.example`;
const OPERATOR_EMAIL = `magazynier-${RUN.toLowerCase()}@e2e16.example`;
const ADMIN_PASSWORD = 'Prognoza-E2E-16!x';
const SUPERVISOR_PASSWORD = 'Kierownik-E2E-16!x';
const OPERATOR_PASSWORD = 'Magazynier-E2E-16!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';
const WAREHOUSE = `F${RUN.slice(-4)}`;
const SKU = `E16-${RUN}`;
const PRODUCT = `Folia stretch E16 ${RUN}`;

const AGRO_ADMIN = 'admin@agropol.pl';
const AGRO_SUPERVISOR = 'supervisor@agropol.pl';
const FS23 = 'FS-23-500';
const FS23_ID = '30000000-0000-0000-0000-000000000001';
const SZC1_ID = '10000000-0000-0000-0000-000000000001';

const TODAY = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
const TODAY_PL = `${TODAY.slice(8, 10)}.${TODAY.slice(5, 7)}.${TODAY.slice(0, 4)}`;

const NIP_WEIGHTS = [6, 5, 7, 2, 3, 4, 5, 6, 7];

/** A checksum-valid NIP derived from the run id (a repeated run finds the same one); the mock registry fails for 13, 99, 77, 66, 68. */
function nipFor(seed: string): string {
  let hash = [...seed].reduce((h, c) => (h * 131 + c.charCodeAt(0)) % 900_000_000, 7);
  for (;;) {
    const base = String(100_000_000 + hash).slice(0, 9);
    const check = [...base].reduce((sum, d, i) => sum + Number(d) * (NIP_WEIGHTS[i] ?? 0), 0) % 11;
    const nip = `${base}${check}`;
    // TNrNIP of FA(3) (billing InvoiceParties): digits 2-3 are never 00
    if (check !== 10 && !/(13|99|77|66|68)$/.test(nip) && /^[1-9]((\d[1-9])|([1-9]\d))\d{7}$/.test(nip)) return nip;
    hash = (hash + 1) % 900_000_000;
  }
}
const SUPPLIER_NIP = nipFor(`supplier16-${RUN}`);
const CUSTOMER_NIP = nipFor(`customer16-${RUN}`);
const OWN_NIP = nipFor(`own16-${RUN}`);

function inviteToken(email: string): string {
  const out = execFileSync(
    'docker',
    ['exec', POSTGRES_CONTAINER, 'psql', '-U', 'postgres', '-d', 'nexlify', '-tAc', `select invite_token from users.users where email = '${email}'`],
    { encoding: 'utf8' }
  ).trim();
  expect(out, `invite token of ${email}`).not.toBe('');
  return out;
}

const sessions = new Map<string, { who: ApiSession; at: number }>();
/** Password login with a given password (the company of the run); opaque tokens live <= 300 s, so a login is cached for 2 minutes. */
async function login(request: APIRequestContext, email: string, password: string): Promise<ApiSession> {
  const hit = sessions.get(email);
  if (hit && Date.now() - hit.at < 120_000) return hit.who;
  const res = await request.post(`${API}/api/v1/auth/login`, { data: { email, password }, timeout: 60_000 });
  expect(res.status(), `login ${email}: ${await res.text()}`).toBe(200);
  const body = (await res.json()) as { access_token: string; user: { id: string; companyId?: string } };
  const who = { email, token: body.access_token, userId: body.user.id, companyId: body.user.companyId ?? '' };
  sessions.set(email, { who, at: Date.now() });
  return who;
}
const asAdmin = (r: APIRequestContext) => login(r, ADMIN_EMAIL, ADMIN_PASSWORD);
const asSupervisor = (r: APIRequestContext) => login(r, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
const asOperator = (r: APIRequestContext) => login(r, OPERATOR_EMAIL, OPERATOR_PASSWORD);

interface Page2<T> {
  content: T[];
}
interface Product {
  id: string;
  sku: string;
}
interface Counterparty {
  id: string;
  nip: string | null;
}
interface DocLine {
  id?: string;
  productId?: string;
  productName?: string;
  shortName?: string;
  gtin?: string;
  unit?: string;
  batchNo?: string;
  expiresAt?: string | null;
  quantity: number;
  price?: string;
  orderLineId?: string;
}
interface Doc {
  id: string;
  type: string;
  status: string;
  warehouseCode: string;
  date: string;
  supplierName?: string;
  supplierDocNo?: string;
  note?: string;
  lines: DocLine[];
}
interface PurchaseOrder {
  id: string;
  number: string | null;
  status: string;
  note?: string | null;
  counterpartyId?: string;
  lines: { productId: string; quantity: number; netPrice: string | null }[];
}
interface SalesOrder {
  id: string;
  status: string;
  lines: { id: string }[];
  documents: { id: string; type: string; status: string }[];
}
interface ForecastItem {
  productId: string;
  sku: string;
  name: string;
  status: string;
  suggestedQty: number | null;
  reorderPoint: number | null;
  warehouseId: string | null;
  supplier: { id: string; name: string } | null;
}
interface Replenishment {
  run: { id: string; status: string; requestedByEmail: string | null; finishedAt: string | null } | null;
  counts: Record<string, number>;
  items: ForecastItem[];
}
interface Detail {
  item: ForecastItem;
  calculation: { reorderPoint: number; orderUpTo: number } | null;
  levels: { warehouseId: string; code: string; reorderPoint: number; maxLevel: number | null; reorderQty: number | null }[];
  productSettings: { version: number; leadTimeDays: number | null; excluded: boolean; note: string | null };
  leadTime: { days: number | null };
  method?: string | null;
}
interface Audit {
  action: string;
  actorEmail: string | null;
  productId: string | null;
  details: Record<string, unknown>;
}
interface LevelChange {
  source: string;
  actorEmail: string | null;
  warehouseId: string;
  details?: unknown;
}

function postRequest(draft: Doc, batchNo?: string, quantity?: number): Record<string, unknown> {
  return {
    id: draft.id,
    type: draft.type,
    warehouseCode: draft.warehouseCode,
    date: draft.date,
    supplierName: draft.supplierName,
    supplierDocNo: draft.supplierDocNo,
    note: draft.note,
    costs: [],
    lines: draft.lines.map((l) => ({
      id: l.id,
      productId: l.productId,
      productName: l.productName,
      shortName: l.shortName,
      gtin: l.gtin,
      unit: l.unit,
      batchNo: l.batchNo || batchNo,
      expiresAt: l.expiresAt ?? undefined,
      quantity: quantity ?? l.quantity,
      price: l.price,
      orderLineId: l.orderLineId,
    })),
  };
}

async function world(request: APIRequestContext) {
  const admin = await asAdmin(request);
  const products = await apiOk<Page2<Product>>(request, admin, 'GET', `/api/v1/inventory/products?q=${encodeURIComponent(SKU)}&size=20`);
  const product = products.content.find((p) => p.sku === SKU);
  expect(product, `product ${SKU}`).toBeTruthy();
  const suppliers = await apiOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${SUPPLIER_NIP}&size=20`);
  const customers = await apiOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}&size=20`);
  const warehouses = await apiOk<{ id: string; code: string }[]>(request, admin, 'GET', '/api/v1/warehouses');
  const warehouse = warehouses.find((w) => w.code === WAREHOUSE);
  expect(warehouse, `warehouse ${WAREHOUSE}`).toBeTruthy();
  return {
    product: product!,
    supplier: suppliers.content.find((c) => c.nip === SUPPLIER_NIP)!,
    customer: customers.content.find((c) => c.nip === CUSTOMER_NIP)!,
    warehouse: warehouse!,
  };
}

/** A purchase order of the supplier is created (admin), sent (admin) and received on a PZ posted by the supervisor. */
async function purchaseAndReceive(request: APIRequestContext, quantity: number, netPrice: number, batchNo: string): Promise<PurchaseOrder> {
  const admin = await asAdmin(request);
  const { product, supplier, warehouse } = await world(request);
  const created = await apiOk<PurchaseOrder>(request, admin, 'POST', '/api/v1/inventory/purchase-orders', {
    counterpartyId: supplier.id,
    warehouseId: warehouse.id,
    supplierRef: `ZD-${RUN}-${batchNo}`,
    lines: [{ productId: product.id, quantity, netPrice }],
  });
  const sent = await apiOk<PurchaseOrder>(request, admin, 'POST', `/api/v1/inventory/purchase-orders/${created.id}/send`);
  expect(sent.status).toBe('SENT');
  const supervisor = await asSupervisor(request);
  const received = await apiOk<{ documentId: string }>(request, supervisor, 'POST', `/api/v1/inventory/purchase-orders/${created.id}/receive`);
  const draft = await apiOk<Doc>(request, supervisor, 'GET', `/api/v1/inventory/documents/${received.documentId}`);
  const posted = await apiOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', postRequest(draft, batchNo));
  expect(posted.status).toBe('POSTED');
  return sent;
}

async function replenishment(request: APIRequestContext, who: ApiSession) {
  return api<Replenishment & { code?: string }>(request, who, 'GET', '/api/v1/analytics/replenishment');
}

const agroItems = async (request: APIRequestContext) => apiOk<Replenishment>(request, await session(request, AGRO_ADMIN), 'GET', '/api/v1/analytics/replenishment');
const agroDetail = async (request: APIRequestContext, productId: string) =>
  apiOk<Detail>(request, await session(request, AGRO_ADMIN), 'GET', `/api/v1/analytics/replenishment/${productId}`);

async function stockLevelChanges(request: APIRequestContext, productId: string): Promise<LevelChange[]> {
  return apiOk<LevelChange[]>(request, await session(request, AGRO_ADMIN), 'GET', `/api/v1/inventory/products/${productId}/stock-level-changes?limit=50`);
}

async function openAgro(page: Page, path: string): Promise<void> {
  await ssoLogin(page, AGRO_ADMIN);
  await gotoSettled(page, path);
}

test.describe('E2E-16 analytics and forecast (WS-5)', () => {
  test.setTimeout(240_000);
  test.use({ actionTimeout: 15_000 });
  // one live array per page (track5xx fills it as responses arrive), flattened only at the final assertion
  const failures5xx: string[][] = [];
  let dltBefore: Record<string, number> = {};
  /** What Part B changed on the shared stand: `afterAll` puts every item back, also when a step failed. */
  const undo = {
    leadTimeProductId: null as string | null,
    rop: null as { warehouseId: string; min: number; max: number | null; reorderQty: number | null } | null,
    draftOrders: [] as string[],
  };

  test.afterAll(async ({ playwright }) => {
    const request = await playwright.request.newContext();
    try {
      const admin = await session(request, AGRO_ADMIN);
      for (const id of undo.draftOrders) await api(request, admin, 'POST', `/api/v1/inventory/purchase-orders/${id}/cancel`);
      if (undo.leadTimeProductId) {
        const detail = await api<Detail>(request, admin, 'GET', `/api/v1/analytics/replenishment/${undo.leadTimeProductId}`);
        if (detail.status === 200 && detail.body.productSettings.leadTimeDays !== null) {
          const s = detail.body.productSettings;
          const clear = () =>
            api(request, admin, 'PUT', `/api/v1/analytics/forecast/products/${undo.leadTimeProductId}/settings`, {
              leadTimeDays: null,
              excluded: s.excluded,
              note: s.note,
              version: s.version,
            });
          if ((await clear()).status === 409) {
            await new Promise((resolve) => setTimeout(resolve, 61_000)); // the one-minute limit of a product run
            await clear();
          }
        }
      }
      if (undo.rop) {
        const r = undo.rop;
        await api(request, admin, 'PUT', `/api/v1/inventory/warehouses/${r.warehouseId}/stock-levels/${FS23_ID}`, { min: r.min, max: r.max, reorderQty: r.reorderQty });
      }
    } finally {
      await request.dispose();
    }
  });

  test('1. registration on "Magazyn": no FORECAST -> lock on "Uzupełnianie i prognoza", 402, "Zapasy martwe" open', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    dltBefore = await dltTotals(request);
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(OWN_NIP);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`Prognoza WS5 ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Ewa Prognoza');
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

    const admin = await asAdmin(request);
    await apiOk(request, admin, 'POST', '/api/v1/warehouses', {
      code: WAREHOUSE,
      name: `Magazyn ${WAREHOUSE}`,
      address: 'ul. Półwiejska 1, 61-888 Poznań',
      docks: 1,
      pin: { lat: 52.4021, lng: 16.9214 },
    });
    await apiOk(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN', modules: [] });
    for (const [email, name, role, password] of [
      [SUPERVISOR_EMAIL, 'Karol Kierownik', 'WAREHOUSE_SUPERVISOR', SUPERVISOR_PASSWORD],
      [OPERATOR_EMAIL, 'Olga Magazynier', 'WAREHOUSE_OPERATOR', OPERATOR_PASSWORD],
    ] as const) {
      await apiOk(request, admin, 'POST', '/api/v1/companies/me/users/invitations', { email, name, roles: [role] });
      const accepted = await request.post(`${API}/api/v1/auth/invitations/${encodeURIComponent(inviteToken(email))}/password`, { data: { password } });
      expect(accepted.status(), await accepted.text()).toBeLessThan(300);
    }

    // the plan has no FORECAST: the API answers 402 FEATURE_NOT_IN_PLAN
    const locked = await replenishment(request, admin);
    expect(locked.status, locked.text).toBe(402);
    expect(locked.body.code).toBe('FEATURE_NOT_IN_PLAN');

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/analysis/replenishment');
    const lock = page.getByTestId('analysis-pro-lock');
    await expect(lock).toBeVisible(AFTER_RELOAD);
    await expect(lock).toContainText('Prognoza i dozamawianie są dostępne w planie Magazyn Pro');
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-01-lock.png`, fullPage: true });
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.screenshot({ path: `${SCREENS}/ws5-replenishment-lock-admin-1440.png`, fullPage: true });
    await page.setViewportSize({ width: 1280, height: 720 });
    await page.screenshot({ path: `${SCREENS}/ws5-replenishment-lock-admin-1280.png`, fullPage: true });
    await lock.getByRole('button', { name: 'Zobacz plan' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByText('Ta funkcja wymaga wyższego planu')).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws5-replenishment-lock-dialog-admin-1280.png` });
    await page.keyboard.press('Escape');

    // the free screens of the group "Analiza" work on this plan
    await gotoSettled(page, '/supplier/inventory/analysis/stock-health');
    await expect(page.getByRole('heading', { name: 'Zapasy martwe i wiek zapasu' }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Analiza', { exact: true }).first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws5-stock-health-lock-admin-1280.png`, fullPage: true });
    const free = await api(request, admin, 'GET', '/api/v1/analytics/stock-health');
    expect(free.status, free.text).toBe(200);
  });

  test('2. plan "Magazyn Pro" -> the plan projection makes replenishment answer 200', async ({ request }) => {
    const admin = await asAdmin(request);
    await apiOk(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN_PRO', modules: [] });
    const answer = await poll(async () => {
      const r = await replenishment(request, await asAdmin(request));
      return r.status === 200 ? r : null;
    }, 'GET /analytics/replenishment answers 200 after the plan change', 60_000);
    expect(answer.body.items, 'a new company has no products yet').toEqual([]);
    expect(answer.body.run, 'and no run').toBeNull();
  });

  test('3. supplier, customer, PO 100 x 10.00 and 50 x 11.00 received, sales order of 30 issued; two receipts in the price history', async ({ request }) => {
    const admin = await asAdmin(request);
    const product = await apiOk<Product>(request, admin, 'POST', '/api/v1/inventory/products', { sku: SKU, name: PRODUCT, salePriceNet: 20, vatRate: '23' });
    expect(product.id).toBeTruthy();
    await apiOk(request, admin, 'POST', '/api/v1/inventory/counterparties', {
      name: `Dostawca E16 ${RUN} sp. z o.o.`, nip: SUPPLIER_NIP, street: 'ul. Polna 7', postalCode: '64-000', city: 'Kościan', country: 'PL', isSupplier: true, paymentTermDays: 14,
    });
    await apiOk(request, admin, 'POST', '/api/v1/inventory/counterparties', {
      name: `Odbiorca E16 ${RUN} sp. z o.o.`, nip: CUSTOMER_NIP, street: 'ul. Długa 5', postalCode: '80-001', city: 'Gdańsk', country: 'PL', isCustomer: true, paymentTermDays: 14,
    });

    await purchaseAndReceive(request, 100, 10, 'B1');
    await purchaseAndReceive(request, 50, 11, 'B2');

    const { customer, warehouse } = await world(request);
    const draft = await apiOk<SalesOrder>(request, admin, 'POST', '/api/v1/inventory/sales-orders', {
      counterpartyId: customer.id,
      warehouseId: warehouse.id,
      customerRef: `ZK-${RUN}`,
      lines: [{ productId: product.id, quantity: 30 }],
    });
    await apiOk(request, admin, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
    const supervisor = await asSupervisor(request);
    await apiOk(request, supervisor, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/issue`);
    const fresh = await apiOk<SalesOrder>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders/${draft.id}`);
    const wzRef = fresh.documents.find((d) => d.type === 'WZ' && d.status === 'DRAFT');
    expect(wzRef, 'the order lists its WZ draft').toBeTruthy();
    const wz = await apiOk<Doc>(request, supervisor, 'GET', `/api/v1/inventory/documents/${wzRef!.id}`);
    const posted = await apiOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', postRequest(wz));
    expect(posted.status).toBe('POSTED');

    // the projections are asynchronous: wait on the API, never on a fixed sleep
    const history = await poll(async () => {
      const r = await api<{ receipts: { unitPrice: string }[] }>(request, await asAdmin(request), 'GET', `/api/v1/analytics/purchase-prices/${product.id}`);
      return r.status === 200 && r.body.receipts?.length === 2 ? r.body : null;
    }, 'purchase-prices of the product holds two receipts', 60_000);
    expect(history.receipts.map((x) => Number(x.unitPrice)).sort((a, b) => a - b)).toEqual([10, 11]);
  });

  test('4. "Ceny zakupu i koszty": last price 11,0000, +10,00 %; "Zapasy martwe": available 120, last sale today', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const { product } = await world(request);
    // the sale event reaches analytics asynchronously as well
    await poll(async () => {
      const r = await api<{ items: { productId: string; available: number; lastSaleAt: string | null }[] }>(request, await asAdmin(request), 'GET', '/api/v1/analytics/stock-health');
      const row = r.body.items?.find((i) => i.productId === product.id);
      return row && Number(row.available) === 120 && row.lastSaleAt ? row : null;
    }, 'stock-health shows available 120 and a last sale', 60_000);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/analysis/prices');
    await expect(page.getByRole('heading', { name: 'Ceny zakupu i koszty' }).first()).toBeVisible(AFTER_RELOAD);
    const row = page.getByRole('row').filter({ hasText: SKU });
    await expect(row).toBeVisible({ timeout: 30_000 });
    await expect(row).toContainText('11,0000');
    await expect(row).toContainText('+10,00 %');
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-02-prices.png`, fullPage: true });

    await gotoSettled(page, '/supplier/inventory/analysis/stock-health');
    const stock = page.getByRole('row').filter({ hasText: SKU });
    await expect(stock).toBeVisible(AFTER_RELOAD);
    await expect(stock).toContainText('120');
    await expect(stock).toContainText(TODAY_PL);
  });

  test('5. "Przelicz teraz": the run with the author, "Za mało historii"; a second click -> FORECAST_RUN_TOO_SOON', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/analysis/replenishment');
    await expect(page.getByRole('heading', { name: 'Uzupełnianie i prognoza' }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Prognoza nie była jeszcze liczona').first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole('button', { name: 'Przelicz teraz' }).first().click();
    const line = page.getByTestId('run-line');
    await expect(line).toContainText(ADMIN_EMAIL, { timeout: 60_000 });
    await expect(page.getByRole('row').filter({ hasText: SKU })).toContainText('Za mało historii', { timeout: 30_000 });

    await page.getByRole('button', { name: 'Historia przeliczeń' }).click();
    const panel = page.getByRole('dialog');
    await expect(panel.getByTestId('run-row').first()).toContainText(ADMIN_EMAIL);
    await expect(panel.getByTestId('run-row').first()).toContainText('Ręczne przeliczenie');
    await page.keyboard.press('Escape');

    await page.getByRole('button', { name: 'Przelicz teraz' }).first().click();
    await expect(page.getByTestId('run-error')).toContainText('Prognoza była przeliczona przed chwilą', { timeout: 30_000 });
    const again = await api<{ code?: string }>(request, await asAdmin(request), 'POST', '/api/v1/analytics/forecast/runs');
    expect(again.status, again.text).toBe(409);
    expect(again.body.code).toBe('FORECAST_RUN_TOO_SOON');
  });

  test('6. the warehouse operator: no group "Analiza", direct URL is the forbidden page, GET stock-health is 403', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const operator = await asOperator(request);
    const denied = await api(request, operator, 'GET', '/api/v1/analytics/stock-health');
    expect(denied.status, denied.text).toBe(403);
    await ssoLogin(page, OPERATOR_EMAIL, OPERATOR_PASSWORD);
    await expect(page.getByText('Analiza', { exact: true })).toHaveCount(0);
    await gotoSettled(page, '/supplier/inventory/analysis/stock-health');
    await expect(page.getByRole('heading', { name: 'Zapasy martwe i wiek zapasu' })).toHaveCount(0);
    await expect(page.getByText('Nie masz dostępu do tej strony')).toBeVisible(AFTER_RELOAD);
    await page.screenshot({ path: `${SCREENS}/ws5-stock-health-operator-1280.png`, fullPage: true });
  });

  test('7. Agro-Pol A01: recalculation (a 409 is tolerated) -> >= 7 rows, "Zamów teraz" and "Martwy zapas"', async ({ page, request }) => {
    test.setTimeout(14 * 60_000);
    failures5xx.push(track5xx(page));
    await openAgro(page, '/supplier/inventory/analysis/replenishment');
    await expect(page.getByRole('heading', { name: 'Uzupełnianie i prognoza' }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId('run-line')).toBeVisible({ timeout: 30_000 });
    await page.getByRole('button', { name: 'Przelicz teraz' }).first().click();
    const outcome = await Promise.race([
      page.getByText('Prognoza przeliczona', { exact: true }).waitFor({ timeout: 60_000 }).then(() => 'done' as const),
      page.getByTestId('run-error').waitFor({ timeout: 60_000 }).then(() => 'refused' as const),
    ]);
    if (outcome === 'refused') {
      // the 10-minute limit: the latest run must be a good one, else wait until the limit ends and click again
      const answer = await api<{ code?: string; extra?: { nextAllowedAt?: string }; nextAllowedAt?: string }>(request, await session(request, AGRO_ADMIN), 'POST', '/api/v1/analytics/forecast/runs');
      if (answer.status === 409) {
        const latest = await agroItems(request);
        if (latest.run?.status !== 'OK') {
          const next = answer.body.nextAllowedAt ?? answer.body.extra?.nextAllowedAt;
          expect(next, `nextAllowedAt in ${answer.text}`).toBeTruthy();
          await page.waitForTimeout(Math.max(0, new Date(next!).getTime() - Date.now()) + 2_000);
          await page.getByRole('button', { name: 'Przelicz teraz' }).first().click();
          await expect(page.getByText('Prognoza przeliczona', { exact: true })).toBeVisible({ timeout: 60_000 });
        }
      }
    }
    const data = await agroItems(request);
    expect(data.run?.status).toBe('OK');
    expect(data.items.length, 'rows of the stand').toBeGreaterThanOrEqual(7);
    await page.reload();
    await expect(page.getByRole('row').filter({ hasText: FS23 })).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Zamów teraz').first()).toBeVisible();
    await expect(page.getByText('Martwy zapas').first()).toBeVisible();
    expect(await page.getByRole('row').count(), 'rows in the table').toBeGreaterThanOrEqual(8);
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-03-replenishment.png`, fullPage: true });
  });

  test('8. A02 FS-23-500: chart with the forecast and backtest window, method, error, seasonality, ROP formula', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const detail = await agroDetail(request, FS23_ID);
    await openAgro(page, `/supplier/inventory/analysis/products/${FS23_ID}`);
    await expect(page.getByRole('heading', { name: /FS-23-500|Folia/ }).first()).toBeVisible(AFTER_RELOAD);
    const forecast = page.getByTestId('block-forecast');
    await expect(forecast).toBeVisible({ timeout: 30_000 });
    await expect(forecast.locator('[data-slot="chart"], .recharts-wrapper').first()).toBeVisible();
    await expect(forecast.getByText(/Okno sprawdzenia/).first()).toBeVisible();
    await expect(forecast.getByTestId('forecast-method')).toContainText(/sezonowo/i);
    await expect(forecast.getByTestId('forecast-error')).toContainText(/Błąd prognozy\s+\d/);
    await expect(page.getByTestId('block-seasonality').getByTestId('seasonality-label')).toContainText('Sezonowość: wyraźna');
    await expect(page.getByTestId('reorder-explanation')).toContainText(/Punkt zamówienia: \d+/);
    expect(detail.calculation?.reorderPoint, 'ROP of the stand run').toBeGreaterThan(0);
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-04-product.png`, fullPage: true });
  });

  test('9. lead time 21 days -> a bigger ROP, the audit row "-> 21" with the e-mail, then cleared', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const before = await agroDetail(request, FS23_ID);
    expect(before.productSettings.leadTimeDays, 'the stand has no lead-time override').toBeNull();
    const ropBefore = before.calculation!.reorderPoint;
    undo.leadTimeProductId = FS23_ID;

    await openAgro(page, `/supplier/inventory/analysis/products/${FS23_ID}`);
    const block = page.getByTestId('block-lead-time').or(page.getByTestId('block-leadTime'));
    await expect(page.getByRole('button', { name: 'Zmień czas dostawy' })).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: 'Zmień czas dostawy' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('textbox', { name: /Czas dostawy/ }).fill('21');
    await dialog.getByRole('button', { name: 'Zapisz czas dostawy' }).click();
    await expect(page.getByText('Czas dostawy zapisany, prognoza przeliczona')).toBeVisible({ timeout: 30_000 });
    expect(await block.count()).toBeLessThanOrEqual(1);

    const after = await poll(async () => {
      const d = await agroDetail(request, FS23_ID);
      return d.productSettings.leadTimeDays === 21 ? d : null;
    }, 'the lead-time override 21 is stored', 30_000);
    expect(after.calculation!.reorderPoint, 'ROP grows with the lead time').toBeGreaterThan(ropBefore);
    const audit = await apiOk<Audit[]>(request, await session(request, AGRO_ADMIN), 'GET', `/api/v1/analytics/forecast/audit?productId=${FS23_ID}&limit=50`);
    const row = audit.find((a) => a.action === 'PRODUCT_SETTINGS_UPDATED' && JSON.stringify(a.details).includes('21'));
    expect(row, `audit row of the override in ${JSON.stringify(audit).slice(0, 600)}`).toBeTruthy();
    expect(row!.actorEmail).toBe(AGRO_ADMIN);
    // decision 12: the audit stores the override, so clearing -> 21 reads "-> 21" (before is empty)
    expect(JSON.stringify(row!.details)).toMatch(/null[^0-9]{0,40}21|"after":\s*21|→\s*21/);
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-04b-lead-time.png`, fullPage: true });

    // back to the observed lead time (a PRODUCT run of one product is allowed once a minute)
    await page.waitForTimeout(61_000);
    await page.getByRole('button', { name: 'Zmień czas dostawy' }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Wyczyść: użyj historii dostaw' }).click();
    await expect(page.getByText('Wrócono do czasu z historii dostaw')).toBeVisible({ timeout: 30_000 });
    await poll(async () => ((await agroDetail(request, FS23_ID)).productSettings.leadTimeDays === null ? true : null), 'the override is cleared', 30_000);
    undo.leadTimeProductId = null;
  });

  test('10. "Ustaw punkt zamówienia" in SZC1 -> history `FORECAST`; the previous value is restored with the same dialog', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const detail = await agroDetail(request, FS23_ID);
    const level = detail.levels.find((l) => l.warehouseId === SZC1_ID);
    expect(level, 'FS-23-500 has a level in SZC1').toBeTruthy();
    const previous = level!.reorderPoint;
    const recommended = detail.calculation!.reorderPoint;
    expect(recommended, 'the recommendation differs from the stand value, so the change is visible').not.toBe(previous);
    undo.rop = { warehouseId: SZC1_ID, min: previous, max: level!.maxLevel, reorderQty: level!.reorderQty };
    const changesBefore = (await stockLevelChanges(request, FS23_ID)).filter((c) => c.source === 'FORECAST').length;

    await openAgro(page, `/supplier/inventory/analysis/products/${FS23_ID}`);
    const open = page.getByRole('button', { name: 'Ustaw punkt zamówienia' }).first();
    await expect(open).toBeVisible(AFTER_RELOAD);
    await open.click();
    let dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: 'Magazyn' }).click();
    await page.getByRole('option', { name: /SZC1/ }).click();
    await expect(dialog.getByTestId('current-here')).toContainText(String(previous));
    await expect(dialog.getByRole('textbox', { name: /^Punkt zamówienia/ })).toHaveValue(String(recommended));
    await dialog.getByRole('button', { name: 'Zapisz punkt zamówienia' }).click();
    await expect(page.getByText(/Punkt zamówienia zapisany w magazynie/)).toBeVisible({ timeout: 30_000 });

    const rows = await poll(async () => {
      const c = (await stockLevelChanges(request, FS23_ID)).filter((x) => x.source === 'FORECAST');
      return c.length === changesBefore + 1 ? c : null;
    }, 'the change is in the history with source FORECAST', 30_000);
    expect(rows[0]!.actorEmail).toBe(AGRO_ADMIN);
    const history = page.getByTestId('stock-level-history').first();
    if (await history.count()) await expect(history).toContainText('Z prognozy');
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-04c-rop-set.png`, fullPage: true });

    // the previous value back, through the same dialog
    await page.getByRole('button', { name: 'Ustaw punkt zamówienia' }).first().click();
    dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: 'Magazyn' }).click();
    await page.getByRole('option', { name: /SZC1/ }).click();
    await dialog.getByRole('textbox', { name: /^Punkt zamówienia/ }).fill(String(previous));
    await dialog.getByRole('button', { name: 'Zapisz punkt zamówienia' }).click();
    await expect(page.getByText(/Punkt zamówienia zapisany w magazynie/).first()).toBeVisible({ timeout: 30_000 });
    await poll(async () => {
      const c = (await stockLevelChanges(request, FS23_ID)).filter((x) => x.source === 'FORECAST');
      return c.length === changesBefore + 2 ? c : null;
    }, 'two new history rows FORECAST', 30_000);
    const restored = await agroDetail(request, FS23_ID);
    expect(restored.levels.find((l) => l.warehouseId === SZC1_ID)!.reorderPoint).toBe(previous);
    undo.rop = null;
  });

  test('11. "Zamów" of an "Zamów teraz" product -> a draft purchase order with the supplier and the recommended quantity, then cancelled', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const data = await agroItems(request);
    const target = data.items.find((i) => i.status === 'ORDER_NOW' && i.supplier && (i.suggestedQty ?? 0) > 0);
    expect(target, 'a product to order now with a supplier').toBeTruthy();
    const admin = await session(request, AGRO_ADMIN);
    const known = new Set((await apiOk<Page2<{ id: string }>>(request, admin, 'GET', '/api/v1/inventory/purchase-orders?size=100')).content.map((o) => o.id));

    await openAgro(page, '/supplier/inventory/analysis/replenishment');
    const row = page.getByRole('row').filter({ hasText: target!.sku });
    await expect(row).toBeVisible(AFTER_RELOAD);
    await row.getByRole('button', { name: 'Zamów', exact: true }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByText(target!.supplier!.name).first()).toBeVisible();
    await expect(dialog.getByText(String(target!.suggestedQty)).first()).toBeVisible();
    const pick = dialog.getByRole('combobox', { name: 'Magazyn dostawy' });
    if (await pick.isVisible().catch(() => false)) {
      await pick.click();
      await page.getByRole('option').first().click();
    }
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-05a-draft-dialog.png` });
    await dialog.getByRole('button', { name: /^Utwórz 1 szkic/ }).click();
    await expect(page).toHaveURL(/\/supplier\/inventory\/trade\/purchase-orders\/[0-9a-f-]{36}$/, { timeout: 30_000 });
    const id = /purchase-orders\/([0-9a-f-]{36})$/.exec(page.url())![1]!;
    undo.draftOrders.push(id);
    await expect(page.getByText(/Utworzone z rekomendacji prognozy/).first()).toBeVisible(AFTER_RELOAD);
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-05-draft-po.png`, fullPage: true });

    const order = await apiOk<PurchaseOrder>(request, admin, 'GET', `/api/v1/inventory/purchase-orders/${id}`);
    expect(known.has(order.id), 'a new order').toBe(false);
    expect(order.status).toBe('DRAFT');
    expect(order.counterpartyId).toBe(target!.supplier!.id);
    expect(order.lines).toHaveLength(1);
    expect(order.lines[0]!.productId).toBe(target!.productId);
    expect(order.lines[0]!.quantity, 'the quantity is the recommended one').toBe(target!.suggestedQty);
    const cancelled = await apiOk<PurchaseOrder>(request, admin, 'POST', `/api/v1/inventory/purchase-orders/${id}/cancel`);
    expect(cancelled.status).toBe('CANCELLED');
    undo.draftOrders = undo.draftOrders.filter((x) => x !== id);
  });

  test('12. A04 "Wydatki" and "Koszty i marża" render; no 5xx answer, nothing in a *.DLT', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    await openAgro(page, '/supplier/inventory/analysis/prices');
    await expect(page.getByRole('heading', { name: 'Ceny zakupu i koszty' }).first()).toBeVisible(AFTER_RELOAD);
    await page.getByRole('tab', { name: 'Wydatki' }).click();
    await expect(page.getByTestId('spend-table')).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-06-spend.png`, fullPage: true });
    await page.getByRole('tab', { name: 'Koszty i marża' }).click();
    await expect(page.getByRole('row').filter({ hasText: FS23 }).first()).toBeVisible({ timeout: 30_000 });
    await expect(page.getByText('Marża %').first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws5-e2e16-07-costs.png`, fullPage: true });

    const failures = failures5xx.flat();
    expect(failures, `5xx answers seen by the pages: ${failures.join(', ')}`).toEqual([]);
    expect(dltGrowth(dltBefore, await dltTotals(request)), 'messages parked in a *.DLT during the run').toEqual({});
  });
});
