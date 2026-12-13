import { execFileSync } from 'node:child_process';
import { inflateSync } from 'node:zlib';

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

import { API, AFTER_RELOAD, api, apiOk, dltGrowth, dltTotals, gotoSettled, poll, realBackendOnly, ssoLogin, track5xx, type ApiSession } from './real-backend-helpers';

/**
 * E2E-15 "cash desk and settlements" (WS-4), against the REAL backend (KSeF mode `fake`, profile `local`):
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e15-cash-settlements.spec.ts
 *
 *  1. registration "Magazyn" (admin = COMPANY_ADMIN + WAREHOUSE_SUPERVISOR), a supervisor and an operator are invited;
 *  2. the admin creates cash register K1 (opened today, opening balance 500.00);
 *  3. product at 23 %, customer by NIP, supplier, PZ of 20;
 *  4. order 10 x 100.00 net (1230.00 gross) confirmed; "Faktura zaliczkowa" -> "Zarejestruj wpłatę teraz", cash, K1,
 *     300.00 -> FZ/…/0001 and KP/K1/YYYY/0001; the register holds 800.00; the KP PDF names the amount in words;
 *  5. the order cannot be cancelled (SALES_ORDER_HAS_ADVANCES), in the UI and by the API;
 *  6. WZ of 10 -> "Wystaw fakturę" -> the settlement invoice is payable 930.00, "Nieopłacona";
 *  7. bank transfer IN 1000.00 with auto allocation -> the invoice is "Opłacona", 70.00 of the customer are unallocated;
 *  8. KW 70.00 (refund) allocated to the transfer -> the customer's balance is 0.00, the register 730.00;
 *  9. supplier invoice 2460.00 due 10 days ago is overdue in "Zobowiązania"; KW 500.00 pays it (register 230.00);
 *     KW 300.00 -> "Za mało gotówki w kasie";
 * 10. a second invoice (new order, WZ), due date moved 40 days back with psql -> bucket 31-60 of "Wiekowanie"; the
 *     "Wezwanie do zapłaty" PDF carries its number;
 * 11. cash report closed through today -> RK/K1/YYYY/001: 500.00 / 300.00 / 570.00 / 230.00 (PDF); cancelling the KP
 *     -> 409 CASH_CANCEL_NOT_ALLOWED; a storno of the KP is refused (the open period starts tomorrow), the UI shows it;
 * 12. the operator sees no "Finanse" group and gets 403 on GET /billing/payment-journal; no message landed in a *.DLT,
 *     no 5xx answer.
 * The company is new and owns its data. E15_RUN re-uses the company of an earlier run (to repeat later steps with `-g`).
 */
realBackendOnly();

const RUN = (process.env.E15_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const ADMIN_EMAIL = `admin-${RUN.toLowerCase()}@e2e15.example`;
const SUPERVISOR_EMAIL = `kierownik-${RUN.toLowerCase()}@e2e15.example`;
const OPERATOR_EMAIL = `magazynier-${RUN.toLowerCase()}@e2e15.example`;
const ADMIN_PASSWORD = 'Rozrachunki-E2E-15!x';
const SUPERVISOR_PASSWORD = 'Kierownik-E2E-15!x';
const OPERATOR_PASSWORD = 'Magazynier-E2E-15!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';
const WAREHOUSE = `R${RUN.slice(-4)}`;
const SKU = `E15-${RUN}`;
const PRODUCT = `Teczka zawieszana E15 ${RUN}`;

const TODAY = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
const YEAR = TODAY.slice(0, 4);
const MONTH = TODAY.slice(5, 7);
const SALES1 = `ZS/${YEAR}/${MONTH}/0001`;
const ZAL = `FZ/${YEAR}/${MONTH}/0001`;
const KP1 = `KP/K1/${YEAR}/0001`;
const FV1 = `FV/${YEAR}/${MONTH}/00001`;
const FV2 = `FV/${YEAR}/${MONTH}/00002`;
const RK1 = `RK/K1/${YEAR}/001`;
const PURCHASE_NUMBER = `DR/E15/${RUN}`;

/** `iso` (YYYY-MM-DD) moved by `days` calendar days. */
function addDays(iso: string, days: number): string {
  const d = new Date(`${iso}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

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
const CUSTOMER_NIP = nipFor(`customer15-${RUN}`);
const SUPPLIER_NIP = nipFor(`supplier15-${RUN}`);
const OWN_NIP = nipFor(`own15-${RUN}`);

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
/** Password login (profile `local`); opaque tokens live <= 300 s, so a login is cached for 2 minutes only. */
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

interface Product {
  id: string;
  sku: string;
  name: string;
}
interface Counterparty {
  id: string;
  nip: string | null;
}
interface DocRef {
  id: string;
  type: string;
  status: string;
}
interface SalesOrder {
  id: string;
  number: string | null;
  status: string;
  invoiceStatus?: string;
  lines: { id: string; quantity: number; issuedBase: number }[];
  documents: DocRef[];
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
interface InvoiceSummary {
  id: string;
  number: string;
  kind: string;
  faKind: string | null;
  status: string;
  gross: string;
  net: string;
  ksefStatus: string;
  ksefNumber: string | null;
  hasXml: boolean;
}
interface Invoicing {
  invoices: InvoiceSummary[];
  lines: { orderLineId: string; invoicedBase: number }[];
}
interface Page2<T> {
  content: T[];
}

interface PaymentView {
  id: string;
  number: string;
  amount: string;
  unallocated: string;
  status: string;
  actions: { canCancel: boolean; canStorno: boolean };
}
interface RegisterView {
  id: string;
  code: string;
  balance: string;
  openFrom: string;
}
interface CounterpartyCard {
  summary: { receivableOpen: string; payableOpen: string; unallocatedIn: string; unallocatedOut: string; net: string };
}
interface DirectInvoice {
  id: string;
  number: string;
  faKind: string | null;
  payable: string | null;
  settled: string | null;
  open: string | null;
  paymentStatus: string;
  gross: string;
}
interface PurchaseInvoice {
  id: string;
  number: string;
  open: string;
  paymentStatus: string;
  daysOverdue: number | null;
}
interface CashReport {
  id: string;
  number: string;
  openingBalance: string;
  totalIn: string;
  totalOut: string;
  closingBalance: string;
  status: string;
}
interface Aging {
  totals: Record<string, string>;
}


async function world(request: APIRequestContext) {
  const admin = await asAdmin(request);
  const products = await apiOk<Page2<Product>>(request, admin, 'GET', `/api/v1/inventory/products?q=${encodeURIComponent(SKU)}&size=20`);
  const product = products.content.find((p) => p.sku === SKU);
  expect(product, `product ${SKU}`).toBeTruthy();
  const customers = await apiOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}&size=20`);
  const customer = customers.content.find((c) => c.nip === CUSTOMER_NIP);
  const suppliers = await apiOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${SUPPLIER_NIP}&size=20`);
  const supplier = suppliers.content.find((c) => c.nip === SUPPLIER_NIP);
  return { product: product!, customer, supplier };
}

async function register(request: APIRequestContext): Promise<RegisterView> {
  const admin = await asAdmin(request);
  const all = await apiOk<RegisterView[]>(request, admin, 'GET', '/api/v1/billing/cash-registers');
  const k1 = all.find((r) => r.code === 'K1');
  expect(k1, 'register K1 of the run').toBeTruthy();
  return k1!;
}
const balance = async (request: APIRequestContext) => (await register(request)).balance;

async function orders(request: APIRequestContext): Promise<SalesOrder[]> {
  const { customer } = await world(request);
  expect(customer, 'the customer of the run').toBeTruthy();
  const supervisor = await asSupervisor(request);
  const list = await apiOk<Page2<{ id: string }>>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders?counterpartyId=${customer!.id}&size=20`);
  const out: SalesOrder[] = [];
  for (const o of list.content) out.push(await apiOk<SalesOrder>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders/${o.id}`));
  return out.sort((a, b) => (a.number ?? '').localeCompare(b.number ?? ''));
}

async function invoicing(request: APIRequestContext, orderId: string): Promise<Invoicing> {
  return apiOk<Invoicing>(request, await asAdmin(request), 'GET', `/api/v1/billing/sales-orders/${orderId}/invoicing`);
}

async function invoiceByNumber(request: APIRequestContext, orderId: string, number: string): Promise<InvoiceSummary> {
  const found = (await invoicing(request, orderId)).invoices.find((i) => i.number === number);
  expect(found, `invoice ${number} of the order`).toBeTruthy();
  return found!;
}

/** Polls until KSeF accepted the invoice (the fake gateway answers a few seconds after the job picks it up). */
async function accepted(request: APIRequestContext, orderId: string, number: string): Promise<InvoiceSummary> {
  return poll(
    async () => {
      const inv = await invoiceByNumber(request, orderId, number);
      expect(inv.ksefStatus, `${number} must not be REJECTED`).not.toBe('REJECTED');
      return inv.ksefStatus === 'ACCEPTED' ? inv : null;
    },
    `${number} ACCEPTED by KSeF`,
    60_000
  );
}

const direct = async (request: APIRequestContext, id: string) => apiOk<DirectInvoice>(request, await asAdmin(request), 'GET', `/api/v1/billing/direct-invoices/${id}`);

async function card(request: APIRequestContext, counterpartyId: string): Promise<CounterpartyCard> {
  return apiOk<CounterpartyCard>(request, await asAdmin(request), 'GET', `/api/v1/billing/settlements/counterparties/${counterpartyId}`);
}

async function payment(request: APIRequestContext, number: string): Promise<PaymentView> {
  const admin = await asAdmin(request);
  const list = await apiOk<Page2<{ id: string; number: string }>>(request, admin, 'GET', `/api/v1/billing/payment-journal?q=${encodeURIComponent(number)}&size=20`);
  const row = list.content.find((p) => p.number === number);
  expect(row, `payment ${number} in the journal`).toBeTruthy();
  return apiOk<PaymentView>(request, admin, 'GET', `/api/v1/billing/payment-journal/${row!.id}`);
}

/** A PDF of the billing API as bytes (status checked). */
async function pdfOf(request: APIRequestContext, path: string): Promise<Buffer> {
  const res = await request.fetch(`${API}${path}`, { headers: { Authorization: `Bearer ${(await asAdmin(request)).token}` } });
  expect(res.status(), `GET ${path}`).toBe(200);
  expect(res.headers()['content-type']).toContain('application/pdf');
  return Buffer.from(await res.body());
}

/** The text strings drawn on the pages of a PDF (Flate streams inflated, kerning pieces joined) and its image count. */
function pdfContent(pdf: Buffer): { text: string; images: number } {
  const raw = pdf.toString('latin1');
  const images = (raw.match(/\/Subtype\s*\/Image/g) ?? []).length;
  let text = '';
  const stream = /(?<!end)stream\r?\n/g;
  let m: RegExpExecArray | null;
  while ((m = stream.exec(raw))) {
    const end = raw.indexOf('endstream', m.index + m[0].length);
    if (end < 0) break;
    try {
      text += inflateSync(pdf.subarray(m.index + m[0].length, end)).toString('latin1') + '\n';
    } catch {
      // an image or an uncompressed stream
    }
    stream.lastIndex = end;
  }
  return { text: text.replace(/\)\s*-?\d+(?:\.\d+)?\s*\(/g, ''), images };
}

/** A stored WZ draft as the posting request sends it, with the quantity of the line replaced. */
function postRequest(draft: Doc, quantity: number, batchNo?: string): Record<string, unknown> {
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
      quantity,
      price: l.price,
      orderLineId: l.orderLineId,
    })),
  };
}

/** The supervisor opens "Wydaj" of the order by API and posts a WZ of `quantity` pieces. */
async function issueWz(request: APIRequestContext, order: SalesOrder, quantity: number): Promise<void> {
  const supervisor = await asSupervisor(request);
  await apiOk(request, supervisor, 'POST', `/api/v1/inventory/sales-orders/${order.id}/issue`);
  const fresh = await apiOk<SalesOrder>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders/${order.id}`);
  const ref = fresh.documents.find((d) => d.type === 'WZ' && d.status === 'DRAFT');
  expect(ref, 'the order lists its WZ draft').toBeTruthy();
  const draft = await apiOk<Doc>(request, supervisor, 'GET', `/api/v1/inventory/documents/${ref!.id}`);
  const posted = await apiOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', postRequest(draft, quantity));
  expect(posted.status).toBe('POSTED');
}


test.describe('E2E-15 cash desk and settlements (WS-4)', () => {
  test.setTimeout(240_000);
  test.use({ actionTimeout: 15_000 });
  // one live array per page (track5xx fills it as responses arrive), flattened only at the final assertion
  const failures5xx: string[][] = [];
  let dltBefore: Record<string, number> = {};

  test('1. registration "Magazyn", warehouse, plan, KSeF, supervisor and operator', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    dltBefore = await dltTotals(request);
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(OWN_NIP);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`Rozrachunki WS4 ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Ewa Kasowa');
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
    // KSeF on (fake gateway): the advance is accepted and its number is deducted on the settlement invoice
    const ksef = await apiOk<{ version: number }>(request, admin, 'GET', '/api/v1/billing/ksef/settings');
    await apiOk(request, admin, 'PUT', '/api/v1/billing/ksef/settings', { enabled: true, acknowledgeSharedEnvironment: true, version: ksef.version });
  });

  test('2. the admin creates cash register K1 (opened today, opening balance 500.00)', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    await apiOk(request, admin, 'POST', '/api/v1/billing/cash-registers', { code: 'K1', name: 'Kasa główna', openingDate: TODAY, openingBalance: '500.00' });
    const k1 = await register(request);
    expect(k1.balance).toBe('500.00');

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/finance/cash');
    await expect(page.getByRole('heading', { name: 'Kasa', exact: true }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Kasa główna').first()).toBeVisible({ timeout: 30_000 });
    await expect(page.getByText('500,00').first()).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-01-cash-registers.png`, fullPage: true });
  });

  test('3. product at 23 %, customer by NIP, supplier, PZ of 20', async ({ request }) => {
    const admin = await asAdmin(request);
    const product = await apiOk<Product>(request, admin, 'POST', '/api/v1/inventory/products', { sku: SKU, name: PRODUCT, salePriceNet: 100, vatRate: '23' });
    expect(product.id).toBeTruthy();
    // payment term 0: the invoice is due on its issue day, so moving its due date by 40 days gives exactly 40 days overdue
    await apiOk(request, admin, 'POST', '/api/v1/inventory/counterparties', {
      name: `Odbiorca E15 ${RUN} sp. z o.o.`, nip: CUSTOMER_NIP, street: 'ul. Długa 5', postalCode: '80-001', city: 'Gdańsk', country: 'PL', isCustomer: true, paymentTermDays: 0,
    });
    await apiOk(request, admin, 'POST', '/api/v1/inventory/counterparties', {
      name: `Dostawca E15 ${RUN} sp. z o.o.`, nip: SUPPLIER_NIP, street: 'ul. Polna 7', postalCode: '64-000', city: 'Kościan', country: 'PL', isSupplier: true, paymentTermDays: 14,
    });
    const { customer, supplier } = await world(request);
    expect(customer && supplier, 'customer and supplier of the run').toBeTruthy();
    const supervisor = await asSupervisor(request);
    const posted = await apiOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', {
      type: 'PZ',
      warehouseCode: WAREHOUSE,
      supplierName: `Dostawca E15 ${RUN} sp. z o.o.`,
      supplierDocNo: `PZ-${RUN}`,
      date: TODAY,
      costs: [],
      lines: [{ productId: product.id, productName: PRODUCT, batchNo: 'B1', quantity: 20, price: '60.0000' }],
    });
    expect(posted.status).toBe('POSTED');
  });

  test('4. order 10 x 100.00, "Faktura zaliczkowa" with a cash payment of 300.00 -> FZ and KP/K1/…/0001', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const { product, customer } = await world(request);
    const warehouses = await apiOk<{ id: string; code: string }[]>(request, admin, 'GET', '/api/v1/warehouses');
    const warehouse = warehouses.find((w) => w.code === WAREHOUSE);
    const draft = await apiOk<SalesOrder>(request, admin, 'POST', '/api/v1/inventory/sales-orders', {
      counterpartyId: customer!.id,
      warehouseId: warehouse!.id,
      customerRef: `ZK-${RUN}`,
      lines: [{ productId: product.id, quantity: 10 }],
    });
    const confirmed = await apiOk<SalesOrder>(request, admin, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
    expect(confirmed.number).toBe(SALES1);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${confirmed.id}`);
    await expect(page.getByRole('heading', { name: SALES1 }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId('order-invoicing')).toBeVisible({ timeout: 30_000 });
    await page.getByRole('button', { name: 'Faktura zaliczkowa' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await dialog.getByRole('radio', { name: 'Zarejestruj wpłatę teraz' }).click();
    await dialog.getByRole('textbox', { name: 'Kwota zaliczki brutto' }).fill('300.00');
    await dialog.getByRole('radio', { name: 'Gotówka' }).click();
    await dialog.getByRole('combobox', { name: /Kasa/ }).click();
    await page.getByRole('option', { name: /K1/ }).click();
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-02-advance-dialog.png`, fullPage: true });
    await dialog.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }).click();
    await expect(page.getByRole('link', { name: ZAL })).toBeVisible({ timeout: 30_000 });

    const zal = await invoiceByNumber(request, confirmed.id, ZAL);
    expect(zal.kind).toBe('ADVANCE');
    expect(Number(zal.gross)).toBeCloseTo(300, 2);
    const kp = await payment(request, KP1);
    expect(kp.amount).toBe('300.00');
    expect(kp.unallocated).toBe('0.00');
    expect(await balance(request), 'register after the KP').toBe('800.00');
    const advance = await direct(request, zal.id);
    expect(advance.paymentStatus, 'the advance is paid by the KP').toBe('PAID');

    const pdf = pdfContent(await pdfOf(request, `/api/v1/billing/payment-journal/${kp.id}/pdf`));
    expect(pdf.text).toContain('KP');
    expect(pdf.text).toContain(KP1);
    expect(pdf.text, 'the amount in words').toMatch(/trzysta z.{1,3}ot(?:ych|e) 00\/100/);
    await expect(page.getByTestId('invoice-status')).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-03-order-with-advance.png`, fullPage: true });
  });

  test('5. the order with a live advance cannot be cancelled (SALES_ORDER_HAS_ADVANCES)', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const [order] = await orders(request);
    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${order!.id}`);
    await expect(page.getByRole('heading', { name: SALES1 }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId('cancel-blocked-by-advances')).toBeVisible({ timeout: 30_000 });
    await page.getByTestId('cancel-blocked-by-advances').hover();
    await expect(page.getByRole('tooltip').first()).toContainText(/zaliczk/i, { timeout: 10_000 });
    await expect(page.getByTestId('cancel-blocked-by-advances').getByRole('button')).toBeDisabled();

    const admin = await asAdmin(request);
    const cancel = await api<{ code?: string }>(request, admin, 'POST', `/api/v1/inventory/sales-orders/${order!.id}/cancel`);
    expect(cancel.status, cancel.text).toBe(409);
    expect(cancel.body.code).toBe('SALES_ORDER_HAS_ADVANCES');
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-04-cancel-blocked.png`, fullPage: true });
  });

  test('6. WZ of 10 -> "Wystaw fakturę" -> payable 930.00, "Nieopłacona"', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const [order] = await orders(request);
    await accepted(request, order!.id, ZAL); // the settlement invoice deducts the advance by its KSeF number
    await issueWz(request, order!, 10);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${order!.id}`);
    await expect(page.getByRole('heading', { name: SALES1 }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId(`invoicing-progress-${order!.lines[0]!.id}`)).toContainText(/0 \/ 10/, { timeout: 30_000 });
    await page.getByRole('button', { name: 'Wystaw fakturę' }).first().click();
    await page.getByRole('dialog').getByRole('button', { name: 'Wystaw fakturę' }).click();
    await expect(page.getByRole('link', { name: FV1 })).toBeVisible({ timeout: 30_000 });

    const roz = await invoiceByNumber(request, order!.id, FV1);
    const view = await direct(request, roz.id);
    expect(view.faKind).toBe('ROZ');
    expect(view.payable, 'gross 1230.00 less the advance of 300.00').toBe('930.00');
    expect(view.paymentStatus).toBe('UNPAID');
    await expect(page.getByText('Nieopłacona').first()).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-05-invoice-unpaid.png`, fullPage: true });
  });

  test('7. transfer IN 1000.00 with auto allocation -> "Opłacona", 70.00 unallocated', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const { customer } = await world(request);
    const [order] = await orders(request);
    const roz = await invoiceByNumber(request, order!.id, FV1);
    const transfer = await apiOk<PaymentView>(request, admin, 'POST', '/api/v1/billing/payment-journal', {
      direction: 'IN', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', amount: '1000.00', date: TODAY, counterpartyId: customer!.id,
      description: `Zapłata ${FV1}`, bankReference: `E15-${RUN}-1`, autoAllocate: true,
    });
    expect(transfer.number).toMatch(/^PB\//);
    expect(transfer.unallocated).toBe('70.00');
    const view = await direct(request, roz.id);
    expect(view.paymentStatus).toBe('PAID');
    expect(view.open).toBe('0.00');
    expect((await card(request, customer!.id)).summary.unallocatedIn).toBe('70.00');

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/finance/settlements/${customer!.id}`);
    await expect(page.getByTestId('settlement-summary')).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId('settlement-summary')).toContainText('70,00');
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-06-counterparty-overpaid.png`, fullPage: true });
    await gotoSettled(page, '/supplier/inventory/finance/settlements?tab=exceptions');
    await expect(page.getByText('Wpłata nierozliczona').first()).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-07-exceptions.png`, fullPage: true });
  });

  test('8. KW 70.00 refund allocated to the transfer -> balance 0.00, register 730.00', async ({ request }) => {
    const admin = await asAdmin(request);
    const { customer } = await world(request);
    const k1 = await register(request);
    const journal = await apiOk<Page2<{ id: string; number: string; unallocated: string; method: string }>>(request, admin, 'GET', `/api/v1/billing/payment-journal?counterpartyId=${customer!.id}&unallocatedOnly=true&size=20`);
    const transfer = journal.content.find((p) => p.method === 'BANK_TRANSFER');
    expect(transfer, 'the transfer with 70.00 left').toBeTruthy();
    const kw = await apiOk<PaymentView>(request, admin, 'POST', '/api/v1/billing/payment-journal', {
      direction: 'OUT', method: 'CASH', purpose: 'COUNTERPARTY', amount: '70.00', date: TODAY, registerId: k1.id, counterpartyId: customer!.id,
      description: 'Zwrot nadpłaty', allocations: [{ targetType: 'PAYMENT', targetId: transfer!.id, amount: '70.00' }],
    });
    expect(kw.number).toBe(`KW/K1/${YEAR}/0001`);
    const summary = (await card(request, customer!.id)).summary;
    expect(summary.net).toBe('0.00');
    expect(summary.unallocatedIn).toBe('0.00');
    expect(summary.unallocatedOut).toBe('0.00');
    expect(await balance(request)).toBe('730.00');
  });

  test('9. supplier invoice 2460.00 overdue -> KW 500.00 -> register 230.00; KW 300.00 "Za mało gotówki"', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const { supplier } = await world(request);
    const k1 = await register(request);
    const created = await apiOk<PurchaseInvoice>(request, admin, 'POST', '/api/v1/billing/purchase-invoices', {
      counterpartyId: supplier!.id, number: PURCHASE_NUMBER, issueDate: addDays(TODAY, -25), receivedDate: addDays(TODAY, -24), dueDate: addDays(TODAY, -10),
      net: '2000.00', vat: '460.00', gross: '2460.00', note: 'Teczki zawieszane',
    });
    expect(created.paymentStatus).toBe('UNPAID');
    const overdue = await apiOk<{ content: { number: string; daysOverdue: number | null; open: string }[] }>(request, admin, 'GET', `/api/v1/billing/settlements/open-items?side=PAYABLE&counterpartyId=${supplier!.id}&overdueOnly=true`);
    expect(overdue.content.map((i) => `${i.number} ${i.open} ${i.daysOverdue}`)).toEqual([`${PURCHASE_NUMBER} 2460.00 10`]);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/finance/settlements');
    await page.getByRole('tab', { name: 'Zobowiązania' }).click();
    await expect(page.getByText(PURCHASE_NUMBER).first()).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-08-payables-overdue.png`, fullPage: true });

    const kw = await apiOk<PaymentView>(request, admin, 'POST', '/api/v1/billing/payment-journal', {
      direction: 'OUT', method: 'CASH', purpose: 'COUNTERPARTY', amount: '500.00', date: TODAY, registerId: k1.id, counterpartyId: supplier!.id,
      description: `Zapłata ${PURCHASE_NUMBER}`, allocations: [{ targetType: 'PURCHASE_INVOICE', targetId: created.id, amount: '500.00' }],
    });
    expect(kw.number).toBe(`KW/K1/${YEAR}/0002`);
    expect(await balance(request)).toBe('230.00');
    const after = await apiOk<PurchaseInvoice>(request, admin, 'GET', `/api/v1/billing/purchase-invoices/${created.id}`);
    expect(after.paymentStatus).toBe('PARTIALLY_PAID');
    expect(after.open).toBe('1960.00');

    const refused = await api<{ code?: string }>(request, admin, 'POST', '/api/v1/billing/payment-journal', {
      direction: 'OUT', method: 'CASH', purpose: 'COUNTERPARTY', amount: '300.00', date: TODAY, registerId: k1.id, counterpartyId: supplier!.id,
      description: `Zapłata ${PURCHASE_NUMBER}`, allocations: [{ targetType: 'PURCHASE_INVOICE', targetId: created.id, amount: '300.00' }],
    });
    expect(refused.status, refused.text).toBe(409);
    expect(refused.body.code).toBe('CASH_INSUFFICIENT_FUNDS');
    expect(await balance(request), 'a refused KW changes nothing').toBe('230.00');

    // the same refusal in the dialog: the warning names the register and its balance
    await gotoSettled(page, `/supplier/inventory/finance/settlements/${supplier!.id}`);
    await page.getByRole('button', { name: 'Zarejestruj wypłatę' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible({ timeout: 30_000 });
    await dialog.getByRole('radio', { name: 'Gotówka' }).click();
    await dialog.getByRole('textbox', { name: 'Kwota', exact: true }).fill('300.00');
    await dialog.getByRole('textbox', { name: 'Tytułem' }).fill('Zapłata za teczki');
    await dialog.getByRole('button', { name: 'Zapisz wypłatę' }).click();
    await expect(dialog.getByText(/Za mało gotówki w kasie K1/).first()).toBeVisible({ timeout: 30_000 });
    expect(await balance(request), 'the refused KW changes nothing').toBe('230.00');
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-09-insufficient-funds.png`, fullPage: true });
    await page.keyboard.press('Escape');
  });

  test('10. a second invoice 40 days overdue -> bucket 31-60 of "Wiekowanie"; "Wezwanie do zapłaty"', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const { product, customer } = await world(request);
    const warehouses = await apiOk<{ id: string; code: string }[]>(request, admin, 'GET', '/api/v1/warehouses');
    const draft = await apiOk<SalesOrder>(request, admin, 'POST', '/api/v1/inventory/sales-orders', {
      counterpartyId: customer!.id,
      warehouseId: warehouses.find((w) => w.code === WAREHOUSE)!.id,
      customerRef: `ZK2-${RUN}`,
      lines: [{ productId: product.id, quantity: 5 }],
    });
    const second = await apiOk<SalesOrder>(request, admin, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
    await issueWz(request, second, 5);
    const issued = await apiOk<{ id: string; number: string }>(request, admin, 'POST', '/api/v1/billing/direct-invoices', { salesOrderId: second.id, kind: 'DIRECT' });
    expect(issued.number).toBe(FV2);
    const view = await direct(request, issued.id);
    expect(view.payable).toBe('615.00');

    execFileSync(
      'docker',
      ['exec', POSTGRES_CONTAINER, 'psql', '-U', 'postgres', '-d', 'nexlify', '-v', 'ON_ERROR_STOP=1', '-c', `update billing.invoices set due_at = due_at - interval '40 days' where number = '${FV2}' and issuer_company_id = (select issuer_company_id from billing.invoices where number = '${FV2}' order by issued_at desc limit 1)`],
      { encoding: 'utf8' }
    );
    const aged = await direct(request, issued.id);
    expect(aged.paymentStatus).toBe('UNPAID');
    const aging = await apiOk<Aging>(request, admin, 'GET', '/api/v1/billing/settlements/aging?side=RECEIVABLE');
    expect(aging.totals.D31_60, 'the 40 days overdue invoice').toBe('615.00');

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/finance/settlements');
    await page.getByRole('tab', { name: 'Wiekowanie' }).click();
    await expect(page.getByText('31–60 dni').first()).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-10-aging.png`, fullPage: true });

    await gotoSettled(page, `/supplier/inventory/finance/settlements/${customer!.id}`);
    await expect(page.getByTestId('settlement-summary')).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: 'Wezwanie do zapłaty' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    const download = page.waitForEvent('download');
    await dialog.getByRole('button', { name: 'Pobierz PDF' }).click();
    expect((await download).suggestedFilename()).toMatch(/\.pdf$/);

    const letter = pdfContent(await pdfOf(request, `/api/v1/billing/settlements/counterparties/${customer!.id}/dunning-letter?deadlineDays=7`));
    expect(letter.text, 'the overdue invoice in the demand for payment').toContain(FV2);
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-11-dunning.png`, fullPage: true });
  });

  test('11. cash report through today -> RK/K1/…/001; cancel -> 409; storno refused', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const k1 = await register(request);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/finance/cash/${k1.id}`);
    await expect(page.getByText('Kasa główna').first()).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: 'Zamknij raport' }).first().click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-12-close-report-dialog.png`, fullPage: true });
    await dialog.getByRole('button', { name: 'Zamknij raport' }).click();
    await expect(page.getByText(RK1).first()).toBeVisible({ timeout: 30_000 });

    const reports = await apiOk<Page2<{ id: string; number: string }>>(request, admin, 'GET', `/api/v1/billing/cash-registers/${k1.id}/reports`);
    expect(reports.content.map((r) => r.number)).toEqual([RK1]);
    const rk = await apiOk<CashReport>(request, admin, 'GET', `/api/v1/billing/cash-reports/${reports.content[0]!.id}`);
    expect([rk.openingBalance, rk.totalIn, rk.totalOut, rk.closingBalance]).toEqual(['500.00', '300.00', '570.00', '230.00']);
    expect(rk.status).toBe('CLOSED');
    const pdf = pdfContent(await pdfOf(request, `/api/v1/billing/cash-reports/${rk.id}/pdf`));
    expect(pdf.text).toContain(RK1);
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-13-cash-report.png`, fullPage: true });

    const kp = await payment(request, KP1);
    const cancelled = await api<{ code?: string }>(request, admin, 'POST', `/api/v1/billing/payment-journal/${kp.id}/cancel`, { reason: 'Pomyłka' });
    expect(cancelled.status, cancelled.text).toBe(409);
    expect(cancelled.body.code).toBe('CASH_CANCEL_NOT_ALLOWED');
    const storno = await api<{ code?: string }>(request, admin, 'POST', `/api/v1/billing/payment-journal/${kp.id}/storno`, { reason: 'Pomyłka', date: TODAY });
    expect(storno.status, 'the open period starts tomorrow, so no storno date is valid today').toBeGreaterThanOrEqual(400);
    expect(storno.status, storno.text).toBeLessThan(500);
    expect(['CASH_DATE_IN_CLOSED_PERIOD', 'CASH_DATE_INVALID', 'CASH_INSUFFICIENT_FUNDS']).toContain(storno.body.code);
    expect(await balance(request), 'nothing was posted by the refusals').toBe('230.00');

    // the same refusal in the UI: the storno dialog explains that the report is closed through today and posts nothing
    await gotoSettled(page, `/supplier/inventory/finance/payments/${encodeURIComponent(kp.id)}`);
    await expect(page.getByRole('heading', { name: KP1 }).first()).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: 'Storno' }).click();
    const stornoDialog = page.getByRole('dialog');
    await expect(stornoDialog).toBeVisible();
    await stornoDialog.getByRole('textbox').last().fill('Pomyłka kasjera');
    await stornoDialog.getByRole('button', { name: 'Wystaw storno' }).click();
    await expect(stornoDialog.getByText(/Raport tej kasy jest zamknięty do dziś/)).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: `${SCREENS}/ws4-e2e15-14-storno-refused.png`, fullPage: true });
    expect(await balance(request)).toBe('230.00');
  });

  test('12. the operator has no "Finanse" and gets 403; no DLT message, no 5xx', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    await ssoLogin(page, SUPERVISOR_EMAIL, SUPERVISOR_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/finance/payments');
    await expect(page.getByRole('heading', { name: 'Płatności', exact: true }).first()).toBeVisible(AFTER_RELOAD);
    await expect(page.getByText('Finanse', { exact: true }).first()).toBeVisible();

    const operatorPage = await page.context().browser()!.newContext({ baseURL: page.url().replace(/\/supplier.*$/, ''), locale: 'pl-PL' });
    const op = await operatorPage.newPage();
    failures5xx.push(track5xx(op));
    await ssoLogin(op, OPERATOR_EMAIL, OPERATOR_PASSWORD);
    await expect(op.getByRole('link', { name: /Stany i partie|Towary/ }).first()).toBeVisible({ timeout: 60_000 });
    await expect(op.getByText('Finanse', { exact: true })).toHaveCount(0);
    await op.goto('/supplier/inventory/finance/cash');
    await expect(op.getByText(/Brak dostępu|Nie masz dostępu do tej strony/).first()).toBeVisible({ timeout: 60_000 });
    await op.screenshot({ path: `${SCREENS}/ws4-e2e15-15-operator-forbidden.png`, fullPage: true });
    await operatorPage.close();

    const operator = await asOperator(request);
    const denied = await api(request, operator, 'GET', '/api/v1/billing/payment-journal');
    expect(denied.status, denied.text).toBe(403);
    const deniedRegisters = await api(request, operator, 'GET', '/api/v1/billing/cash-registers');
    expect(deniedRegisters.status, deniedRegisters.text).toBe(403);

    expect(dltGrowth(dltBefore, await dltTotals(request)), 'messages parked in a *.DLT during the run').toEqual({});
    expect(failures5xx.flat(), '5xx answers seen by the pages').toEqual([]);
  });
});
