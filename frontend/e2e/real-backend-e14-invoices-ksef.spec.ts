import { execFileSync } from 'node:child_process';
import { inflateSync } from 'node:zlib';

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

import { API, AFTER_RELOAD, api, apiOk, dltGrowth, dltTotals, gotoSettled, poll, realBackendOnly, ssoLogin, track5xx, type ApiSession } from './real-backend-helpers';

/**
 * E2E-14 "invoices and KSeF" (WS-3), against the REAL backend (KSeF mode `fake`, profile `local`):
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e14-invoices-ksef.spec.ts
 *
 *  1. registration "Magazyn" (admin = COMPANY_ADMIN + WAREHOUSE_SUPERVISOR), a supervisor and an operator are invited;
 *  2. `/company/invoicing`: the admin switches KSeF on (acknowledges the shared environment) and "Sprawdź połączenie" is ok;
 *  3. product at 23 %, customer with a NIP through the lookup in the UI, supervisor PZ of 20;
 *  4. sales order 10 x 10.00, confirmed; "Pro forma" in the UI -> PRO/…/0001, the PDF says "FAKTURA PRO FORMA";
 *  5. the supervisor issues 6 (WZ) -> "Wystaw fakturę" -> FV/…/00001 for 6, PENDING -> ACCEPTED (<= 60 s); the PDF has
 *     "Numer KSeF", the number and an image, the XML has RodzajFaktury VAT, the UPO downloads;
 *  6. the second WZ of 4 -> a second invoice for 4 -> the order is INVOICED;
 *  7. correction of the second invoice (10.00 -> 9.50, reason) -> FK/…/00001 ACCEPTED, the order stays INVOICED;
 *  8. an operator gets 403 on GET /billing/direct-invoices; no message landed in a *.DLT, no 5xx answer.
 * The company is new and owns its data. E14_RUN re-uses the company of an earlier run (to repeat later steps with `-g`).
 */
realBackendOnly();

const RUN = (process.env.E14_RUN ?? Date.now().toString(36)).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const ADMIN_EMAIL = `admin-${RUN.toLowerCase()}@e2e14.example`;
const SUPERVISOR_EMAIL = `kierownik-${RUN.toLowerCase()}@e2e14.example`;
const OPERATOR_EMAIL = `magazynier-${RUN.toLowerCase()}@e2e14.example`;
const ADMIN_PASSWORD = 'Faktury-E2E-14!x';
const SUPERVISOR_PASSWORD = 'Kierownik-E2E-14!x';
const OPERATOR_PASSWORD = 'Magazynier-E2E-14!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';
const WAREHOUSE = `K${RUN.slice(-4)}`;
const SKU = `E14-${RUN}`;
const PRODUCT = `Segregator A4 E14 ${RUN}`;
const CUSTOMER_REF = `ZK-${RUN}`;

const TODAY = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
const YEAR = TODAY.slice(0, 4);
const MONTH = TODAY.slice(5, 7);
const SALES_NUMBER = `ZS/${YEAR}/${MONTH}/0001`;
const PRO_NUMBER = `PRO/${YEAR}/${MONTH}/0001`;
const FV1 = `FV/${YEAR}/${MONTH}/00001`;
const FV2 = `FV/${YEAR}/${MONTH}/00002`;
const FK1 = `FK/${YEAR}/${MONTH}/00001`;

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
const CUSTOMER_NIP = nipFor(`customer14-${RUN}`);
const OWN_NIP = nipFor(`own14-${RUN}`);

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

async function world(request: APIRequestContext) {
  const admin = await asAdmin(request);
  const products = await apiOk<Page2<Product>>(request, admin, 'GET', `/api/v1/inventory/products?q=${encodeURIComponent(SKU)}&size=20`);
  const product = products.content.find((p) => p.sku === SKU);
  expect(product, `product ${SKU}`).toBeTruthy();
  const customers = await apiOk<Page2<Counterparty>>(request, admin, 'GET', `/api/v1/inventory/counterparties?q=${CUSTOMER_NIP}&size=20`);
  const customer = customers.content.find((c) => c.nip === CUSTOMER_NIP);
  return { product: product!, customer };
}

async function salesOrder(request: APIRequestContext): Promise<SalesOrder> {
  const { customer } = await world(request);
  expect(customer, 'the customer of the run').toBeTruthy();
  const supervisor = await asSupervisor(request);
  const list = await apiOk<Page2<{ id: string }>>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders?counterpartyId=${customer!.id}&size=20`);
  expect(list.content, 'the run has exactly one sales order').toHaveLength(1);
  return apiOk<SalesOrder>(request, supervisor, 'GET', `/api/v1/inventory/sales-orders/${list.content[0]!.id}`);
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

/** An invoice file as bytes (status checked). */
async function file(request: APIRequestContext, invoiceId: string, kind: 'pdf' | 'xml' | 'upo'): Promise<Buffer> {
  const res = await request.fetch(`${API}/api/v1/billing/invoices/${invoiceId}/${kind}`, {
    headers: { Authorization: `Bearer ${(await asAdmin(request)).token}` },
  });
  expect(res.status(), `${kind} of ${invoiceId}`).toBe(200);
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

async function openOrder(page: Page, order: SalesOrder): Promise<void> {
  await gotoSettled(page, `/supplier/inventory/trade/sales-orders/${order.id}`);
  await expect(page.getByRole('heading', { name: SALES_NUMBER }).first()).toBeVisible(AFTER_RELOAD);
  await expect(page.getByTestId('order-invoicing')).toBeVisible({ timeout: 30_000 });
}

test.describe('E2E-14 invoices and KSeF (WS-3)', () => {
  test.setTimeout(240_000);
  test.use({ actionTimeout: 15_000 });
  // one live array per page (track5xx fills it as responses arrive), flattened only at the final assertion
  const failures5xx: string[][] = [];
  let dltBefore: Record<string, number> = {};

  test('registration "Magazyn", warehouse, plan, supervisor and operator', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    dltBefore = await dltTotals(request);
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(OWN_NIP);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`Faktury WS3 ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Ewa Fakturowa');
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
  });

  test('/company/invoicing: the admin switches KSeF on and the connection check is ok', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/company/invoicing');
    const form = page.getByTestId('ksef-settings-form');
    await expect(form).toBeVisible(AFTER_RELOAD);
    await expect(page.getByTestId('ksef-environment')).toHaveValue('TEST');
    await form.getByRole('switch', { name: 'Włącz KSeF' }).click();
    await page.getByRole('checkbox', { name: /Rozumiem, że środowisko jest wspólne/ }).check();
    await page.getByRole('button', { name: 'Zapisz ustawienia KSeF' }).click();
    await expect(page.getByText(/Zapisano/).first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole('button', { name: 'Sprawdź połączenie' }).click();
    await expect(page.getByTestId('ksef-test-result')).toHaveAttribute('data-ok', 'true', { timeout: 60_000 });
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-01-company-invoicing.png`, fullPage: true });

    const settings = await apiOk<{ enabled: boolean; environment: string; mode: string; lastCheckOk: boolean | null }>(request, await asAdmin(request), 'GET', '/api/v1/billing/ksef/settings');
    expect(settings.enabled).toBe(true);
    expect(settings.environment).toBe('TEST');
    expect(settings.mode, 'the stand runs the fake gateway (profile local)').toBe('fake');
    expect(settings.lastCheckOk).toBe(true);
  });

  test('product 10.0000 / 23 %, customer through the NIP lookup, supervisor PZ of 20', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const product = await apiOk<Product & { vatRate?: string }>(request, admin, 'POST', '/api/v1/inventory/products', { sku: SKU, name: PRODUCT, salePriceNet: 10, vatRate: '23' });
    expect(product.id).toBeTruthy();

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/trade/counterparties/new');
    await expect(page.getByRole('heading', { name: 'Nowy kontrahent' }).first()).toBeVisible(AFTER_RELOAD);
    await page.getByLabel(/^NIP/).first().fill(CUSTOMER_NIP);
    await page.getByRole('button', { name: 'Pobierz z rejestru' }).click();
    await expect(page.getByText('Uzupełniono nazwę, adres, REGON i KRS.')).toBeVisible({ timeout: 30_000 });
    await expect(page.getByLabel(/^Nazwa(?! skrócona)/).first()).toHaveValue(/\S/);
    await page.getByRole('button', { name: 'Zapisz kontrahenta' }).first().click();
    await expect(page.getByText(/Zapisano kontrahenta/).first()).toBeVisible({ timeout: 30_000 });
    const { customer } = await world(request);
    expect(customer, 'the customer saved from the form').toBeTruthy();

    const supervisor = await asSupervisor(request);
    const posted = await apiOk<Doc>(request, supervisor, 'POST', '/api/v1/inventory/documents', {
      type: 'PZ',
      warehouseCode: WAREHOUSE,
      supplierName: 'Hurtownia papiernicza (bez zamówienia)',
      supplierDocNo: `FV-${RUN}`,
      date: TODAY,
      costs: [],
      lines: [{ productId: product.id, productName: PRODUCT, batchNo: 'B1', quantity: 20, price: '6.0000' }],
    });
    expect(posted.status).toBe('POSTED');
  });

  test('sales order 10 x 10.00 confirmed; "Pro forma" -> PRO/…/0001 with its PDF', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const admin = await asAdmin(request);
    const { product, customer } = await world(request);
    const warehouses = await apiOk<{ id: string; code: string }[]>(request, admin, 'GET', '/api/v1/warehouses');
    const warehouse = warehouses.find((w) => w.code === WAREHOUSE);
    const draft = await apiOk<SalesOrder>(request, admin, 'POST', '/api/v1/inventory/sales-orders', {
      counterpartyId: customer!.id,
      warehouseId: warehouse!.id,
      customerRef: CUSTOMER_REF,
      lines: [{ productId: product.id, quantity: 10 }],
    });
    const confirmed = await apiOk<SalesOrder>(request, admin, 'POST', `/api/v1/inventory/sales-orders/${draft.id}/confirm`);
    expect(confirmed.number).toBe(SALES_NUMBER);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await openOrder(page, confirmed);
    await expect(page.getByTestId('invoice-status')).toContainText('Niezafakturowane');
    await page.getByRole('button', { name: 'Pro forma' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await dialog.getByRole('button', { name: 'Wystaw pro formę' }).click();
    await expect(page.getByRole('link', { name: PRO_NUMBER })).toBeVisible({ timeout: 30_000 });

    const pro = await invoiceByNumber(request, confirmed.id, PRO_NUMBER);
    expect(pro.kind).toBe('PROFORMA');
    expect(pro.ksefStatus, 'a pro forma never goes to KSeF').toBe('NOT_APPLICABLE');
    expect(Number(pro.gross)).toBeCloseTo(123, 2);
    const { text, images } = pdfContent(await file(request, pro.id, 'pdf'));
    expect(text).toContain('FAKTURA PRO FORMA');
    expect(images, 'no QR code on a pro forma').toBe(0);
    const xml = await request.fetch(`${API}/api/v1/billing/invoices/${pro.id}/xml`, { headers: { Authorization: `Bearer ${admin.token}` } });
    expect(xml.status(), 'a pro forma has no FA(3) document').toBe(404);
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-02-order-proforma.png`, fullPage: true });
  });

  test('WZ of 6 -> "Wystaw fakturę" -> FV/…/00001 PENDING -> ACCEPTED; PDF, XML and UPO', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const order = await salesOrder(request);
    await issueWz(request, order, 6);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await openOrder(page, order);
    await expect(page.getByTestId(`invoicing-progress-${order.lines[0]!.id}`)).toContainText(/0 \/ 6/, { timeout: 30_000 });
    await page.getByRole('button', { name: 'Wystaw fakturę' }).first().click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await dialog.getByRole('button', { name: 'Wystaw fakturę' }).click();
    await expect(page.getByRole('link', { name: FV1 })).toBeVisible({ timeout: 30_000 });

    const first = await invoiceByNumber(request, order.id, FV1);
    expect(first.kind).toBe('DIRECT');
    expect(first.faKind).toBe('VAT');
    expect(['PENDING', 'SENT', 'ACCEPTED']).toContain(first.ksefStatus);
    expect(Number(first.net)).toBeCloseTo(60, 2);
    expect(Number(first.gross)).toBeCloseTo(73.8, 2);
    await expect(page.getByTestId(`ksef-badge-${first.ksefStatus}`).first()).toBeVisible();
    const done = await accepted(request, order.id, FV1);
    expect(done.ksefNumber, 'KSeF number').toMatch(/^\d{10}-\d{8}-[0-9A-F]{12}-[0-9A-F]{2}$/);
    await expect(page.getByTestId('ksef-badge-ACCEPTED').first()).toBeVisible({ timeout: 30_000 });
    await expect(page.getByTestId(`invoicing-progress-${order.lines[0]!.id}`)).toContainText(/6 \/ 0/);
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-03-order-invoice-accepted.png`, fullPage: true });

    const pdf = pdfContent(await file(request, done.id, 'pdf'));
    expect(pdf.text).toContain('Numer KSeF');
    expect(pdf.text).toContain(done.ksefNumber!);
    expect(pdf.text).toContain(FV1);
    expect(pdf.images, 'the QR code image').toBeGreaterThanOrEqual(1);
    const xml = (await file(request, done.id, 'xml')).toString('utf8');
    expect(xml).toContain('<RodzajFaktury>VAT</RodzajFaktury>');
    expect(xml).toContain(`<P_2>${FV1}</P_2>`);
    const upo = (await file(request, done.id, 'upo')).toString('utf8');
    expect(upo).toContain(done.ksefNumber!);

    // the card: files from the browser, under the server's file name
    await page.getByTestId(`invoice-link-${done.id}`).click();
    await expect(page.getByTestId('invoice-details')).toBeVisible({ timeout: 30_000 });
    await expect(page.getByTestId('ksef-number')).toContainText(done.ksefNumber!);
    const xmlDownload = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Pobierz XML (FA(3))' }).click();
    expect((await xmlDownload).suggestedFilename()).toBe(`FV_${YEAR}_${MONTH}_00001.xml`);
    const upoDownload = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Pobierz UPO' }).click();
    expect((await upoDownload).suggestedFilename()).toMatch(/\.xml$/);
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-04-invoice-card.png`, fullPage: true });
  });

  test('WZ of 4 -> second invoice for 4 -> the order is INVOICED', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const order = await salesOrder(request);
    expect(order.invoiceStatus ?? 'NOT_INVOICED', 'after the first invoice of 6 of 10').toBe('PARTIALLY_INVOICED');
    await issueWz(request, order, 4);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await openOrder(page, order);
    await expect(page.getByTestId(`invoicing-progress-${order.lines[0]!.id}`)).toContainText(/6 \/ 4/, { timeout: 30_000 });
    await page.getByRole('button', { name: 'Wystaw fakturę' }).first().click();
    await page.getByRole('dialog').getByRole('button', { name: 'Wystaw fakturę' }).click();
    await expect(page.getByRole('link', { name: FV2 })).toBeVisible({ timeout: 30_000 });
    const second = await accepted(request, order.id, FV2);
    expect(Number(second.net)).toBeCloseTo(40, 2);
    expect(Number(second.gross)).toBeCloseTo(49.2, 2);

    const invoiced = await poll(async () => {
      const o = await apiOk<SalesOrder>(request, await asSupervisor(request), 'GET', `/api/v1/inventory/sales-orders/${order.id}`);
      return o.invoiceStatus === 'INVOICED' ? o : null;
    }, 'the order is INVOICED', 60_000);
    expect(invoiced.invoiceStatus).toBe('INVOICED');
    await expect(page.getByTestId('invoice-status')).toContainText('Zafakturowane', { timeout: 30_000 });
    await expect(page.getByTestId(`invoicing-progress-${order.lines[0]!.id}`)).toContainText(/10 \/ 0/);
    expect((await invoicing(request, order.id)).invoices.filter((i) => i.kind === 'DIRECT')).toHaveLength(2);
  });

  test('correction of the second invoice (10.00 -> 9.50) -> FK/…/00001 ACCEPTED, the order stays INVOICED', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const order = await salesOrder(request);
    const second = await accepted(request, order.id, FV2);

    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, `/supplier/inventory/trade/invoices/${second.id}`);
    await expect(page.getByTestId('invoice-details')).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: 'Koryguj' }).click();
    const dialog = page.getByRole('dialog', { name: /Korekta faktury/ });
    await expect(dialog).toBeVisible();
    const price = dialog.getByRole('textbox', { name: /^Cena netto po korekcie/ });
    await expect(price).toBeEnabled({ timeout: 30_000 });
    await price.fill('9.50');
    await dialog.getByRole('textbox', { name: 'Przyczyna korekty' }).fill('Rabat handlowy uzgodniony po dostawie');
    await expect(page.getByTestId('correction-preview')).toBeVisible();
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-05-correction-dialog.png`, fullPage: true });
    await dialog.getByRole('button', { name: 'Wystaw korektę' }).click();
    await expect(page.getByRole('heading', { name: new RegExp(FK1.replace(/\//g, '\\/')) }).first()).toBeVisible({ timeout: 30_000 });

    const correction = await accepted(request, order.id, FK1);
    expect(correction.kind).toBe('DIRECT_CORRECTION');
    expect(correction.faKind).toBe('KOR');
    expect(Number(correction.net)).toBeCloseTo(-2, 2);
    expect(Number(correction.gross)).toBeCloseTo(-2.46, 2);
    const xml = (await file(request, correction.id, 'xml')).toString('utf8');
    expect(xml).toContain('<RodzajFaktury>KOR</RodzajFaktury>');
    expect(xml).toContain(`<NrFaKorygowanej>${FV2}</NrFaKorygowanej>`);
    const o = await apiOk<SalesOrder>(request, await asSupervisor(request), 'GET', `/api/v1/inventory/sales-orders/${order.id}`);
    expect(o.invoiceStatus, 'a correction does not reopen the order').toBe('INVOICED');
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-06-correction-card.png`, fullPage: true });
  });

  test('invoices list, operator 403, no DLT message and no 5xx', async ({ page, request }) => {
    failures5xx.push(track5xx(page));
    const order = await salesOrder(request);
    await ssoLogin(page, ADMIN_EMAIL, ADMIN_PASSWORD);
    await gotoSettled(page, '/supplier/inventory/trade/invoices');
    const table = page.getByRole('table', { name: 'Lista faktur' });
    await expect(table).toBeVisible(AFTER_RELOAD);
    for (const number of [PRO_NUMBER, FV1, FV2, FK1]) {
      await expect(table.getByText(number).first()).toBeVisible({ timeout: 30_000 });
    }
    await page.screenshot({ path: `${SCREENS}/ws3-e2e14-07-invoices-list.png`, fullPage: true });

    const operator = await asOperator(request);
    const denied = await api(request, operator, 'GET', '/api/v1/billing/direct-invoices');
    expect(denied.status, denied.text).toBe(403);
    const deniedOrder = await api(request, operator, 'GET', `/api/v1/billing/sales-orders/${order.id}/invoicing`);
    expect(deniedOrder.status, deniedOrder.text).toBe(403);
    const supervisor = await asSupervisor(request);
    const readable = await api(request, supervisor, 'GET', '/api/v1/billing/direct-invoices');
    expect(readable.status, 'the supervisor may read, not issue').toBe(200);
    const issueByRead = await api(request, supervisor, 'POST', '/api/v1/billing/direct-invoices', { salesOrderId: order.id, kind: 'PROFORMA' });
    expect(issueByRead.status, issueByRead.text).toBe(403);

    expect(dltGrowth(dltBefore, await dltTotals(request)), 'messages parked in a *.DLT during the run').toEqual({});
    expect(failures5xx.flat(), '5xx answers seen by the pages').toEqual([]);
  });
});
