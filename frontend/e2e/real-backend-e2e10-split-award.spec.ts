import { expect, test, type APIRequestContext } from '@playwright/test';

import {
  api,
  apiOk,
  cancelOrders,
  dltGrowth,
  dltTotals,
  ensureStock,
  poll,
  realBackendOnly,
  session as apiLogin,
  ssoLogin,
  track5xx,
  type ApiSession,
} from './real-backend-helpers';

/**
 * E2E-02b "award with a split" (vault note 16 §3, flow 43 §3, note 23 §4.3 / I11) against the REAL backend. Opt-in:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e10-split-award.spec.ts
 *
 * The tender of E2E-02 (L1 stretch film, L2 packing tape 100 szt., L3 free text "nitrile gloves" 10 op.) with L1 = 60 szt.:
 * Agro-Pol offers L1 only partially (40 of 60 = its offer MOQ 40), Mega-Trade offers L1 (24 = 4 × its order multiple
 * 6, MOQ 6 — vault 23 I5 at bid submission) and L2. The
 * purchaser closes the bidding and builds the split **in the award screen** (SCR-120, flow 43 §3): L1 Agro-Pol 40 +
 * Mega-Trade 20 (the rest of the line, shortened from its 24, ≥ its MOQ); L2 and L3 (mapped to the gloves master
 * product) go to Agro-Pol. Precondition: rfq's offer projection knows both MOQs (the sellers re-save their unchanged
 * MOQ / multiple → `OfferUpserted{moq}` → rfq). Checkpoints:
 *   1. I11 guards of `POST /award`: Σ awarded L1 > 60 and more than a bid offers → 422 AWARD_QTY_EXCEEDED; below
 *      the offer MOQ (either seller) → 422 OFFER_QTY_RULE; nothing awarded;
 *   2. re-quote of only the awarded lines (DLG-116, `POST /award/quote`) gives one row per future order (two sellers);
 *   3. the split built in the UI: add Mega-Trade's bid to L1 (rest of the line prefilled), remove and re-add it, live
 *      Σ vs requested, inline I11 errors (above the bid / the line, below the MOQ) that also block "Przydziel"
 *      without a request; award confirmed (DLG-117): two awards → two `RfqAwarded` → two orders (A and C);
 *   4. tender lines AWARDED (L1 = 40 + 20 = 60), bid A ACCEPTED, bid C PARTIALLY_ACCEPTED;
 *   5. each order carries exactly its share (priceSource "przetarg", bid prices) and runs the ordinary saga
 *      (reservation → AWAITING_PAYMENT with invoices), the result page lists both; no DLT record on rfq ↔ orders.
 * The orders are cancelled at the end (the tender is AWARDED; on a failed run an open tender is cancelled).
 */
realBackendOnly();

const AFTER_RELOAD = { timeout: 60_000 };
const SPEC = 'E2E-02b';
const BUYER = 'purchaser@baltyk.pl';
const SELLER_A = 'sales@agropol.pl';
const SELLER_C = 'sales@megatrade.pl';
const AGRO_POL = '00000000-0000-0000-0000-000000000020';
const MEGA_TRADE = '00000000-0000-0000-0000-000000000030';
const FILM = '20000000-0000-0000-0000-000000000001'; // Folia stretch 23 µm, 500 mm, 2,4 kg (both sellers)
const TAPE = '20000000-0000-0000-0000-000000000002'; // Taśma pakowa 48 mm × 66 m, brązowa (both sellers)
const GLOVES = '20000000-0000-0000-0000-000000000005'; // Rękawice nitrylowe M (Agro-Pol) — substitute for L3

/** Stock the two orders reserve (Allocator: one warehouse per order — Agro-Pol's lines all live in SZC1). */
const STOCK = [
  { email: 'warehouse@agropol.pl', productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg', warehouseCode: 'SZC1', minAvailable: 40, unitPrice: '18.00' },
  { email: 'warehouse@agropol.pl', productName: 'Taśma pakowa 48 mm × 66 m, brązowa', warehouseCode: 'SZC1', minAvailable: 100, unitPrice: '3.10' },
  { email: 'warehouse@agropol.pl', productName: 'Rękawice nitrylowe M, 100 szt.', warehouseCode: 'SZC1', minAvailable: 10, unitPrice: '15.20' },
  { email: 'warehouse@megatrade.pl', productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg', warehouseCode: 'GDA1', minAvailable: 20, unitPrice: '18.00' },
];

interface RfqLine {
  id: string;
  source: string;
  quantity: number | string;
  awardStatus?: string;
  awardedQuantity?: number | string;
}
interface BuyerRfq {
  id: string;
  number: string;
  status: string;
  lines: RfqLine[];
  bids: { id: string; sellerId: string; status: string; lines: { rfqLineId: string; moq?: number | null }[] }[];
  mode: string;
  plan: PlanLine[] | null;
  award: { orderIds: string[]; mode: string; totalNet: string } | null;
}
interface SellerRfq {
  lines: { id: string; matchedOfferId: string | null }[];
}
interface PlanLine {
  rfqLineId: string;
  sellerId: string;
  quantity: number;
  mappedProductId: string | null;
}
interface RequoteRow {
  sellerId: string;
  linesCount: number;
  fromBid: string;
  current: string;
}
interface AwardOrder {
  id: string;
  number: string;
  status: string;
  seller: { id: string };
}
interface PurchaseOrder {
  id: string;
  number: string;
  status: string;
  riskReview: boolean;
  seller: { id: string };
  lines: { masterProductId: string; quantity: number; unitPrice: string; priceSource: string }[];
  invoices: unknown[];
}
interface SellerOfferDetail {
  offer: { id: string; moq: number; multiple: number };
}
interface CatalogProduct {
  offers: { id: string; seller: { id: string } }[];
}

const createdOrders: string[] = [];
let rfqId: string | null = null;

test.afterAll(async ({ request }) => {
  test.setTimeout(120_000);
  await cancelOrders(request, BUYER, createdOrders);
  if (!rfqId) return;
  const buyer = await apiLogin(request, BUYER);
  const rfq = await api<BuyerRfq>(request, buyer, 'GET', `/api/v1/rfq/${rfqId}`);
  if (rfq.status === 200 && ['DRAFT', 'PUBLISHED', 'CLOSED', 'NEGOTIATING'].includes(rfq.body.status)) {
    await api(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/cancel`, { rfqId, reason: 'OTHER', message: `${SPEC} cleanup` });
  }
});

async function offerOf(request: APIRequestContext, buyer: ApiSession, view: SellerRfq, lineId: string, productId: string, sellerId: string): Promise<string> {
  const matched = view.lines.find((l) => l.id === lineId)?.matchedOfferId;
  if (matched) return matched;
  const product = await apiOk<CatalogProduct>(request, buyer, 'GET', `/api/v1/catalog/master-products/${productId}`);
  const offer = product.offers.find((o) => o.seller.id === sellerId);
  expect(offer, `offer of ${sellerId} for ${productId}`).toBeTruthy();
  return offer!.id;
}

const RFQ_DLT = ['orders/rfq-events', 'rfq/order-events'];

/** Awarded quantities of the split (L1 = 60): Agro-Pol offers 40 (its MOQ), Mega-Trade gets the rest of its 24. */
const L1_QTY = 60;
const A_L1 = 40;
const C_L1 = 20;
/** Mega-Trade's L1 bid: a multiple of its film offer's order multiple 6 (I5 → 422 OFFER_QTY_RULE otherwise). */
const C_BID = 24;

test('E2E-02b: tender split in the award screen → two awards → two orders (A and C), line AWARDED 40 + 20', async ({ page, request }) => {
  test.setTimeout(480_000);
  const failures = track5xx(page);
  const dltBefore = await dltTotals(request);
  for (const { email, ...stock } of STOCK) {
    const received = await ensureStock(request, email, { ...stock, spec: SPEC });
    if (received > 0) test.info().annotations.push({ type: 'stock', description: `PZ +${received} ${stock.productName} into ${stock.warehouseCode} (precondition)` });
  }
  const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
  const title = `E2E-02b podział ${stamp}`;

  // 1. Purchaser drafts a tender that allows partial quantities and a per-line (split) award, and publishes it.
  const buyer = await apiLogin(request, BUYER);
  const draft = await apiOk<BuyerRfq>(request, buyer, 'POST', '/api/v1/rfq', {
    params: { title, deadline: new Date(Date.now() + 26 * 3600_000).toISOString(), currency: 'PLN', scope: 'INVITED', targetPriceVisible: false, partialQuantities: true, substitutesAllowed: true, awardPerLine: true, earlyAward: false },
    lines: [
      { id: 'l1', name: '', source: 'CATALOG', masterProductId: FILM, quantity: L1_QTY, unit: 'szt.', targetPrice: '30.00' },
      { id: 'l2', name: '', source: 'CATALOG', masterProductId: TAPE, quantity: 100, unit: 'szt.', targetPrice: '5.00' },
      { id: 'l3', name: 'Rękawice nitrylowe jednorazowe, rozmiar M, op. 100 szt.', source: 'DESCRIPTIVE', masterProductId: null, quantity: 10, unit: 'op.', targetPrice: '25.00', specification: 'bezpudrowe, EN 455' },
    ],
    invitedSellerIds: [AGRO_POL, MEGA_TRADE],
  });
  rfqId = draft.id;
  const [l1, l2, l3] = draft.lines as [RfqLine, RfqLine, RfqLine];
  expect(draft.lines.map((l) => l.awardStatus), 'lines start OPEN (note 23 §3)').toEqual(['OPEN', 'OPEN', 'OPEN']);
  expect((await apiOk<BuyerRfq>(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/publish`)).status).toBe('PUBLISHED');

  // 2. Agro-Pol: L1 only 40 of 60 (partial), L2 in full, L3 with a catalog substitute. Mega-Trade: L1 24, L2.
  const validUntil = new Date(Date.now() + 10 * 86400_000).toISOString();
  const sellerA = await apiLogin(request, SELLER_A);
  const viewA = await apiOk<SellerRfq>(request, sellerA, 'GET', `/api/v1/rfq/${rfqId}`);
  const glovesA = await offerOf(request, buyer, { lines: [] }, l3.id, GLOVES, AGRO_POL);
  const filmA = await offerOf(request, buyer, viewA, l1.id, FILM, AGRO_POL);
  const bidA = await apiOk<{ status: string }>(request, sellerA, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    notes: SPEC,
    submit: true,
    lines: [
      { rfqLineId: l1.id, offerId: filmA, unitPrice: '29.40', quantity: A_L1, leadTimeDays: 2, skipped: false },
      { rfqLineId: l2.id, offerId: await offerOf(request, buyer, viewA, l2.id, TAPE, AGRO_POL), unitPrice: '5.20', quantity: 100, leadTimeDays: 2, skipped: false },
      {
        rfqLineId: l3.id,
        offerId: null,
        unitPrice: '24.90',
        quantity: 10,
        leadTimeDays: 2,
        skipped: false,
        substitute: { offerId: glovesA, name: 'Rękawice nitrylowe M, 100 szt.', sku: '', reason: 'Odpowiednik z katalogu (EN 455)', unitPrice: '24.90' },
      },
    ],
  });
  expect(bidA.status).toBe('SUBMITTED');
  const sellerC = await apiLogin(request, SELLER_C);
  const viewC = await apiOk<SellerRfq>(request, sellerC, 'GET', `/api/v1/rfq/${rfqId}`);
  const filmC = await offerOf(request, buyer, viewC, l1.id, FILM, MEGA_TRADE);
  const bidC = await apiOk<{ status: string }>(request, sellerC, 'POST', `/api/v1/rfq/${rfqId}/bids`, {
    rfqId,
    validUntil,
    submit: true,
    lines: [
      { rfqLineId: l1.id, offerId: filmC, unitPrice: '28.90', quantity: C_BID, leadTimeDays: 3, skipped: false },
      { rfqLineId: l2.id, offerId: await offerOf(request, buyer, viewC, l2.id, TAPE, MEGA_TRADE), unitPrice: '5.10', quantity: 100, leadTimeDays: 3, skipped: false },
      { rfqLineId: l3.id, skipped: true, quantity: 0 },
    ],
  });
  expect(bidC.status).toBe('SUBMITTED');

  // 3. Bidding ends (early close instead of waiting 26 h for the deadline, as in E2E-04) → CLOSED, comparison.
  const closed = await apiOk<BuyerRfq>(request, await apiLogin(request, BUYER), 'POST', `/api/v1/rfq/${rfqId}/close`);
  expect(closed.status).toBe('CLOSED');

  // Precondition (I11 MOQ): projection rows older than OfferUpserted{moq} have no MOQ (= unchecked). Each seller
  // re-saves its film offer's MOQ / multiple unchanged → inventory publishes OfferUpserted with the MOQ → rfq.
  const moqs: Record<string, number> = {};
  for (const [session, offerId, sellerId] of [[sellerA, filmA, AGRO_POL], [sellerC, filmC, MEGA_TRADE]] as const) {
    const { offer } = await apiOk<SellerOfferDetail>(request, session, 'GET', `/api/v1/seller/offers/${offerId}`);
    await apiOk(request, session, 'PUT', `/api/v1/seller/offers/${offerId}/packaging`, { moq: offer.moq, multiple: offer.multiple });
    moqs[sellerId] = offer.moq;
  }
  const moqA = moqs[AGRO_POL]!;
  const moqC = moqs[MEGA_TRADE]!;
  expect(moqA, 'demo data: Agro-Pol film MOQ ≤ its share of L1').toBeLessThanOrEqual(A_L1);
  expect(moqC, 'demo data: Mega-Trade film MOQ ≤ its share of L1, > 1 for the MOQ check').toBeLessThanOrEqual(C_L1);
  expect(moqC).toBeGreaterThan(1);
  await poll(
    async () => {
      const r = await api<BuyerRfq>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/rfq/${rfqId}`);
      const moqOf = (seller: string) => r.body.bids.find((x) => x.sellerId === seller)?.lines.find((l) => l.rfqLineId === l1.id)?.moq;
      return r.status === 200 && moqOf(AGRO_POL) === moqA && moqOf(MEGA_TRADE) === moqC;
    },
    'bid lines carry the offer MOQ (OfferUpserted{moq} → rfq seller_offers.moq)',
    60_000
  );
  await ssoLogin(page, BUYER);
  await page.goto(`/buyer/requests/${rfqId}/compare`);
  await expect(page.getByText(/Agro-Pol/).first()).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText(/Mega-Trade/).first()).toBeVisible();
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-compare.png', fullPage: true });

  // Checkpoint 1 — I11: per line Σ awarded ≤ requested, ≤ offered by each bid, ≥ the offer MOQ; a rejected plan awards nothing.
  const plan: PlanLine[] = [
    { rfqLineId: l1.id, sellerId: AGRO_POL, quantity: A_L1, mappedProductId: null },
    { rfqLineId: l1.id, sellerId: MEGA_TRADE, quantity: C_L1, mappedProductId: null },
    { rfqLineId: l2.id, sellerId: AGRO_POL, quantity: 100, mappedProductId: null },
    { rfqLineId: l3.id, sellerId: AGRO_POL, quantity: 10, mappedProductId: GLOVES },
  ];
  const withQty = (quantity: number) => plan.map((p) => (p.sellerId === MEGA_TRADE ? { ...p, quantity } : p));
  let b = await apiLogin(request, BUYER);
  for (const [quantity, why] of [[C_BID, `Σ L1 = ${A_L1} + ${C_BID} > ${L1_QTY}`], [C_BID + 1, `Mega-Trade offered ${C_BID}`]] as const) {
    const rejected = await api<{ code: string }>(request, b, 'POST', `/api/v1/rfq/${rfqId}/award`, { rfqId, mode: 'PerItem', plan: withQty(quantity) });
    expect(rejected.status, `${why}: ${rejected.text.slice(0, 300)}`).toBe(422);
    expect(rejected.body.code).toBe('AWARD_QTY_EXCEEDED');
  }
  const belowMoq: [PlanLine[], string][] = [
    [withQty(moqC - 1), `Mega-Trade ${moqC - 1} < MOQ ${moqC}`],
    [plan.map((p) => (p.rfqLineId === l1.id && p.sellerId === AGRO_POL ? { ...p, quantity: moqA - 1 } : p)), `Agro-Pol ${moqA - 1} < MOQ ${moqA}`],
  ];
  for (const [rejectedPlan, why] of belowMoq) {
    const rejected = await api<{ code: string; detail: string }>(request, b, 'POST', `/api/v1/rfq/${rfqId}/award`, { rfqId, mode: 'PerItem', plan: rejectedPlan });
    expect(rejected.status, `${why}: ${rejected.text.slice(0, 300)}`).toBe(422);
    expect(rejected.body.code, why).toBe('OFFER_QTY_RULE');
    expect(rejected.body.detail).toContain('MOQ');
  }
  expect((await apiOk<BuyerRfq>(request, b, 'GET', `/api/v1/rfq/${rfqId}`)).status, 'nothing awarded by a rejected plan').toBe('CLOSED');

  // Checkpoint 2 — re-quote of only the awarded lines: one future order (= delivery) per seller.
  const requote = await apiOk<RequoteRow[]>(request, b, 'POST', `/api/v1/rfq/${rfqId}/award/quote`, { plan });
  expect(requote.map((r) => [r.sellerId, r.linesCount]).sort()).toEqual([[AGRO_POL, 3], [MEGA_TRADE, 1]].sort());
  for (const row of requote) expect(Number(row.current), `fresh delivery quote of ${row.sellerId}`).toBeGreaterThan(0);

  // Checkpoint 3 — the split is built in the award screen (SCR-120), no saved plan (PATCH /evaluation) behind it.
  await page.goto(`/buyer/requests/${rfqId}/award`);
  const FILM_ITEM = 'Folia stretch';
  const qtyInput = (item: string, seller: string) => page.getByRole('spinbutton', { name: new RegExp(`^Ilość — ${item}.*, ${seller}`) });
  const addButton = (item: string) => page.getByRole('button', { name: new RegExp(`^Dodaj sprzedawcę do pozycji „${item}`) });
  const removeButton = (item: string, seller: string) => page.getByRole('button', { name: new RegExp(`^Usuń ${seller}.* z pozycji „${item}`) });
  const addSeller = async (item: string, seller: string) => {
    await addButton(item).click();
    await page.getByRole('menuitem', { name: new RegExp(seller) }).click();
    await expect(qtyInput(item, seller)).toBeVisible();
  };
  /** Makes the line hold exactly this seller's entry with this quantity (adds it from the menu when missing). */
  const allocate = async (item: string, seller: string, quantity: number) => {
    if (!(await qtyInput(item, seller).count())) await addSeller(item, seller);
    await qtyInput(item, seller).fill(String(quantity));
  };
  const drop = async (item: string, seller: string) => {
    if (await removeButton(item, seller).count()) await removeButton(item, seller).click();
    await expect(qtyInput(item, seller)).toHaveCount(0);
  };
  await expect(addButton('Taśma pakowa')).toBeVisible(AFTER_RELOAD);
  // whatever the screen proposes (no whole bid covers all lines here), the buyer sets the lines one by one
  await drop(FILM_ITEM, 'Mega-Trade');
  await allocate(FILM_ITEM, 'Agro-Pol', A_L1);
  await drop('Taśma pakowa', 'Mega-Trade');
  await allocate('Taśma pakowa', 'Agro-Pol', 100);
  await allocate('Rękawice nitrylowe', 'Agro-Pol', 10);
  const l1Block = page.locator(`[data-line-id="${l1.id}"]`);
  const l1Sum = l1Block.locator('[data-slot="award-line-sum"]');
  await expect(l1Sum).toHaveText(new RegExp(`Przydzielono ${A_L1}\\sszt\\. z ${L1_QTY}\\sszt\\.`));

  // add Mega-Trade's bid to L1: the rest of the line (60 − 40 = 20) is prefilled; remove it and add it again
  await addSeller(FILM_ITEM, 'Mega-Trade');
  await expect(qtyInput(FILM_ITEM, 'Mega-Trade')).toHaveValue(String(C_L1));
  await expect(l1Sum).toHaveText(new RegExp(`Przydzielono ${L1_QTY}\\sszt\\. z ${L1_QTY}\\sszt\\.`));
  await expect(page.getByText('Przyszłe zamówienia (2)').first()).toBeVisible();
  await removeButton(FILM_ITEM, 'Mega-Trade').click();
  await expect(qtyInput(FILM_ITEM, 'Mega-Trade')).toHaveCount(0);
  await expect(l1Sum).toHaveText(new RegExp(`Przydzielono ${A_L1}\\sszt\\. z ${L1_QTY}`));
  await addSeller(FILM_ITEM, 'Mega-Trade');

  // inline I11: above the bid (24) and the line (Σ 70 > 60), then below Mega-Trade's MOQ — "Przydziel" sends nothing
  const awardPosts: string[] = [];
  page.on('request', (r) => {
    if (r.method() === 'POST' && r.url().endsWith(`/api/v1/rfq/${rfqId}/award`)) awardPosts.push(r.url());
  });
  await qtyInput(FILM_ITEM, 'Mega-Trade').fill('30');
  await expect(l1Block.getByRole('alert')).toHaveText(new RegExp(`Oferta obejmuje maks\\. ${C_BID}\\sszt\\.`));
  await expect(l1Sum).toHaveText(new RegExp(`Przydzielono 70\\sszt\\. z ${L1_QTY}\\sszt\\. — Suma przekracza ilość z zapytania o 10\\sszt\\.`));
  await qtyInput(FILM_ITEM, 'Mega-Trade').fill(String(moqC - 1));
  await expect(l1Block.getByRole('alert')).toHaveText(new RegExp(`Poniżej minimum zamówienia oferty \\(MOQ ${moqC}\\sszt\\.\\)`));
  await page.getByRole('button', { name: 'Przydziel', exact: true }).click();
  await expect(page.getByText('Poniżej minimum zamówienia (422 OFFER_QTY_RULE)')).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-moq.png', fullPage: true });
  await qtyInput(FILM_ITEM, 'Mega-Trade').fill(String(C_L1));
  await expect(l1Block.getByRole('alert')).toHaveCount(0);
  await expect(l1Sum).toHaveText(new RegExp(`Przydzielono ${L1_QTY}\\sszt\\. z ${L1_QTY}\\sszt\\.`));
  expect(awardPosts, 'an I11 error blocks the award in the browser').toEqual([]);

  // L3 (descriptive) mapped to the product of Agro-Pol's substitute (the suggestion of the FREE_TEXT_UNMAPPED alert)
  await page.getByRole('button', { name: 'Wybierz produkt', exact: true }).click();
  await expect(page.getByText('Przypisz pozycję opisową do produktu')).toHaveCount(0);
  await expect(page.getByText('Przyszłe zamówienia (2)').first()).toBeVisible();

  // DLG-116 re-quote accepted, DLG-117 confirms two orders.
  await page.getByRole('button', { name: 'Odśwież wycenę dostawy' }).click();
  const requoteDialog = page.getByRole('dialog');
  await expect(requoteDialog.getByText('Nowa wycena dostawy')).toBeVisible();
  const accepted = page.waitForResponse((r) => r.url().endsWith(`/api/v1/rfq/${rfqId}/award/quote/accept`) && r.request().method() === 'POST');
  await requoteDialog.getByRole('button', { name: 'Akceptuj' }).click();
  expect((await accepted).status(), 'POST /award/quote/accept').toBeLessThan(300);
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-award.png', fullPage: true });
  await page.getByRole('button', { name: 'Przydziel', exact: true }).click();
  const confirm = page.getByRole('dialog');
  await expect(confirm.getByText('Zostaną utworzone 2 zamówienia', { exact: false })).toBeVisible();
  const awardCall = page.waitForResponse((r) => r.url().endsWith(`/api/v1/rfq/${rfqId}/award`) && r.request().method() === 'POST');
  await confirm.getByRole('button', { name: 'Przydziel i utwórz zamówienia' }).click();
  const awardRes = await awardCall;
  expect(awardRes.status(), 'POST /rfq/{id}/award').toBe(200);
  const awarded = (await awardRes.json()) as { rfq: BuyerRfq; orders: AwardOrder[] };
  const sent = JSON.parse(awardRes.request().postData() ?? '{}') as { plan: PlanLine[] };
  expect(sent.plan.map((p) => [p.rfqLineId, p.sellerId, p.quantity, p.mappedProductId]).sort(), 'the plan built in the UI').toEqual(
    plan.map((p) => [p.rfqLineId, p.sellerId, p.quantity, p.mappedProductId]).sort()
  );
  expect(awarded.rfq.status).toBe('AWARDED');
  expect(awarded.rfq.award?.mode).toBe('PerItem');
  expect(awarded.orders.map((o) => o.seller.id).sort(), 'two awards: one per seller').toEqual([AGRO_POL, MEGA_TRADE].sort());

  // Checkpoint 4 — line and bid statuses (flow 43 §3).
  b = await apiLogin(request, BUYER);
  const after = await apiOk<BuyerRfq>(request, b, 'GET', `/api/v1/rfq/${rfqId}`);
  expect(after.lines.map((l) => [l.id, l.awardStatus, Number(l.awardedQuantity)])).toEqual([
    [l1.id, 'AWARDED', L1_QTY],
    [l2.id, 'AWARDED', 100],
    [l3.id, 'AWARDED', 10],
  ]);
  const bidStatus = (seller: string) => after.bids.find((x) => x.sellerId === seller)?.status;
  expect(bidStatus(AGRO_POL)).toBe('ACCEPTED');
  expect(bidStatus(MEGA_TRADE), 'Mega-Trade won part of L1 only').toBe('PARTIALLY_ACCEPTED');

  // Checkpoint 5 — two RfqAwarded → orders creates two orders (source RFQ), linked back to the awards.
  const orders = await poll(
    async () => {
      const r = await api<AwardOrder[]>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/rfq/${rfqId}/award/orders`);
      return r.status === 200 && r.body.length === 2 && r.body.every((o) => o.number) ? r.body : null;
    },
    'two orders created from the split award (2 × RfqAwarded → orders)',
    120_000
  );
  createdOrders.push(...orders.map((o) => o.id));
  const linked = await poll(
    async () => {
      const r = await api<BuyerRfq>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/rfq/${rfqId}`);
      const ids = r.body.award?.orderIds ?? [];
      return r.status === 200 && ids.length === 2 && orders.every((o) => ids.includes(o.id)) ? r.body : null;
    },
    'both awards ORDER_CREATED (OrderSubmitted{rfqAwardId} → rfq)',
    90_000
  );
  expect(linked.award!.orderIds).toHaveLength(2);

  const expected: Record<string, Record<string, [number, number]>> = {
    [AGRO_POL]: { [FILM]: [A_L1, 29.4], [TAPE]: [100, 5.2], [GLOVES]: [10, 24.9] },
    [MEGA_TRADE]: { [FILM]: [C_L1, 28.9] },
  };
  let filmTotal = 0;
  for (const ref of orders) {
    const order = await poll(
      async () => {
        const r = await api<PurchaseOrder>(request, await apiLogin(request, BUYER), 'GET', `/api/v1/orders/${ref.id}`);
        if (r.status !== 200) return null;
        // the ordinary saga: reservation (FEFO) → AWAITING_PAYMENT with invoices; RiskPolicy may hold it in DRAFT
        return (r.body.status === 'AWAITING_PAYMENT' && r.body.invoices.length > 0) || (r.body.status === 'DRAFT' && r.body.riskReview) ? r.body : null;
      },
      `order ${ref.number} through the saga`,
      120_000
    );
    if (order.status === 'DRAFT') test.info().annotations.push({ type: 'risk', description: `${order.number}: held by RiskPolicy (DRAFT, riskReview) — buyer at a risk limit on the shared stand` });
    const want = expected[order.seller.id]!;
    expect(Object.fromEntries(order.lines.map((l) => [l.masterProductId, [Number(l.quantity), Number(l.unitPrice)]])), `lines of ${order.number}`).toEqual(want);
    expect(order.lines.every((l) => l.priceSource === 'przetarg'), 'priced by the tender (source RFQ)').toBe(true);
    filmTotal += Number(order.lines.find((l) => l.masterProductId === FILM)?.quantity ?? 0);
  }
  expect(filmTotal, `L1 across both orders = ${A_L1} + ${C_L1}`).toBe(L1_QTY);

  await page.goto(`/buyer/requests/${rfqId}/result`);
  for (const o of orders) await expect(page.getByText(o.number).first()).toBeVisible(AFTER_RELOAD);
  await page.screenshot({ path: '../docs/superpowers/w2-screens/e2e10-split-result.png', fullPage: true });

  const grown = dltGrowth(dltBefore, await dltTotals(request));
  expect(Object.fromEntries(Object.entries(grown).filter(([k]) => RFQ_DLT.includes(k))), 'no rfq ↔ orders record in *.DLT').toEqual({});
  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
