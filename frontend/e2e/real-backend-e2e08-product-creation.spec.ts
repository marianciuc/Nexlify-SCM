import { expect, test } from '@playwright/test';

import {
  AFTER_RELOAD,
  api,
  apiOk,
  poll,
  realBackendOnly,
  session as apiLogin,
  ssoLogin,
  track5xx,
} from './real-backend-helpers';

/**
 * E2E-04 "product creation" (vault note 16 §3 ed. 2, flow 47 §E2E-04) against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e08-product-creation.spec.ts
 *
 *  1. Mega-Trade's sales manager proposes a product the master catalogue does not have (new GTIN, no close name) with
 *     an offer and a price → outcome PROVISIONAL_CREATED: a PROVISIONAL master product and an ACTIVE offer;
 *  2. the warehouse operator receives stock with a PZ into KRK1 → the offer has stock (activation for buyers);
 *  3. the buyer opens the product card in the UI: the "Produkt w weryfikacji" notice (PROVISIONAL) and the offer of
 *     Mega-Trade → adds it to the cart;
 *  4. the catalogue moderator links the proposal with the reference card "Folia bąbelkowa 1 m × 100 m" → the provisional
 *     card is MERGED into it, the offer moves to the reference card;
 *  5. the buyer's old link answers "301": the API serves the card as MERGED + `mergedIntoId`, the SPA replaces the URL
 *     with the reference card and shows the merge notice; the cart line's offer now belongs to the reference card and
 *     still quotes at checkout.
 * Cleanup: the offer is archived (no delete API), so the next run can link onto the reference card again.
 */
realBackendOnly();

const RUN = Date.now().toString(36).toUpperCase();
const SELLER = 'sales@megatrade.pl';
const SELLER_ID = '00000000-0000-0000-0000-000000000030';
const SELLER_WAREHOUSE = 'warehouse@megatrade.pl';
const KRK1 = '10000000-0000-0000-0000-000000000005'; // Mega-Trade, Kraków
const BUYER = 'purchaser@baltyk.pl';
const LOCATION = '20000000-0000-0000-0000-000000001008'; // Hurtownia Bałtyk, Oddział Katowice
const MODERATOR = 'catalog@nexlify.pl'; // CATALOG_MODERATOR
const REFERENCE = '20000000-0000-0000-0000-000000000009'; // "Folia bąbelkowa 1 m × 100 m" — no seller offers it in the seed
const NAME = `Osłona transportowa Bubble-Pro ${RUN}`;
const SCREENS = '../docs/superpowers/w2-screens';

/** A valid EAN-13 in the Polish 590 prefix, unique per run. */
function gtin(): string {
  const body = `590${String(Date.now()).slice(-9)}`;
  const sum = [...body].reduce((s, d, i) => s + Number(d) * (i % 2 === 0 ? 1 : 3), 0);
  return body + ((10 - (sum % 10)) % 10);
}
const GTIN = gtin();

interface Submit { outcome: string; proposalId: string; offerId: string; receiptDraft: string | null }
interface Master { id: string; name: string; status: string; mergedIntoId?: string | null; offers: { id: string; masterProductId: string; seller: { id: string; name: string }; status: string; stock: number }[] }

let proposalId: string | null = null;
let offerId: string | null = null;
let linked = false;

test.afterAll(async ({ request }) => {
  if (offerId) await api(request, await apiLogin(request, SELLER), 'POST', `/api/v1/seller/offers/${offerId}/archive`);
  if (proposalId && !linked) {
    await api(request, await apiLogin(request, MODERATOR), 'POST', `/api/v1/catalog/proposals/${proposalId}/reject`, { reason: 'OTHER', comment: 'E2E-04 cleanup' });
  }
});

test('E2E-04: proposal → PROVISIONAL → offer + PZ → buyer sees "w weryfikacji" and adds to cart → moderator links → 301 to the reference card', async ({ page, request }) => {
  test.setTimeout(300_000);
  const failures = track5xx(page);

  // --- 1. Seller proposal of a product the catalogue does not have -------------------------------------------------
  const seller = await apiLogin(request, SELLER);
  const search = await apiOk<{ exact: unknown; similar: { product: { id: string }; similarity: number }[] }>(request, seller, 'GET', `/api/v1/catalog/master/search?gtin=${GTIN}&q=${encodeURIComponent(NAME)}`);
  expect(search.exact, 'GTIN unknown to the master catalogue').toBeFalsy();
  const submitted = await api<Submit & { code?: string }>(request, seller, 'POST', '/api/v1/catalog/proposals', {
    mode: 'proposal',
    masterProduct: null,
    product: {
      name: NAME,
      brand: 'Bubble-Pro',
      gtin: GTIN,
      category: 'Opakowania › Folie',
      unit: 'szt.',
      attributes: { capacity: '', ph: '', adrClass: 'none', sds: 'attached' },
      grossWeightKg: '4,8',
      dimensionsMm: '1000 × 300 × 300',
      perPallet: 40,
      photos: [{ id: 'ph-1', name: 'front.jpg', size: 524_288 }],
    },
    offer: { sku: `MT-E2E04-${RUN}`, batchPolicy: 'FIFO', moq: 1, multiple: 1, warehouseId: KRK1 },
    price: { mode: 'manual', netPrice: '89.90', unitCost: '61.00', markupPct: '', tiers: [{ minQty: 1, unitPrice: '89.90' }, { minQty: 10, unitPrice: '84.50' }] },
    stock: { later: true, warehouseId: '', quantity: 0, batch: '', expiry: '', location: '' },
    bestSimilarity: Math.max(0, ...search.similar.map((s) => s.similarity)),
  });
  expect(submitted.status, submitted.text).toBe(201);
  proposalId = submitted.body.proposalId;
  offerId = submitted.body.offerId;
  expect(submitted.body.outcome, 'no close match → provisional card on sale').toBe('PROVISIONAL_CREATED');
  type Mine = { id: string; status: string; expiresAt: string | null };
  const mine = (await apiOk<Mine[]>(request, seller, 'GET', '/api/v1/catalog/proposals/mine')).find((p) => p.id === proposalId)!;
  expect(mine.status).toBe('PROVISIONAL_CREATED');
  expect(mine.expiresAt, 'a provisional card expires unless moderated').toBeTruthy();

  const buyer = await apiLogin(request, BUYER);
  const [offer] = await apiOk<Master['offers']>(request, buyer, 'GET', `/api/v1/catalog/offers?ids=${offerId}`);
  expect(offer, 'offer visible in the buyer catalogue').toBeTruthy();
  const provisionalId = offer!.masterProductId;
  expect(provisionalId).not.toBe(REFERENCE);
  const card = await apiOk<Master>(request, buyer, 'GET', `/api/v1/catalog/master-products/${provisionalId}`);
  expect(card.status).toBe('PROVISIONAL');
  expect(card.name).toBe(NAME);

  // --- 2. PZ: stock for the offer -------------------------------------------------------------------------------
  const wh = await apiLogin(request, SELLER_WAREHOUSE);
  const day = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(new Date());
  const pz = await apiOk<{ number: string; status: string }>(request, wh, 'POST', '/api/v1/inventory/documents', {
    type: 'PZ',
    warehouseCode: 'KRK1',
    supplierName: 'Bubble-Pro sp. z o.o.',
    supplierDocNo: `FV/E2E04/${RUN}`,
    date: day,
    note: `E2E-04 ${RUN}: first receipt of a provisional product`,
    lines: [{ id: 'l1', productName: NAME, gtin: GTIN, batchNo: `BP-${RUN}`, quantity: 40, price: '61.00', weightKgPerUnit: 4.8 }],
    costs: [],
  });
  expect(pz.status).toBe('POSTED');
  await poll(async () => {
    const o = (await apiOk<Master['offers']>(request, buyer, 'GET', `/api/v1/catalog/offers?ids=${offerId}`))[0];
    return o && o.stock >= 40 ? o : null;
  }, `offer ${offerId} has the PZ stock`, 30_000);
  test.info().annotations.push({ type: 'pz', description: `${pz.number}: 40 × ${NAME} into KRK1` });

  // --- 3. Buyer UI: provisional card, add to cart ---------------------------------------------------------------
  await ssoLogin(page, BUYER);
  await page.goto(`/buyer/catalog/${provisionalId}`);
  await expect(page.getByRole('heading', { name: NAME })).toBeVisible(AFTER_RELOAD);
  await expect(page.getByText('Produkt w weryfikacji')).toBeVisible();
  await page.screenshot({ path: `${SCREENS}/e2e08-01-provisional-card.png`, fullPage: true });
  await page.getByRole('button', { name: 'Dodaj do koszyka', exact: true }).first().click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Dodaj do koszyka', exact: true }).click();
  await expect(dialog).toBeHidden();
  type CartState = { state: { items: { offerId: string; masterProductId: string; productName: string; quantity: number }[] } };
  const cartLine = async () =>
    ((JSON.parse((await page.evaluate(() => window.localStorage.getItem('nexlify-buyer-cart'))) ?? '{"state":{"items":[]}}') as CartState).state.items).find((i) => i.offerId === offerId);
  const inCart = await cartLine();
  expect(inCart, 'cart line of the provisional offer').toBeTruthy();
  expect(inCart!.masterProductId).toBe(provisionalId);

  // --- 4. Moderator links the proposal with the reference card (merge) -------------------------------------------
  const moderator = await apiLogin(request, MODERATOR);
  const queue = await apiOk<{ id: string; status: string }[]>(request, moderator, 'GET', '/api/v1/catalog/proposals');
  expect(queue.find((p) => p.id === proposalId)?.status, 'proposal in the moderation queue').toBe('PROVISIONAL_CREATED');
  const decided = await apiOk<{ status: string; resolution: { linkedProductId: string } }>(request, moderator, 'POST', `/api/v1/catalog/proposals/${proposalId}/link`, { masterProductId: REFERENCE });
  linked = true;
  expect(decided.status).toBe('LINKED');
  expect(decided.resolution.linkedProductId).toBe(REFERENCE);

  // --- 5. "301": API + SPA redirect; the cart line follows the offer onto the reference card ---------------------
  const merged = await apiOk<Master>(request, buyer, 'GET', `/api/v1/catalog/master-products/${provisionalId}`);
  expect(merged.status).toBe('MERGED');
  expect(merged.mergedIntoId).toBe(REFERENCE);
  const moved = (await apiOk<Master['offers']>(request, buyer, 'GET', `/api/v1/catalog/offers?ids=${offerId}`))[0]!;
  expect(moved.masterProductId, 'offer re-pointed to the reference card').toBe(REFERENCE);
  const reference = await apiOk<Master>(request, buyer, 'GET', `/api/v1/catalog/master-products/${REFERENCE}`);
  expect(reference.offers.some((o) => o.id === offerId && o.seller.id === SELLER_ID), 'reference card lists the moved offer').toBe(true);

  await page.goto(`/buyer/catalog/${provisionalId}`);
  await page.waitForURL(new RegExp(`/buyer/catalog/${REFERENCE}(\\?|$)`), { timeout: 30_000 });
  await expect(page.getByText('Produkt został scalony')).toBeVisible(AFTER_RELOAD);
  await expect(page.getByRole('heading', { name: reference.name })).toBeVisible();
  await page.screenshot({ path: `${SCREENS}/e2e08-02-merged-redirect.png`, fullPage: true });
  test.info().annotations.push({
    type: 'deviation',
    description: 'flow 47 "301": the SPA has no HTTP 301 — the API serves the card as MERGED + mergedIntoId and the router replaces the URL (S2); both are asserted',
  });

  const line = await cartLine();
  expect(line, 'cart line kept after the merge').toBeTruthy();
  const quote = await api<{ quotes: { sellerId: string }[] }>(request, await apiLogin(request, BUYER), 'POST', '/api/v1/checkout/quote', {
    lines: [{ offerId: line!.offerId, quantity: line!.quantity }],
    locationId: LOCATION,
  });
  expect(quote.status, `cart line still quotes at checkout: ${quote.text.slice(0, 300)}`).toBe(200);
  expect(quote.body.quotes.map((q) => q.sellerId)).toEqual([SELLER_ID]);
  await page.goto('/buyer/cart');
  await expect(page.getByText(/1 pozycj/)).toBeVisible(AFTER_RELOAD);

  expect(failures, 'no 5xx from the gateway').toEqual([]);
});
