import { execFileSync } from 'node:child_process';

import { expect, test, type APIRequestContext } from '@playwright/test';

import { API, AFTER_RELOAD, dltGrowth, dltTotals, gotoSettled, realBackendOnly, ssoLogin, track5xx } from './real-backend-helpers';

/**
 * E2E-13 "direct sales and purchases" (WS-2), against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e13-direct-sales.spec.ts
 *
 *  1. registration "Magazyn" (admin), warehouse, plan MAGAZYN, a warehouse supervisor and a warehouse operator are invited
 *     (a COMPANY_ADMIN may post no stock document and may not issue / receive);
 *  2. product with a base sale price 10.0000, a price list with the tier "from 10 pieces: 9.0000"; the customer is
 *     created in the UI through the NIP lookup button (MOCK registry), with a 5 % discount and that price list;
 *     a supplier by API;
 *  3. price resolution: 12 pieces = 9.0000 less 5 % = 8.5500 (PRICE_LIST), 5 pieces = 10.0000 less 5 % = 9.5000 (BASE);
 *  4. sales order for 12 pieces: confirmed as ZS/yyyy/MM/0001, "issue" with nothing on hand is a 409;
 *  5. the supervisor posts a plain PZ of 20 (batch B1, no order, so no "last purchase price" yet);
 *  6. sales order screen: 8,55 zł with the price-list badge, "Wydaj" opens the WZ draft (batch B1, 12), posted by API →
 *     order ISSUED, stock 8, nothing is ever reserved;
 *  7. product card: the movements name the counterparty and the order number;
 *  8. purchase order for 10: a draft without a price is refused on send, then priced 6.0000 → ZZ/yyyy/MM/0001, the PDF
 *     starts with %PDF, "Przyjmij" opens the PZ draft, batch B2, posted → RECEIVED, and a
 *     new order line without a price now takes 6.0000 (the last purchase price of an order-linked PZ);
 *  9. reports: sales row 12 pieces / 102.60 net / cost 12 x the PZ unit cost, purchases row = the booked PZ value (API + UI);
 * 10. a pure operator sees the order without a single price key (recursive key walk of the JSON and the screen);
 * 11. no message landed in a *.DLT, no 5xx answer, `batches.reserved` stayed 0.
 * The company is new and owns its data: nothing of any seeded company is touched.
 */
realBackendOnly();

/** E13_RUN re-uses the company of an earlier run (to repeat the later steps with `-g`). */
const RUN = (process.env.E13_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const ADMIN_EMAIL = `admin-${RUN.toLowerCase()}@e2e13.example`;
const SUPERVISOR_EMAIL = `kierownik-${RUN.toLowerCase()}@e2e13.example`;
const OPERATOR_EMAIL = `magazynier-${RUN.toLowerCase()}@e2e13.example`;
const ADMIN_PASSWORD = 'Handel-E2E-13!x';
const SUPERVISOR_PASSWORD = 'Kierownik-E2E-13!x';
const OPERATOR_PASSWORD = 'Magazynier-E2E-13!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';
const WAREHOUSE = `H${RUN.slice(-4)}`;
const SKU = `E13-${RUN}`;
const PRODUCT = `Segregator A4 E13 ${RUN}`;
const PRICE_LIST = `Hurt E13 ${RUN}`;
const CUSTOMER_REF = `ZK-${RUN}`;
const SUPPLIER = `Dostawca E13 ${RUN} sp. z o.o.`;

/** Keys that exist only for a role that may see trade prices (the operator's JSON has none of them, anywhere). */
const PRICE_KEYS: ReadonlySet<string> = new Set([
  'salePriceNet', 'netPrice', 'lineNet', 'lineVat', 'lineGross', 'totalNet', 'totalVat', 'totalGross', 'discountPct',
  'priceSource', 'unitNetPrice', 'revenueNet', 'amountNet', 'avgNetPrice', 'lastNetPrice', 'turnoverNet12m', 'unitCost',
  'marginPct', 'marginNet', 'belowCost',
]);

/** Today in Europe/Warsaw, the zone of numbering and of the reports: `yyyy-MM-dd`. */
const TODAY = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
const YEAR = TODAY.slice(0, 4);
const MONTH = TODAY.slice(5, 7);
const SALES_NUMBER = `ZS/${YEAR}/${MONTH}/0001`;
const PURCHASE_NUMBER = `ZZ/${YEAR}/${MONTH}/0001`;

const NIP_WEIGHTS = [6, 5, 7, 2, 3, 4, 5, 6, 7];

/**
 * A checksum-valid NIP derived from the run id (so a repeated run of later steps finds the same one): 9 digits from a
 * hash of `seed`, the check digit by the weights 6 5 7 2 3 4 5 6 7 mod 11. The mock registry (MockRegistryTransport)
 * simulates faults for NIPs ending 13, 99, 77, 66, 68; a check digit of 10 is not a NIP.
 */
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
const CUSTOMER_NIP = nipFor(`customer-${RUN}`);
const SUPPLIER_NIP = nipFor(`supplier-${RUN}`);
/** The company's own NIP (registration): random, it has nothing to do with the counterparties. */
const OWN_NIP = nipFor(`own-${RUN}`);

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
const tokens = new Map<string, { who: Token; at: number }>();
/** Password login (profile `local`); opaque tokens live <= 300 s, so a login is cached for 2 minutes only. */
async function login(request: APIRequestContext, email: string, password: string): Promise<Token> {
  const hit = tokens.get(email);
  if (hit && Date.now() - hit.at < 120_000) return hit.who;
  const res = await request.post(`${API}/api/v1/auth/login`, { data: { email, password }, timeout: 60_000 });
  expect(res.status(), `login ${email}: ${await res.text()}`).toBe(200);
  const who = { token: ((await res.json()) as { access_token: string }).access_token };
  tokens.set(email, { who, at: Date.now() });
  return who;
}
const asAdmin = (r: APIRequestContext) => login(r, ADMIN_EMAIL, ADMIN_PASSWORD);
const asSupervisor = (r: APIRequestContext) => login(r, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
const asOperator = (r: APIRequestContext) => login(r, OPERATOR_EMAIL, OPERATOR_PASSWORD);

async function call<T = any>(request: APIRequestContext, who: Token, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown): Promise<{ status: number; body: T; text: string }> {
  const res = await request.fetch(`${API}${path}`, { method, headers: { Authorization: `Bearer ${who.token}` }, data });
  const text = await res.text();
  let body: unknown = text;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    // not JSON (PDF)
  }
  return { status: res.status(), body: body as T, text };
}
async function callOk<T = any>(request: APIRequestContext, who: Token, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown): Promise<T> {
  const r = await call<T>(request, who, method, path, data);
  expect(r.status, `${method} ${path} → ${r.status} ${r.text.slice(0, 500)}`).toBeLessThan(300);
  return r.body;
}

/** Walks any JSON and returns the paths of the forbidden keys found (the "no price anywhere" assertion). */
function forbiddenKeys(node: unknown, forbidden: ReadonlySet<string>, path = '$'): string[] {
  if (Array.isArray(node)) return node.flatMap((item, i) => forbiddenKeys(item, forbidden, `${path}[${i}]`));
  if (node && typeof node === 'object') {
    return Object.entries(node as Record<string, unknown>).flatMap(([key, value]) => [
      ...(forbidden.has(key) ? [`${path}.${key}`] : []),
      ...forbiddenKeys(value, forbidden, `${path}.${key}`),
    ]);
  }
  return [];
}

interface Product {
  id: string;
  sku: string;
  name: string;
  salePriceNet: number | null;
}
interface Counterparty {
  id: string;
  name: string;
  nip: string | null;
  regon: string | null;
  discountPct: number | null;
  priceListId: string | null;
  isCustomer: boolean;
  isSupplier: boolean;
  platformCompanyName: string | null;
}
interface PriceListView {
  id: string;
  name: string;
  items: { productId: string; minQty: number; netPrice: number }[];
}
interface DocRef {
  id: string;
  number: string | null;
  type: string;
  status: string;
}
interface SalesLine {
  id: string;
  quantity: number;
  issuedBase: number;
  netPrice?: number;
  discountPct?: number;
  priceSource?: string;
  lineNet?: number;
}
interface SalesOrder {
  id: string;
  number: string | null;
  status: string;
  totalNet?: number;
  totalVat?: number;
  totalGross?: number;
  lines: SalesLine[];
  documents: DocRef[];
}
interface PurchaseLine {
  id: string;
  quantity: number;
  receivedBase: number;
  netPrice: number | null;
  lineNet: number | null;
}
interface PurchaseOrder {
  id: string;
  number: string | null;
  status: string;
  totalNet: number | null;
  lines: PurchaseLine[];
  documents: DocRef[];
}
interface Resolved {
  productId: string;
  quantity: number;
  unitNetPrice: number | null;
  priceSource: string;
  discountPct?: number;
}
interface StockRow {
  productName: string;
  warehouseCode: string;
  onHand: number;
  reserved: number;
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
  unitCost?: string;
  value?: string;
  orderLineId?: string;
}
interface Doc {
  id: string;
  number: string | null;
  type: string;
  status: string;
  warehouseCode: string;
  date: string;
  supplierName?: string;
  supplierDocNo?: string;
  note?: string;
  value?: string;
  counterparty?: string;
  counterpartyId?: string;
  salesOrderId?: string;
  purchaseOrderId?: string;
  tradeOrderNo?: string;
  lines: DocLine[];
}
interface MovementRow {
  kind: string;
  documentNumber: string;
  documentType: string;
  quantity: number;
  counterpartyId?: string | null;
  counterpartyName?: string | null;
  tradeOrderNumber?: string | null;
}
interface Page2<T> {
  content: T[];
}

/** What a repeated run (E13_RUN) has to rediscover: the entities of the company, found by their run-bound names. */
async function world(request: APIRequestContext) {
  const admin = await asAdmin(request);
  const warehouses = await callOk<{ id: string; code: string }[]>(request, admin, 'GET', '/api/v1/warehouses');
  const warehouse = warehouses.find((w) => w.code === WAREHOUSE);
  expect(warehouse, `warehouse ${WAREHOUSE}`).toBeTruthy();
  const products = await callOk<Page2<Product>>(request, admin, 'GET', `/api/v1/inventory/products?q=${encodeURIComponent(SKU)}&size=20`);
  const product = products.content.find((p) => p.sku === SKU);
  expect(product, `product ${SKU}`).toBeTruthy();
  const customers = await callOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}&size=20`);
  const customer = customers.content.find((c) => c.nip === CUSTOMER_NIP);
  const suppliers = await callOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${SUPPLIER_NIP}&size=20`);
  const supplier = suppliers.content.find((c) => c.nip === SUPPLIER_NIP);
  return { warehouse: warehouse!, product: product!, customer, supplier };
}

async function salesOrderOf(request: APIRequestContext, customerId: string): Promise<SalesOrder> {
  const supervisor = await asSupervisor(request);
  const list = await callOk<Page2<{ id: string }>>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders?counterpartyId=${customerId}&size=20`);
  expect(list.content, 'the run has exactly one sales order').toHaveLength(1);
  return callOk<SalesOrder>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders/${list.content[0]!.id}`);
}

/** The SENT purchase order of the run (the one that has a number). */
async function purchaseOrderOf(request: APIRequestContext, supplierId: string): Promise<PurchaseOrder> {
  const supervisor = await asSupervisor(request);
  const list = await callOk<Page2<{ id: string; number: string | null }>>(request, supervisor, 'GET', `/api/v1/inventory/purchase-orders?counterpartyId=${supplierId}&size=50`);
  const sent = list.content.find((o) => o.number === PURCHASE_NUMBER);
  expect(sent, `purchase order ${PURCHASE_NUMBER}`).toBeTruthy();
  return callOk<PurchaseOrder>(request, supervisor, 'GET', `/api/v1/inventory/purchase-orders/${sent!.id}`);
}

/** `batches.reserved` of the run's warehouse, summed over all products: this stream never reserves stock. */
async function reservedTotal(request: APIRequestContext): Promise<number> {
  const supervisor = await asSupervisor(request);
  const rows = await callOk<StockRow[]>(request, supervisor, 'GET', '/api/v1/inventory/stock-levels');
  return rows.filter((r) => r.warehouseCode === WAREHOUSE).reduce((sum, r) => sum + r.reserved, 0);
}
async function onHand(request: APIRequestContext): Promise<number> {
  const supervisor = await asSupervisor(request);
  const rows = await callOk<StockRow[]>(request, supervisor, 'GET', '/api/v1/inventory/stock-levels');
  return rows.filter((r) => r.warehouseCode === WAREHOUSE && r.productName === PRODUCT).reduce((sum, r) => sum + r.onHand, 0);
}

/** A stored draft as the posting request ("Zatwierdź") sends it; the supervisor types the batch number when it is empty. */
function postRequest(draft: Doc, batchNo?: string): Record<string, unknown> {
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
      quantity: l.quantity,
      price: l.price,
      orderLineId: l.orderLineId,
    })),
  };
}

test.describe('E2E-13 direct sales and purchases (WS-2)', () => {
  test.setTimeout(240_000);
  test.use({ actionTimeout: 15_000 });
  let failures5xx: string[] = [];
  let dltBefore: Record<string, number> = {};

  test('registration "Magazyn", warehouse, plan, supervisor and operator', async ({ page, request }) => {
    failures5xx = track5xx(page);
    dltBefore = await dltTotals(request);
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(OWN_NIP);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`Handel WS2 ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Ewa Handlowa');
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

    // the admin creates the warehouse (plan START: one warehouse), then moves to MAGAZYN (3 users) and invites
    const admin = await asAdmin(request);
    await callOk(request, admin, 'POST', '/api/v1/warehouses', {
      code: WAREHOUSE,
      name: `Magazyn ${WAREHOUSE}`,
      address: 'ul. Półwiejska 1, 61-888 Poznań',
      docks: 1,
      pin: { lat: 52.4021, lng: 16.9214 },
    });
    await callOk(request, admin, 'PUT', '/api/v1/companies/me/subscription', { plan: 'MAGAZYN', modules: [] });
    for (const [email, name, role, password] of [
      [SUPERVISOR_EMAIL, 'Karol Kierownik', 'WAREHOUSE_SUPERVISOR', SUPERVISOR_PASSWORD],
      [OPERATOR_EMAIL, 'Olga Magazynier', 'WAREHOUSE_OPERATOR', OPERATOR_PASSWORD],
    ] as const) {
      await callOk(request, admin, 'POST', '/api/v1/companies/me/users/invitations', { email, name, roles: [role] });
      const accepted = await request.post(`${API}/api/v1/auth/invitations/${encodeURIComponent(inviteToken(email))}/password`, { data: { password } });
      expect(accepted.status(), await accepted.text()).toBeLessThan(300);
    }
  });

  test('product 10.0000, price list tier 10 → 9.0000, supplier; the customer through the NIP lookup in the UI', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const admin = await asAdmin(request);

    const product = await callOk<Product>(request, admin, 'POST', '/api/v1/inventory/products', { sku: SKU, name: PRODUCT, salePriceNet: 10 });
    expect(Number(product.salePriceNet)).toBe(10);
    const list = await callOk<PriceListView>(request, admin, 'POST', '/api/v1/inventory/trade-price-lists', {
      name: PRICE_LIST,
      items: [{ productId: product.id, minQty: 10, netPrice: 9 }],
    });
    expect(list.items.map((i) => [i.minQty, Number(i.netPrice)])).toEqual([[10, 9]]);
    const supplier = await callOk<Counterparty>(request, admin, 'POST', '/api/v1/inventory/counterparties', {
      name: SUPPLIER,
      nip: SUPPLIER_NIP,
      isCustomer: false,
      isSupplier: true,
      paymentTermDays: 21,
      city: 'Gdańsk',
    });
    expect(supplier.isSupplier).toBe(true);

    // the registry answers for the customer NIP before it is in the directory (MOCK registry: always 200)
    const lookup = await callOk<{ result: string; mode: string; name: string; alreadyInDirectory: boolean }>(request, admin, 'GET', `/api/v1/inventory/counterparties/lookup?nip=${CUSTOMER_NIP}`);
    expect(lookup.result, JSON.stringify(lookup)).toBe('FOUND');
    expect(lookup.mode).toBe('MOCK');
    expect(lookup.alreadyInDirectory).toBe(false);

    // UI: the admin fills the form with the lookup button, adds 5 % and the price list, saves
    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/trade/counterparties/new');
    await expect(page.getByRole('heading', { name: 'Nowy kontrahent' }).first()).toBeVisible(AFTER_RELOAD);
    const name = page.getByLabel(/^Nazwa(?! skrócona)/).first();
    await expect(name).toHaveValue('');
    await page.getByLabel(/^NIP/).first().fill(CUSTOMER_NIP);
    await page.getByRole('button', { name: 'Pobierz z rejestru' }).click();
    await expect(page.getByText('Uzupełniono nazwę, adres, REGON i KRS.')).toBeVisible({ timeout: 30_000 });
    await expect(page.getByTestId('registry-mock')).toBeVisible();
    await expect(name).toHaveValue(/\S/);
    await expect(page.getByLabel('REGON')).toHaveValue(/^\d+$/);
    await expect(page.getByLabel('Miejscowość')).toHaveValue(/\S/);
    await page.getByLabel(/^Rabat stały/).fill('5');
    await page.getByRole('combobox', { name: 'Cennik', exact: true }).click();
    await page.getByRole('option', { name: PRICE_LIST }).click();
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-01-counterparty-lookup.png`, fullPage: true });
    await page.getByRole('button', { name: 'Zapisz kontrahenta' }).first().click();
    await expect(page.getByText(/Zapisano kontrahenta/).first()).toBeVisible({ timeout: 30_000 });
    await expect(page).toHaveURL(/\/supplier\/inventory\/trade\/counterparties\/(?!new)[^/]+$/, { timeout: 30_000 });

    const found = await callOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}`);
    const customer = found.content.find((c) => c.nip === CUSTOMER_NIP);
    expect(customer, 'the customer saved from the form').toBeTruthy();
    expect(Number(customer!.discountPct)).toBe(5);
    expect(customer!.priceListId).toBe(list.id);
    expect(customer!.isCustomer).toBe(true);
    expect(customer!.regon, 'REGON from the registry').toBeTruthy();
    const again = await callOk<{ alreadyInDirectory: boolean; existingCounterpartyId: string }>(request, admin, 'GET', `/api/v1/inventory/counterparties/lookup?nip=${CUSTOMER_NIP}`);
    expect(again.alreadyInDirectory).toBe(true);
    expect(again.existingCounterpartyId).toBe(customer!.id);
  });

  test('price resolution: 12 pieces → 8.5500 PRICE_LIST (9.0000 less 5 %), 5 pieces → 9.5000 BASE', async ({ request }) => {
    const admin = await asAdmin(request);
    const { product, customer } = await world(request);
    const resolved = await callOk<Resolved[]>(request, admin, 'POST', '/api/v1/inventory/trade-prices/resolve', {
      counterpartyId: customer!.id,
      lines: [
        { productId: product.id, quantity: 12 },
        { productId: product.id, quantity: 10 },
        { productId: product.id, quantity: 5 },
      ],
    });
    expect(resolved.map((r) => [Number(r.unitNetPrice), r.priceSource])).toEqual([
      [8.55, 'PRICE_LIST'],
      [8.55, 'PRICE_LIST'],
      [9.5, 'BASE'],
    ]);
  });

  test('sales order for 12: draft 8.5500 / 102.60, confirm → ZS/…/0001, nothing on hand → issue refused (409)', async ({ request }) => {
    const admin = await asAdmin(request);
    const { product, customer, warehouse } = await world(request);
    const draft = await callOk<SalesOrder>(request, admin, 'POST', '/api/v1/inventory/sales-orders', {
      counterpartyId: customer!.id,
      warehouseId: warehouse.id,
      customerRef: CUSTOMER_REF,
      lines: [{ productId: product.id, quantity: 12 }],
    });
    expect(draft.status).toBe('DRAFT');
    expect(draft.number ?? null, 'a draft has no number yet').toBeNull();
    const line = draft.lines[0]!;
    // the 5 % are INSIDE the resolved price: the line stores 8.5500 and a discount of 0
    expect(Number(line.netPrice)).toBeCloseTo(8.55, 4);
    expect(line.priceSource).toBe('PRICE_LIST');
    expect(Number(line.discountPct ?? 0)).toBe(0);
    expect(Number(line.lineNet)).toBeCloseTo(102.6, 2);

    const confirmed = await callOk<SalesOrder>(request, admin, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
    expect(confirmed.status).toBe('CONFIRMED');
    expect(confirmed.number).toBe(SALES_NUMBER);
    expect(Number(confirmed.totalNet)).toBeCloseTo(102.6, 2);
    expect(Number(confirmed.totalGross)).toBeCloseTo(Number(confirmed.totalNet) + Number(confirmed.totalVat), 2);
    expect(await reservedTotal(request), 'a confirmed order reserves nothing').toBe(0);

    // the owner of a warehouse-only firm is registered as COMPANY_ADMIN + WAREHOUSE_SUPERVISOR, so "issue" is allowed
    // for them; with nothing on hand yet it is refused for the stock, and the order stays confirmed
    const refused = await call(request, admin, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/issue`);
    expect(refused.status, refused.text).toBe(409);
    expect(refused.text).toContain('SALES_ORDER_NOTHING_TO_ISSUE');
  });

  test('supervisor: plain PZ of 20 (batch B1, no order) → stock 20, no reservation', async ({ request }) => {
    const supervisor = await asSupervisor(request);
    const { product } = await world(request);
    const posted = await callOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', {
      type: 'PZ',
      warehouseCode: WAREHOUSE,
      supplierName: 'Hurtownia papiernicza (bez zamówienia)',
      supplierDocNo: `FV-${RUN}`,
      date: TODAY,
      costs: [],
      lines: [{ productId: product.id, productName: PRODUCT, batchNo: 'B1', quantity: 20, price: '6.0000' }],
    });
    expect(posted.status).toBe('POSTED');
    expect(posted.number).toMatch(/^PZ\//);
    expect(posted.purchaseOrderId ?? null, 'a plain PZ belongs to no order').toBeNull();
    expect(Number(posted.lines[0]!.unitCost), 'PZ unit cost').toBeCloseTo(6, 4);
    expect(await onHand(request)).toBe(20);
    expect(await reservedTotal(request)).toBe(0);
  });

  test('UI: sales order 8,55 zł with the price-list badge, "Wydaj" opens the WZ draft; post → ISSUED, stock 8', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const { customer } = await world(request);
    const order = await salesOrderOf(request, customer!.id);
    expect(order.status).toBe('CONFIRMED');

    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${order.id}`);
    await expect(page.getByRole('heading', { name: SALES_NUMBER }).first()).toBeVisible(AFTER_RELOAD);
    // assertions on text only: the lines table is laid out differently on narrow screens
    const content = page.getByRole('main').last();
    await expect(content.getByText(/8,55\s*zł/).first()).toBeVisible();
    await expect(content.getByText('Cennik', { exact: true }).first()).toBeVisible();
    await expect(content.getByText(/zawiera rabat klienta 5\s*%/)).toBeVisible();
    await expect(content.getByText(/102,60\s*zł/).first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-02-sales-order.png`, fullPage: true });

    await page.getByRole('button', { name: 'Wydaj' }).click();
    await expect(page).toHaveURL(/\/supplier\/inventory\/documents\/new\?type=WZ&draft=/, { timeout: 30_000 });
    await expect(page.getByText(/Wydanie zewnętrzne/).first()).toBeVisible(AFTER_RELOAD);
    // the form is loaded: the line names its product and the order number links back
    await expect(page.getByRole('main').last().getByText(PRODUCT).first()).toBeVisible({ timeout: 30_000 });
    await expect(page.getByRole('main').last().getByText(SALES_NUMBER).first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-03-wz-draft.png`, fullPage: true });
    expect(await reservedTotal(request), 'a WZ draft reserves nothing').toBe(0);

    // the draft: one line for batch B1, 12 pieces, tied to the order line
    const withDraft = await salesOrderOf(request, customer!.id);
    const ref = withDraft.documents.find((d) => d.type === 'WZ' && d.status === 'DRAFT');
    expect(ref, 'the order lists its WZ draft').toBeTruthy();
    const supervisor = await asSupervisor(request);
    const draft = await callOk<Doc>(request, supervisor, 'GET', `/api/v1/inventory/documents/${ref!.id}`);
    expect(draft.status).toBe('DRAFT');
    expect(draft.lines).toHaveLength(1);
    expect([draft.lines[0]!.batchNo, draft.lines[0]!.quantity]).toEqual(['B1', 12]);
    expect(draft.lines[0]!.orderLineId).toBe(order.lines[0]!.id);
    expect(draft.lines[0]!.productName, 'the draft names the product').toBe(PRODUCT);
    expect(draft.tradeOrderNo).toBe(SALES_NUMBER);
    expect(draft.salesOrderId).toBe(order.id);

    // a second "issue" while the draft is open is refused, not an error of the server
    const twice = await call(request, supervisor, 'POST', `/api/v1/inventory/sales-orders/${order.id}/issue`);
    expect(twice.status, twice.text).toBeGreaterThanOrEqual(400);
    expect(twice.status, twice.text).toBeLessThan(500);

    const posted = await callOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', postRequest(draft));
    expect(posted.status).toBe('POSTED');
    expect(posted.number).toMatch(/^WZ\//);
    const done = await salesOrderOf(request, customer!.id);
    expect(done.status).toBe('ISSUED');
    expect(done.lines[0]!.issuedBase).toBe(12);
    expect(await onHand(request)).toBe(8);
    expect(await reservedTotal(request)).toBe(0);
    // nothing is left to issue
    const nothing = await call(request, supervisor, 'POST', `/api/v1/inventory/sales-orders/${order.id}/issue`);
    expect(nothing.status, nothing.text).toBeGreaterThanOrEqual(400);
    expect(nothing.status, nothing.text).toBeLessThan(500);
  });

  test('UI + API: the product movements name the counterparty and the order number', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const { product, customer } = await world(request);
    const supervisor = await asSupervisor(request);
    const moves = await callOk<Page2<MovementRow>>(request, supervisor, 'GET', `/api/v1/inventory/products/${product.id}/movements?size=50`);
    const issue = moves.content.find((m) => m.documentType === 'WZ');
    expect(issue, 'the WZ movement').toBeTruthy();
    expect(Math.abs(issue!.quantity)).toBe(12);
    expect(issue!.counterpartyName).toBe(customer!.name);
    expect(issue!.counterpartyId).toBe(customer!.id);
    expect(issue!.tradeOrderNumber).toBe(SALES_NUMBER);
    const receipt = moves.content.find((m) => m.documentType === 'PZ');
    expect(receipt?.counterpartyName ?? null, 'a plain PZ has no counterparty').toBeNull();
    const filtered = await callOk<Page2<MovementRow>>(request, supervisor, 'GET', `/api/v1/inventory/products/${product.id}/movements?counterpartyId=${customer!.id}`);
    expect(filtered.content.map((m) => m.documentType)).toEqual(['WZ']);

    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/products/${product.id}`);
    await expect(page.getByRole('heading', { name: PRODUCT }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Ruchy towaru').first()).toBeVisible();
    const content = page.getByRole('main').last();
    await expect(content.getByText(customer!.name).first()).toBeVisible();
    await expect(content.getByText(SALES_NUMBER).first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-04-product-movements.png`, fullPage: true });
  });

  test('purchase order for 10: no price → refused on send, priced 6.0000 → ZZ/…/0001, PDF', async ({ request }) => {
    const admin = await asAdmin(request);
    const { product, supplier, warehouse } = await world(request);
    // the only PZ so far is a plain one: there is no last purchase price to default to
    const created = await callOk<PurchaseOrder>(request, admin, 'POST', '/api/v1/inventory/purchase-orders', {
      counterpartyId: supplier!.id,
      warehouseId: warehouse.id,
      supplierRef: `ZD-${RUN}`,
      lines: [{ productId: product.id, quantity: 10 }],
    });
    expect(created.status).toBe('DRAFT');
    expect(created.lines[0]!.netPrice ?? null, 'no last purchase price yet').toBeNull();
    const early = await call(request, admin, 'POST', `/api/v1/inventory/purchase-orders/${created.id}/send`);
    expect(early.status, early.text).toBeGreaterThanOrEqual(400);
    expect(early.status, early.text).toBeLessThan(500);
    expect(early.text).toContain('PURCHASE_ORDER_PRICE_MISSING');

    const priced = await callOk<PurchaseOrder>(request, admin, 'PUT', `/api/v1/inventory/purchase-orders/${created.id}`, {
      counterpartyId: supplier!.id,
      warehouseId: warehouse.id,
      supplierRef: `ZD-${RUN}`,
      lines: [{ productId: product.id, quantity: 10, netPrice: 6 }],
    });
    expect(Number(priced.lines[0]!.netPrice)).toBe(6);
    expect(Number(priced.totalNet)).toBeCloseTo(60, 2);
    const sent = await callOk<PurchaseOrder>(request, admin, 'POST', `/api/v1/inventory/purchase-orders/${created.id}/send`);
    expect(sent.status).toBe('SENT');
    expect(sent.number).toBe(PURCHASE_NUMBER);

    const pdf = await request.fetch(`${API}/api/v1/inventory/purchase-orders/${created.id}/pdf`, { headers: { Authorization: `Bearer ${admin.token}` } });
    expect(pdf.status()).toBe(200);
    expect((await pdf.body()).subarray(0, 4).toString('latin1'), 'a PDF document').toBe('%PDF');

    expect(await reservedTotal(request)).toBe(0);
  });

  test('UI: "Przyjmij" opens the PZ draft, batch B2, posted → RECEIVED, stock 18; the last purchase price is 6.0000', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const { product, supplier, warehouse } = await world(request);
    const order = await purchaseOrderOf(request, supplier!.id);
    expect(order.status).toBe('SENT');

    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/purchase-orders/${order.id}`);
    await expect(page.getByRole('heading', { name: PURCHASE_NUMBER }).first()).toBeVisible(AFTER_RELOAD);
    const content = page.getByRole('main').last();
    await expect(content.getByText(/(^|\D)6(,\d+)?\s*zł/).first()).toBeVisible();
    await expect(page.getByRole('button', { name: 'PDF' }).or(page.getByRole('link', { name: 'PDF' })).first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-05-purchase-order.png`, fullPage: true });
    await page.getByRole('button', { name: 'Przyjmij' }).click();
    await expect(page).toHaveURL(/\/supplier\/inventory\/documents\/new\?type=PZ&draft=/, { timeout: 30_000 });
    await expect(page.getByText(/Przyjęcie zewnętrzne/).first()).toBeVisible(AFTER_RELOAD);

    const supervisor = await asSupervisor(request);
    const withDraft = await purchaseOrderOf(request, supplier!.id);
    const ref = withDraft.documents.find((d) => d.type === 'PZ' && d.status === 'DRAFT');
    expect(ref, 'the order lists its PZ draft').toBeTruthy();
    const draft = await callOk<Doc>(request, supervisor, 'GET', `/api/v1/inventory/documents/${ref!.id}`);
    expect(draft.lines).toHaveLength(1);
    expect(draft.lines[0]!.quantity).toBe(10);
    expect(draft.lines[0]!.productName, 'the draft names the product').toBe(PRODUCT);
    expect(Number(draft.lines[0]!.price), 'the draft carries the order price').toBeCloseTo(6, 4);
    expect(draft.lines[0]!.batchNo ?? '', 'the supervisor types the batch').toBe('');
    expect(draft.purchaseOrderId).toBe(order.id);
    expect(draft.tradeOrderNo).toBe(PURCHASE_NUMBER);

    const posted = await callOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', postRequest(draft, 'B2'));
    expect(posted.status).toBe('POSTED');
    expect(posted.number).toMatch(/^PZ\//);
    expect(Number(posted.value), 'booked PZ value').toBeCloseTo(60, 2);
    const done = await purchaseOrderOf(request, supplier!.id);
    expect(done.status).toBe('RECEIVED');
    expect(done.lines[0]!.receivedBase).toBe(10);
    expect(await onHand(request)).toBe(18);
    expect(await reservedTotal(request)).toBe(0);

    // the last purchase price now exists (posted PZ linked to an order): a new line without a price takes it
    const admin = await asAdmin(request);
    const next = await callOk<PurchaseOrder>(request, admin, 'POST', '/api/v1/inventory/purchase-orders', {
      counterpartyId: supplier!.id,
      warehouseId: warehouse.id,
      lines: [{ productId: product.id, quantity: 5 }],
    });
    expect(Number(next.lines[0]!.netPrice), 'last purchase price').toBeCloseTo(6, 4);
  });

  test('reports: sales 12 / 102.60 / cost, purchases = PZ value (API and screen)', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const { product, customer, supplier } = await world(request);
    const supervisor = await asSupervisor(request);
    const pz = await callOk<Doc[]>(request, supervisor, 'GET', '/api/v1/inventory/documents');
    const orderPz = pz.find((d) => d.type === 'PZ' && d.tradeOrderNo === PURCHASE_NUMBER);
    expect(orderPz, 'the PZ of the purchase order').toBeTruthy();
    const unitCost = Number(
      (await callOk<Doc>(request, supervisor, 'GET', `/api/v1/inventory/documents/${orderPz!.id}`)).lines[0]!.unitCost
    );
    expect(unitCost).toBeCloseTo(6, 4);

    const sales = await callOk<{ content: { label: string; quantity: number; revenueNet: number; cogsNet?: number; marginNet?: number }[]; totals: { quantity: number; revenueNet: number } }>(
      request, supervisor, 'GET', `/api/v1/inventory/trade-reports/sales?from=${TODAY}&to=${TODAY}&groupBy=product&productId=${product.id}`
    );
    expect(sales.content).toHaveLength(1);
    const row = sales.content[0]!;
    expect(row.label, "SKU — name").toContain(PRODUCT);
    expect(row.quantity).toBe(12);
    expect(Number(row.revenueNet)).toBeCloseTo(102.6, 2);
    expect(Number(row.cogsNet), 'cost of goods = 12 x the unit cost of the batch').toBeCloseTo(12 * unitCost, 2);
    expect(Number(row.marginNet)).toBeCloseTo(102.6 - 12 * unitCost, 2);
    expect(sales.totals.quantity).toBe(12);

    const purchases = await callOk<{ content: { label: string; quantity: number; amountNet: number }[] }>(
      request, supervisor, 'GET', `/api/v1/inventory/trade-reports/purchases?from=${TODAY}&to=${TODAY}&groupBy=counterparty&counterpartyId=${supplier!.id}`
    );
    expect(purchases.content).toHaveLength(1);
    expect(purchases.content[0]!.label).toBe(SUPPLIER);
    expect(purchases.content[0]!.quantity).toBe(10);
    expect(Number(purchases.content[0]!.amountNet), 'booked PZ value').toBeCloseTo(Number(orderPz!.value), 2);
    // the screen: sales by counterparty (default), then by product; purchases
    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/trade/reports');
    await expect(page.getByRole('heading', { name: 'Raporty sprzedaży i zakupów' }).first()).toBeVisible(AFTER_RELOAD);
    const content = page.getByRole('main').last();
    const salesRow = content.getByRole('row', { name: new RegExp(customer!.name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')) });
    await expect(salesRow).toContainText(/102,60\s*zł/, { timeout: 20_000 });
    await expect(content.getByRole('columnheader', { name: 'Koszt własny' })).toBeVisible();
    await page.getByRole('radio', { name: 'Towar' }).or(page.getByRole('button', { name: 'Towar', exact: true })).first().click();
    const productRow = content.getByRole('row', { name: new RegExp(PRODUCT) });
    await expect(productRow).toContainText(/102,60\s*zł/, { timeout: 20_000 });
    await expect(productRow.getByRole('cell', { name: '12', exact: true })).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-06-report-sales.png`, fullPage: true });
    await page.getByRole('radio', { name: 'Zakupy' }).or(page.getByRole('button', { name: 'Zakupy', exact: true })).first().click();
    await expect(content.getByRole('table', { name: 'Zakupy w okresie' })).toBeVisible({ timeout: 20_000 });
    await expect(content.getByRole('row', { name: new RegExp(PRODUCT) })).toContainText(/60,00\s*zł/, { timeout: 20_000 });
  });

  test('operator: the order has no price key anywhere (JSON and screen)', async ({ page, request }) => {
    failures5xx = failures5xx.concat(track5xx(page));
    const { product, customer } = await world(request);
    const order = await salesOrderOf(request, customer!.id);
    const operator = await asOperator(request);

    const detail = await call(request, operator, 'GET', `/api/v1/inventory/sales-orders/${order.id}`);
    expect(detail.status, detail.text).toBe(200);
    expect(forbiddenKeys(detail.body, PRICE_KEYS), 'price keys in the operator JSON of the order').toEqual([]);
    // the operator still sees what a warehouse needs
    const view = detail.body as SalesOrder & { counterpartyName: string };
    expect([view.number, view.status, view.counterpartyName]).toEqual([SALES_NUMBER, 'ISSUED', customer!.name]);
    expect(view.lines[0]!.quantity).toBe(12);
    expect(view.lines[0]!.issuedBase).toBe(12);

    const list = await call(request, operator, 'GET', '/api/v1/inventory/sales-orders?size=20');
    expect(list.status, list.text).toBe(200);
    expect(forbiddenKeys(list.body, PRICE_KEYS), 'price keys in the operator JSON of the list').toEqual([]);
    const resolve = await call(request, operator, 'POST', '/api/v1/inventory/trade-prices/resolve', {
      counterpartyId: customer!.id,
      lines: [{ productId: product.id, quantity: 12 }],
    });
    if (resolve.status === 200) expect(forbiddenKeys(resolve.body, PRICE_KEYS), 'price keys in the operator JSON of the resolver').toEqual([]);
    else expect(resolve.status, resolve.text).toBe(403);
    const purchase = await callOk<Page2<{ id: string }>>(request, operator, 'GET', '/api/v1/inventory/purchase-orders?size=20');
    expect(forbiddenKeys(purchase, PRICE_KEYS), 'price keys in the operator JSON of the purchase list').toEqual([]);
    const reports = await call(request, operator, 'GET', `/api/v1/inventory/trade-reports/sales?from=${TODAY}&to=${TODAY}`);
    expect(reports.status, 'an operator has no reports').toBe(403);

    await ssoLogin(page, OPERATOR_EMAIL, OPERATOR_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${order.id}`);
    await expect(page.getByRole('heading', { name: SALES_NUMBER }).first()).toBeVisible(AFTER_RELOAD);
    const content = page.getByRole('main').last();
    await expect(content.getByText(PRODUCT).first()).toBeVisible();
    await expect(content.getByText(/8,55/)).toHaveCount(0);
    await expect(content.getByText(/102,60/)).toHaveCount(0);
    await expect(content.getByText('Cennik', { exact: true })).toHaveCount(0);
    await expect(content.getByRole('columnheader', { name: /Cena netto|Wartość netto|Rabat/ })).toHaveCount(0);
    await page.screenshot({ path: `${SCREENS}/ws2-e2e13-07-operator-order.png`, fullPage: true });
  });

  test('no reservation, no offer, no DLT growth, no 5xx', async ({ request }) => {
    expect(await reservedTotal(request), 'batches.reserved of the run').toBe(0);
    const admin = await asAdmin(request);
    const mine = await callOk<{ content?: unknown[] } | unknown[]>(request, admin, 'GET', '/api/v1/seller/offers?size=20');
    expect(Array.isArray(mine) ? mine : (mine.content ?? []), 'direct trade publishes no offer').toEqual([]);
    await new Promise((resolve) => setTimeout(resolve, 5_000)); // let the outbox relays and consumers settle
    // dltBefore is empty when only the later steps run (E13_RUN): then there is no baseline to compare with
    if (Object.keys(dltBefore).length > 0) expect(dltGrowth(dltBefore, await dltTotals(request)), 'DLT growth during the run').toEqual({});
    expect(failures5xx, '5xx answers of the gateway').toEqual([]);
  });
});
