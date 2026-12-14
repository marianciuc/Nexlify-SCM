import { expect, test, type Page } from '@playwright/test';

import {
  content,
  expectSameDocument,
  menuLink,
  navigate,
  openRow,
  row,
  startDemo,
  switchPersona,
  takePhoto,
  uploadPdf,
} from './helpers';

/**
 * Prototype flows (vault 80-Design/84 §3, Figma page "Prototype") end to end in fixture mode
 * (`VITE_FIXTURES=true`), Polish UI. Each test is one browser context: personas switch through the DemoRoleBar
 * and screens open with client-side navigation, so the in-memory fixture store carries state across roles.
 *
 * Cross-role hand-offs (OrderPaid → warehouse, ShipmentReady → planner pool, TripsApproved → driver, pickup / PoD →
 * buyer order, ProductProposed ↔ moderation) run through `src/api/fixture-bridge.ts`; the focused hand-off tests are at
 * the bottom.
 */

// Multi-persona flows with simulated fixture latency: well above the 30 s default.
test.describe.configure({ timeout: 120_000 });

const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
/** The next purchase-order number in the fixtures — the demo order of the Figma prototype. */
const NEW_ORDER = 'ZAM/2026/11/0142';
const NEW_ORDER_PATH = `/buyer/orders/${encodeURIComponent(NEW_ORDER)}`;

// ---------- shared steps ----------

/** SCR-102 → DLG-101 → SCR-104: 400 szt. of stretch film (MOQ tier 17,20 zł) in the cart. */
async function addFoliaToCart(page: Page): Promise<void> {
  await page.getByRole('button', { name: `Dodaj do koszyka — ${FOLIA}` }).click();
  const dialog = page.getByRole('dialog', { name: 'Dodaj do koszyka' });
  await expect(dialog.getByRole('spinbutton', { name: 'Ilość (szt.)' })).toHaveValue('400');
  await expect(dialog).toContainText('6 880,00 zł');
  await dialog.getByRole('button', { name: 'Dodaj do koszyka' }).click();
  await expect(page.getByRole('link', { name: 'Koszyk (1)' })).toBeVisible();
}

/** SCR-105 Złóż zamówienia → SCR-106: one order for ChemPol. */
async function placeOrder(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Złóż zamówienia' }).click();
  await expect(page.getByRole('heading', { name: 'Zamówienia złożone', level: 1 })).toBeVisible();
  await expect(row(page, NEW_ORDER)).toContainText('ChemPol S.A.');
}

/** Buyer checkout of the demo order; `scenario` is the fixture scenario of the checkout screen (PF-09). */
async function buyerCheckout(page: Page, scenario?: 'riskReview'): Promise<void> {
  await addFoliaToCart(page);
  if (scenario) {
    await navigate(page, `/buyer/checkout?scenario=${scenario}`);
  } else {
    await page.getByRole('link', { name: 'Koszyk (1)' }).click();
    await expect(row(page.getByRole('table', { name: 'ChemPol S.A.' }), FOLIA)).toContainText('6 880,00 zł');
    await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
  }
  await expect(page.getByRole('heading', { name: 'Zamówienie', level: 1 })).toBeVisible();
  await placeOrder(page);
}

/** SCR-106 → DLG-108 → SCR-111 Stripe (test) → SCR-112 → SCR-108: the demo order paid in full. */
async function payDemoOrder(page: Page, total: string): Promise<void> {
  await expect(row(page, NEW_ORDER)).toContainText('Zarezerwowane');
  await page.getByRole('button', { name: 'Opłać teraz' }).click();
  const pay = page.getByRole('dialog', { name: 'Opłać zamówienie' });
  await expect(pay.getByRole('radio', { name: new RegExp(`^Całość ${total}`) })).toBeChecked();
  await pay.getByRole('button', { name: 'Przejdź do płatności' }).click();
  const stripe = page.getByRole('form', { name: 'Płatność Stripe (tryb testowy)' });
  await expect(stripe).toContainText(NEW_ORDER);
  await stripe.getByRole('button', { name: 'Zapłać', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Płatność przyjęta', level: 1 })).toBeVisible({ timeout: 15_000 });
  await expect(content(page)).toContainText('Opłacona');
  await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
  await expect(page.getByRole('heading', { name: NEW_ORDER, level: 1 })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Zamówienie opłacone' })).toBeVisible();
}

/** WOP · SCR-316 → SCR-317 → DLG-314: the paid order (1 line, 400 szt.) picked, packed on one HU, ready for planning. */
async function fulfilDemoOrder(page: Page): Promise<void> {
  await switchPersona(page, 'Magazyn');
  await menuLink(page, 'Wydania WZ').click();
  await expect(page.getByRole('heading', { name: 'Do realizacji', level: 1 })).toBeVisible();
  const queue = page.getByRole('table', { name: 'Zamówienia do realizacji' });
  await expect(row(queue, NEW_ORDER)).toContainText('1 · 400 szt.');
  await openRow(queue, NEW_ORDER);
  await expect(page.getByRole('heading', { name: `Kompletacja ${NEW_ORDER}`, level: 1 })).toBeVisible();
  await expect(row(page.getByRole('table', { name: 'Lista kompletacyjna' }), FOLIA)).toContainText('F-2611-07');
  await expect(page.getByRole('button', { name: 'Gotowe do odbioru' })).toBeDisabled();
  await page.getByRole('button', { name: 'Potwierdź pobranie (skan)' }).click();
  const pickDialog = page.getByRole('dialog', { name: 'Potwierdź pobranie' });
  const pickButtons = pickDialog.getByRole('button', { name: 'Pobierz' });
  await expect(pickButtons).toHaveCount(1);
  await pickButtons.first().click();
  await expect(pickButtons).toHaveCount(0);
  await expect(pickDialog).toContainText('Wszystkie pozycje pobrane.');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('complementary', { name: 'Podsumowanie' })).toContainText('1 z 1 pobrane');
  await page.getByRole('button', { name: 'Utwórz jednostkę (HU)' }).click();
  await expect(page.getByRole('table', { name: 'Jednostki (HU)' })).toContainText('Paleta EUR');
  await page.getByRole('button', { name: 'Gotowe do odbioru' }).click();
  await page
    .getByRole('dialog', { name: 'Potwierdzić gotowość do odbioru?' })
    .getByRole('button', { name: 'Potwierdź', exact: true })
    .click();
  await expect(page.getByRole('status').filter({ hasText: 'READY_FOR_PLANNING' })).toBeVisible();
  await page.getByRole('link', { name: 'Do realizacji' }).click();
  await page.getByRole('tab', { name: /^Gotowe/ }).click();
  await expect(row(page.getByRole('table', { name: 'Zamówienia do realizacji' }), NEW_ORDER)).toContainText(
    'Gotowe do planowania'
  );
}

/** PLN · SCR-402 → SCR-403 → DLG-403: the order's shipment DST/2026/11/0087 is in the pool and rides on TR-0412. */
async function planDemoOrder(page: Page): Promise<void> {
  await switchPersona(page, 'Logistyka');
  await expect(page.getByRole('heading', { name: 'Planowanie tras', level: 1 })).toBeVisible();
  await expect(row(page, 'DST/2026/11/0087')).toContainText('ChemPol S.A. → Hurtownia Bracia Nowak');
  await page.getByRole('button', { name: 'Uruchom planowanie' }).click();
  await expect(page.getByRole('heading', { name: /^Wynik planowania #\d+$/, level: 1 })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Zatwierdź plan' })).toBeVisible({ timeout: 30_000 });
  await expect(page.getByRole('list', { name: 'Kursy planu' })).toContainText('TR-0412');
  await page.getByRole('button', { name: 'Zatwierdź plan' }).click();
  const approvePlan = page.getByRole('dialog', { name: /^Zatwierdzić plan #\d+\?$/ });
  await expect(approvePlan).toContainText('Powstaną 4 kursy');
  await approvePlan.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Plan zatwierdzony' })).toBeVisible();
}

/** DRV · SCR-501 → SCR-502: start TR-0412 and finish the pickup at ChemPol SZC1 (scan, seal). */
async function driverPickup(page: Page): Promise<void> {
  await switchPersona(page, 'Kierowca');
  await expect(page.getByRole('heading', { name: 'Kurs TR-0412', level: 1 })).toBeVisible();
  const stops = page.getByRole('region', { name: 'Przystanki' });
  await expect(stops).toContainText('0 z 5 ukończonych');
  await page.getByRole('button', { name: 'Rozpocznij kurs' }).click();
  await page.getByRole('dialog', { name: 'Rozpocznij kurs' }).getByRole('button', { name: 'Rozpocznij', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Odbiór · SZC1', level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Jestem na miejscu' }).click();
  await page.getByRole('button', { name: 'Skanuj HU' }).click();
  // The scanner progress bar has no aria-valuenow (see report) — the header subtitle carries the count.
  const scanned = page.getByRole('banner');
  await expect(scanned).toContainText('Odbiór · SZC1 · 7 z 9');
  await page.getByRole('button', { name: 'Symuluj skan (demo)' }).click();
  await expect(scanned).toContainText('Odbiór · SZC1 · 8 z 9');
  await page.getByRole('button', { name: 'Symuluj skan (demo)' }).click();
  await expect(scanned).toContainText('Odbiór · SZC1 · 9 z 9');
  await page.getByRole('button', { name: 'Gotowe', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Zeskanowano 9 z 9' })).toBeVisible();
  await page.getByRole('button', { name: 'Numer plomby' }).click();
  const seal = page.getByRole('dialog', { name: 'Plomba' });
  await takePhoto(page, seal);
  await seal.getByRole('button', { name: 'Zapisz plombę' }).click();
  await expect(page.getByRole('button', { name: 'Numer plomby' })).toContainText('PL-2026-118842');
  await page.getByRole('button', { name: 'Zakończ odbiór' }).click();
  await expect(stops).toContainText('1 z 5 ukończonych');
  await expect(stops.getByRole('button', { name: /^Przystanek 1 .*Załadowano/ })).toBeVisible();
}

/** DRV · SCR-501 → SCR-504 → SCR-505: unload at Hurtownia Bracia Nowak and confirm the delivery (PoD). */
async function driverDeliverToBuyer(page: Page): Promise<void> {
  const stops = page.getByRole('region', { name: 'Przystanki' });
  const scanned = page.getByRole('banner');
  await stops.getByRole('button', { name: /^Przystanek 3 Hurtownia Bracia Nowak/ }).click();
  await expect(page.getByRole('heading', { name: 'Dostawa · Hurtownia Bracia Nowak', level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Jestem na miejscu' }).click();
  await page.getByRole('button', { name: 'Skanuj HU' }).click();
  await expect(scanned).toContainText('0 z 2');
  await page.getByRole('button', { name: 'Symuluj skan (demo)' }).click();
  await expect(scanned).toContainText('1 z 2');
  await page.getByRole('button', { name: 'Symuluj skan (demo)' }).click();
  await expect(scanned).toContainText('2 z 2');
  await page.getByRole('button', { name: 'Gotowe', exact: true }).click();
  await page.getByRole('button', { name: 'Potwierdzenie doręczenia' }).click();
  await expect(page.getByRole('heading', { name: 'Potwierdzenie doręczenia', level: 1 })).toBeVisible();
  await page.getByRole('textbox', { name: 'Imię i nazwisko odbiorcy' }).fill('Jan Nowak');
  // Keyboard alternative of the signature pad (visible on focus).
  await page.getByRole('button', { name: 'Podpisz wpisanym imieniem' }).focus();
  await page.keyboard.press('Enter');
  await takePhoto(page, content(page));
  await page.getByRole('button', { name: 'Zatwierdź doręczenie' }).click();
  await expect(stops).toContainText('2 z 5 ukończonych');
  await expect(stops.getByRole('button', { name: /^Przystanek 3 Hurtownia Bracia Nowak.*Doręczone/ })).toBeVisible();
}

/** BUY · SCR-108: the demo order shows `status` (the status chip of the header). */
async function expectBuyerOrderStatus(page: Page, status: string): Promise<void> {
  await switchPersona(page, 'Zakupy');
  await navigate(page, NEW_ORDER_PATH);
  await expect(page.getByRole('heading', { name: NEW_ORDER, level: 1 })).toBeVisible();
  await expect(content(page).getByText(status, { exact: true }).first()).toBeVisible();
}

/** SAL · SCR-213: the demo order's stage in the seller's order list. */
async function expectSellerOrderStage(page: Page, stage: string): Promise<void> {
  await switchPersona(page, 'Sprzedaż');
  await menuLink(page, 'Zamówienia').click();
  await expect(row(page.getByRole('table', { name: 'Zamówienia sprzedaży' }), NEW_ORDER)).toContainText(stage);
}

// ---------- PF-01 ----------

test('PF-01 golden path: KYB approval → order → payment → fulfilment → planning → delivery → receipt', async ({ page }) => {
  test.setTimeout(240_000);

  // VER · SCR-711 → SCR-712 → DLG-712: approve the buyer company.
  await startDemo(page, 'Weryfikacja');
  await menuLink(page, 'Weryfikacja KYB').click();
  const kybTable = page.getByRole('table', { name: 'Wnioski o weryfikację firm' });
  await expect(row(kybTable, 'Hurtownia Bracia Nowak')).toContainText('W weryfikacji');
  await openRow(kybTable, 'Hurtownia Bracia Nowak');
  await expect(page.getByRole('heading', { name: 'Hurtownia Bracia Nowak sp. j.', level: 1 })).toBeVisible();
  await page.getByRole('button', { name: /^Zatwierdź/ }).click();
  const approveKyb = page.getByRole('dialog', { name: 'Zatwierdzić Hurtownia Bracia Nowak?' });
  await expect(approveKyb.getByRole('checkbox', { name: 'Zakupy (BUY)' })).toBeChecked();
  await approveKyb.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/verification$/);
  await expect(row(kybTable, 'Hurtownia Bracia Nowak')).toContainText('Zweryfikowana');

  // BUY · SCR-102 → DLG-101 → SCR-104 → SCR-105 (DLG-102) → SCR-106.
  await switchPersona(page, 'Zakupy');
  await expect(page.getByRole('heading', { name: 'Katalog produktów', level: 1 })).toBeVisible();
  await addFoliaToCart(page);
  await page.getByRole('link', { name: 'Koszyk (1)' }).click();
  await page.getByRole('button', { name: 'Przejdź do zamówienia' }).click();
  await page.getByRole('button', { name: 'Szczegóły kosztu dostawy' }).click();
  const deliveryCost = page.getByRole('dialog', { name: 'Koszt dostawy — szczegóły' });
  await expect(deliveryCost).toContainText('80,00 zł');
  await deliveryCost.getByRole('button', { name: 'Zamknij' }).click();
  await expect(page.getByRole('complementary', { name: 'Podsumowanie' })).toContainText('8 560,80 zł');
  await placeOrder(page);
  await expect(row(page, NEW_ORDER)).toContainText('Zarezerwowane');

  // DLG-108 → SCR-111 Stripe (test) → SCR-112 → SCR-108.
  await payDemoOrder(page, '8 560,80 zł');

  // SAL · OrderPaid → SCR-214: the seller sees the paid order with its FEFO reservation.
  await switchPersona(page, 'Sprzedaż');
  await menuLink(page, 'Zamówienia').click();
  const salesOrders = page.getByRole('table', { name: 'Zamówienia sprzedaży' });
  await expect(row(salesOrders, NEW_ORDER)).toContainText('Do kompletacji');
  await openRow(salesOrders, NEW_ORDER);
  await expect(page.getByRole('heading', { name: NEW_ORDER, level: 1 })).toBeVisible();
  await expect(row(page.getByRole('table', { name: 'Pozycje' }), FOLIA)).toContainText('F-2611-07 · 400');
  await expect(page.getByRole('link', { name: 'Realizuj (kompletacja)' })).toBeVisible();

  // WOP · SCR-316 → SCR-317 → DLG-314: the buyer's line (OrderPaid hand-off) picked, packed, ready for planning.
  await fulfilDemoOrder(page);
  await expectSellerOrderStage(page, 'Gotowe do odbioru');

  // PLN · ShipmentReady → SCR-402 → SCR-403 → DLG-403.
  await planDemoOrder(page);

  // DRV · TripsApproved → SCR-501 → SCR-502 (pickup) → SCR-501 → SCR-504 → SCR-505 (PoD).
  await driverPickup(page);
  await driverDeliverToBuyer(page);

  // BUY · ShipmentDelivered → SCR-108 → DLG-105: the PoD delivered the order, the buyer confirms the receipt.
  await expectBuyerOrderStatus(page, 'Doręczone');
  await expect(page.getByRole('button', { name: 'Symuluj następny etap' })).toHaveCount(0);
  const header = content(page);
  await page.getByRole('button', { name: 'Potwierdź odbiór' }).click();
  const receipt = page.getByRole('alertdialog', { name: `Potwierdzić odbiór ${NEW_ORDER}?` });
  await receipt.getByRole('button', { name: 'Potwierdzam odbiór' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Zamówienie zakończone' })).toBeVisible();
  await expect(header.getByText('Zakończone', { exact: true }).first()).toBeVisible();
  await expectSameDocument(page);
});

// ---------- PF-02 ----------

test('PF-02 RFQ: wizard → publish → seller bid → compare → counter → seller answer → award → order', async ({ page }) => {
  test.setTimeout(180_000);
  // No fake clock: buyer mutations mark the seller persona's cached screens stale (api/fixture-bridge).
  await startDemo(page, 'Zakupy');
  const title = 'Folia stretch — test e2e';

  // BUY · SCR-113 → SCR-114…117 → SCR-118.
  await navigate(page, '/buyer/requests');
  await page.getByRole('link', { name: 'Nowe zapytanie' }).click();
  await page.getByRole('textbox', { name: 'Nazwa zapytania (wymagane)' }).fill(title);
  await page.getByRole('button', { name: 'Termin składania ofert (wymagane)' }).click();
  const calendar = page.getByRole('dialog');
  await calendar.getByRole('button', { name: 'Przejdź do następnego miesiąca' }).click();
  await calendar.getByRole('gridcell').getByRole('button', { name: /, 15 / }).click();
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Dalej: pozycje' }).click();

  await page.getByRole('button', { name: 'Dodaj z katalogu' }).click();
  const fromCatalog = page.getByRole('dialog', { name: 'Dodaj z katalogu' });
  await fromCatalog.getByRole('option', { name: new RegExp(`^${FOLIA}`) }).click();
  await fromCatalog.getByRole('spinbutton', { name: 'Ilość (szt.)' }).fill('800');
  await fromCatalog.getByRole('textbox', { name: 'Cena docelowa netto' }).fill('17,00');
  await fromCatalog.getByRole('button', { name: 'Dodaj pozycję' }).click();
  await expect(row(page.getByRole('table', { name: 'Pozycje zapytania' }), FOLIA)).toContainText('800 szt.');
  await page.getByRole('button', { name: 'Dalej: sprzedawcy' }).click();
  await expect(row(page.getByRole('table', { name: 'Sprzedawcy' }), 'ChemPol S.A.')).toContainText('Z kategorii');
  await page.getByRole('button', { name: 'Dalej: podsumowanie' }).click();
  await expect(page.getByRole('heading', { name: 'Podsumowanie zapytania', level: 1 })).toBeVisible();
  await expect(content(page)).toContainText('13 600,00 zł');
  await page.getByRole('button', { name: 'Opublikuj zapytanie' }).click();
  await expect(page.getByRole('heading', { name: title, level: 1 })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Zapytanie opublikowane' })).toBeVisible();
  const rfqNumber = (await content(page).getByText(/ZO\/2026\/\d{2}\/\d{4}/).first().innerText()).match(
    /ZO\/2026\/\d{2}\/\d{4}/
  )![0];

  // SAL · RfqPublished → SCR-217 → SCR-218 → SCR-219 → SCR-220.
  await switchPersona(page, 'Sprzedaż');
  await menuLink(page, 'Przetargi').click();
  await openRow(page.getByRole('table', { name: 'Zapytania ofertowe dla mnie' }), title);
  await expect(page.getByRole('heading', { name: title, level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Złóż ofertę' }).click();
  await page.getByRole('textbox', { name: `Cena netto — ${FOLIA}` }).fill('16,90');
  await expect(page.getByRole('complementary', { name: 'Podsumowanie oferty' })).toContainText('13 904,00 zł');
  await page.getByRole('button', { name: 'Wyślij ofertę' }).click();
  const myBids = page.getByRole('table', { name: 'Moje oferty w zapytaniach' });
  await expect(row(myBids, title)).toContainText('Złożona');
  await expect(row(myBids, title)).toContainText('13 904,00 zł');

  // BUY · SCR-118 (demo: close bidding) → SCR-119 → DLG-115.
  await switchPersona(page, 'Zakupy');
  await navigate(page, '/buyer/requests');
  await openRow(page.getByRole('table', { name: 'Zapytania ofertowe' }), title);
  await page.getByRole('button', { name: 'Zakończ zbieranie ofert' }).click();
  await page.getByRole('button', { name: 'Porównaj oferty' }).click();
  await expect(page.getByRole('heading', { name: 'Porównanie ofert', level: 1 })).toBeVisible();
  const grid = page.getByRole('grid', { name: `Porównanie ofert — ${title}` });
  await expect(grid.getByRole('gridcell', { name: /^16,90 zł — najlepsza oferta w wierszu/ })).toBeVisible();
  await page.getByRole('button', { name: 'Kontrpropozycja' }).click();
  const counter = page.getByRole('dialog', { name: 'Kontrpropozycja dla ChemPol S.A.' });
  await counter.getByRole('textbox', { name: `Twoja cena — ${FOLIA}` }).fill('16,50');
  await counter.getByRole('button', { name: 'Wyślij kontrpropozycję' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Negocjacje z ChemPol S.A.' })).toContainText('16,50 zł');

  // SAL · CounterOffered → SCR-221 → SCR-220.
  await switchPersona(page, 'Sprzedaż');
  await navigate(page, '/supplier/bids');
  await expect(row(myBids, title)).toContainText('Kontrpropozycja');
  await page
    .getByRole('status')
    .filter({ hasText: 'Folia stretch: 16,50 zł zamiast 16,90 zł' })
    .getByRole('link', { name: 'Odpowiedz na kontrpropozycję' })
    .click();
  await expect(page.getByRole('heading', { name: 'Odpowiedź na kontrpropozycję', level: 1 })).toBeVisible();
  await expect(page.getByRole('combobox', { name: `Odpowiedź — ${FOLIA}` })).toContainText('Przyjmij');
  await page.getByRole('button', { name: 'Wyślij odpowiedź' }).click();
  await expect(row(myBids, title)).toContainText('13 584,00 zł');

  // BUY · SCR-119 → SCR-120 → DLG-117 → SCR-121 → SCR-108.
  await switchPersona(page, 'Zakupy');
  await navigate(page, '/buyer/requests');
  await openRow(page.getByRole('table', { name: 'Zapytania ofertowe' }), title);
  await expect(page.getByRole('region', { name: 'Oferty' }).getByRole('listitem').filter({ hasText: 'ChemPol S.A.' })).toContainText(
    'landed 13 584,00 zł'
  );
  await page.getByRole('button', { name: 'Porównaj oferty' }).click();
  await page.getByRole('button', { name: 'Przejdź do przydziału' }).click();
  await expect(page.getByRole('heading', { name: 'Przydział zapytania', level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Przydziel', exact: true }).click();
  const award = page.getByRole('dialog', { name: 'Potwierdź przydział' });
  await expect(row(award, 'ChemPol S.A.')).toContainText('16 708,32 zł');
  await award.getByRole('button', { name: 'Przydziel i utwórz zamówienia' }).click();
  await expect(page.getByRole('heading', { name: 'Przydział zakończony', level: 1 })).toBeVisible();
  await expect(content(page)).toContainText(rfqNumber);
  const awarded = page.getByRole('table', { name: 'Zamówienia z przydziału' });
  await expect(row(awarded, NEW_ORDER)).toContainText('Zarezerwowane');
  await row(awarded, NEW_ORDER).getByRole('cell').nth(1).click();
  await expect(page.getByRole('heading', { name: NEW_ORDER, level: 1 })).toBeVisible();
  await expect(content(page)).toContainText('16 708,32 zł');

  await navigate(page, '/buyer/orders');
  await expect(row(page.getByRole('table', { name: 'Lista zamówień' }), NEW_ORDER)).toContainText('ChemPol S.A.');
  await expectSameDocument(page);
});

// ---------- PF-03 ----------

/** SAL · SCR-202 → SCR-206 → SCR-208 (DRW-201) → SCR-209 → SCR-210 → SCR-211 → SCR-212: a new product proposal. */
async function submitProductProposal(page: Page, name: string): Promise<void> {
  await menuLink(page, 'Oferty').click();
  await page.getByRole('link', { name: 'Dodaj produkt' }).click();
  await page.getByRole('button', { name: 'Nie ma go w katalogu — zgłoś nowy' }).click();
  await expect(page.getByRole('heading', { name: 'Zgłoszenie nowego produktu', level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Podobne produkty' }).click();
  const similar = page.getByRole('dialog', { name: 'Podobne produkty' });
  await expect(similar.getByRole('heading', { name: 'Środek czyszczący ChemPol Pro 5 l' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(similar).toBeHidden();
  await page.getByRole('textbox', { name: 'Nazwa (wymagane)' }).fill(name);
  await page.getByRole('button', { name: 'Dalej: ceny' }).click();
  await expect(page.getByRole('heading', { name: 'Ceny', level: 1 })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Marża' })).toContainText('22,4 %');
  await page.getByRole('button', { name: 'Dalej: stany' }).click();
  // The warehouse list loads async; "Dalej" before that answers 422 WAREHOUSE_REQUIRED (see report).
  await expect(content(page).getByText(/utworzy szkic przyjęcia PZ\/SZC1/)).toBeVisible();
  await page.getByRole('button', { name: 'Dalej: podsumowanie' }).click();
  await expect(page.getByRole('heading', { name: 'Podsumowanie', level: 1 })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Produkt' })).toContainText(name);
  await page.getByRole('button', { name: 'Wyślij', exact: true }).click();

  await expect(page.getByRole('heading', { name: 'Zgłoszenia produktów', level: 1 })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Wysłano zgłoszenie' })).toContainText(name);
  await expect(row(page.getByRole('table', { name: 'Zgłoszenia produktów' }), name)).toContainText('Tymczasowy');
}


test.describe('PF-03 new product', () => {
  test('seller wizard → proposal is selling as provisional', async ({ page }) => {
    const name = 'ChemPol Odtłuszczacz e2e 20 l';
    await startDemo(page, 'Sprzedaż');

    await submitProductProposal(page, name);
    await expectSameDocument(page);
  });

  test('moderator approves a provisional product as new (seed PRP-2026-0187)', async ({ page }) => {
    await startDemo(page, 'Katalog');

    // SCR-701 → SCR-702 → DLG-701 → SCR-701.
    await menuLink(page, 'Moderacja katalogu').click();
    const queue = page.getByRole('table', { name: 'Zgłoszenia produktów do moderacji' });
    await expect(row(queue, 'ChemPol Odtłuszczacz przemysłowy Pro 10 l')).toContainText('Sprzedaż tymczasowa');
    await openRow(queue, 'ChemPol Odtłuszczacz przemysłowy Pro 10 l');
    await expect(page.getByRole('heading', { name: 'ChemPol Odtłuszczacz przemysłowy Pro 10 l', level: 1 })).toBeVisible();
    await expect(row(page.getByRole('table', { name: 'Porównanie zgłoszenia z kandydatami' }), 'Środek czyszczący ChemPol Pro 5 l')).toContainText('0,78');
    await page.getByRole('button', { name: 'Zatwierdź jako nowy produkt' }).click();
    const approve = page.getByRole('dialog', { name: 'Zatwierdzić jako nowy produkt?' });
    await expect(approve.getByRole('textbox', { name: 'Nazwa w katalogu (wymagane)' })).toHaveValue(
      'ChemPol Odtłuszczacz przemysłowy Pro, 10 l'
    );
    await approve.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
    await expect(page).toHaveURL(/\/admin\/catalog\/moderation$/);
    await expect(row(queue, 'ChemPol Odtłuszczacz przemysłowy Pro, 10 l')).toContainText('Zatwierdzone');
    await expectSameDocument(page);
  });
});

// ---------- PF-04 ----------

test('PF-04 company verification: documents → submit → officer queue → approval → company verified', async ({ page }) => {
  await startDemo(page, 'Firma');

  // OWN · SCR-801 → SCR-803 (unverified company) → DLG-802 → DLG-803.
  await navigate(page, '/company/verification?scenario=notVerified');
  await expect(page.getByRole('heading', { name: 'Weryfikacja firmy', level: 1 })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Firma niezweryfikowana' })).toBeVisible();
  const documents = page.getByRole('table', { name: 'Dokumenty weryfikacji' });
  await expect(row(documents, 'Pełnomocnictwo dla reprezentanta')).toContainText('Wymagany');
  await expect(page.getByRole('button', { name: 'Wyślij do weryfikacji' })).toBeDisabled();
  await page.getByRole('button', { name: 'Dodaj dokument' }).click();
  const addDocument = page.getByRole('dialog', { name: 'Dodaj dokument' });
  await uploadPdf(page, addDocument.getByRole('button', { name: /^Plik dokumentu/ }), 'pelnomocnictwo.pdf');
  await addDocument.getByRole('button', { name: 'Prześlij' }).click();
  await expect(row(documents, 'Pełnomocnictwo dla reprezentanta')).toContainText('pelnomocnictwo.pdf');
  await page.getByRole('button', { name: 'Wyślij do weryfikacji' }).click();
  const submit = page.getByRole('dialog', { name: 'Wysłać wniosek o weryfikację?' });
  await expect(submit.getByRole('button', { name: 'Wyślij', exact: true })).toBeDisabled();
  await submit.getByRole('checkbox', { name: /Wyrażam zgodę/ }).check();
  await submit.getByRole('button', { name: 'Wyślij', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Wniosek w weryfikacji' })).toBeVisible();

  // VER · KybSubmitted → SCR-711 → SCR-712 (DLG-711 preview) → DLG-712.
  await switchPersona(page, 'Weryfikacja');
  await menuLink(page, 'Weryfikacja KYB').click();
  const kybTable = page.getByRole('table', { name: 'Wnioski o weryfikację firm' });
  await expect(row(kybTable, 'Hurtownia Bracia Nowak')).toContainText('W weryfikacji');
  await expect(row(kybTable, 'Hurtownia Bracia Nowak')).toContainText('zostało 1 d 0 h');
  await openRow(kybTable, 'Hurtownia Bracia Nowak');
  await page.getByRole('button', { name: 'Poproś o uzupełnienie' }).click();
  await expect(page.getByRole('dialog', { name: 'Poproś o uzupełnienie' })).toContainText('Brakujące dokumenty');
  await page.getByRole('dialog', { name: 'Poproś o uzupełnienie' }).getByRole('button', { name: 'Anuluj' }).click();
  await page.getByRole('button', { name: /^Zatwierdź/ }).click();
  await page
    .getByRole('dialog', { name: 'Zatwierdzić Hurtownia Bracia Nowak?' })
    .getByRole('button', { name: 'Zatwierdź', exact: true })
    .click();
  await expect(row(kybTable, 'Hurtownia Bracia Nowak')).toContainText('Zweryfikowana');

  // OWN · CompanyVerified → SCR-803 / SCR-801.
  await switchPersona(page, 'Firma');
  await menuLink(page, 'Weryfikacja firmy').click();
  await expect(page.getByRole('status').filter({ hasText: 'Firma zweryfikowana' })).toBeVisible();
  await expect(content(page).getByText('Zweryfikowana', { exact: true }).first()).toBeVisible();
  await expectSameDocument(page);
});

// ---------- PF-05 ----------

test('PF-05 warehouse: PZ with additional cost → batch trace → stock increases', async ({ page }) => {
  // The fixture numbers a document by the current month; the seeded PZ series (…/2026/11/0042) is November's.
  await page.clock.setFixedTime(new Date('2026-11-20T10:00:00'));
  await startDemo(page, 'Magazyn');
  const stock = page.getByRole('table', { name: 'Stany magazynowe' });
  const foliaSzc1 = stock.getByRole('row', { name: new RegExp(`^${FOLIA} SZC1 `) });
  await expect(foliaSzc1.getByRole('cell').nth(2)).toHaveText('412');

  // SCR-306 → SCR-307 (DLG-305, DLG-306) → DLG-307 → SCR-310.
  await menuLink(page, 'Przyjęcia PZ').click();
  await page.getByRole('button', { name: 'Nowy dokument' }).click();
  await page.getByRole('menuitem', { name: /^PZ/ }).click();
  await expect(page.getByRole('heading', { name: 'Przyjęcie zewnętrzne (PZ)', level: 1 })).toBeVisible();
  // the supplier is free text since WS-1 (a standalone warehouse has no supplier on the platform)
  await page.getByRole('textbox', { name: 'Dostawca' }).fill('Stretch-Pol sp. z o.o.');
  await page.getByRole('textbox', { name: 'Nr dokumentu dostawcy' }).fill('FV 2001/11/2026');

  await page.getByRole('region', { name: 'Pozycje' }).getByRole('button', { name: 'Dodaj pozycję' }).first().click();
  const line = page.getByRole('dialog', { name: 'Pozycja PZ' });
  // The line takes a product of the company catalogue (picker with search), not a hard-coded offer.
  await line.getByRole('combobox').first().click();
  await page.getByPlaceholder('Szukaj towaru (nazwa, SKU, GTIN)').fill('Folia stretch 23');
  await page.getByRole('option', { name: FOLIA }).click();
  await line.getByRole('textbox', { name: 'Ilość (wymagane)' }).fill('200');
  await line.getByRole('textbox', { name: 'Cena zakupu netto (wymagane)' }).fill('12,50');
  await line.getByRole('textbox', { name: 'Numer partii (wymagane)' }).fill('F-E2E-01');
  await line.getByRole('button', { name: 'Dodaj', exact: true }).click();
  await expect(row(page.getByRole('table', { name: 'Pozycje' }), FOLIA)).toContainText('2 500,00 zł');

  await page.getByRole('button', { name: 'Dodaj koszt dodatkowy' }).click();
  const cost = page.getByRole('dialog', { name: 'Koszt dodatkowy' });
  await cost.getByRole('textbox', { name: 'Kwota netto (wymagane)' }).fill('100');
  await cost.getByRole('button', { name: 'Dodaj koszt' }).click();
  // Landed unit cost 12,50 + 100,00 / 200 = 13,00 zł.
  await expect(row(page.getByRole('table', { name: 'Pozycje' }), FOLIA)).toContainText('13,00 zł');
  await expect(page.getByRole('region', { name: 'Podsumowanie' })).toContainText('2 600,00 zł');

  await page.getByRole('button', { name: 'Zatwierdź dokument' }).click();
  const confirm = page.getByRole('alertdialog', { name: 'Zatwierdzić dokument PZ?' });
  await expect(confirm).toContainText('PZ/SZC1/2026/11/0043');
  await confirm.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'PZ/SZC1/2026/11/0043', level: 1 })).toBeVisible();
  await expect(content(page).getByText('Zatwierdzony', { exact: true })).toBeVisible();

  // SCR-310 → SCR-304 batch trace.
  await page.getByRole('region', { name: 'Pozycje' }).getByRole('link', { name: 'F-E2E-01' }).click();
  await expect(page.getByRole('heading', { name: 'Partia F-E2E-01', level: 1 })).toBeVisible();
  const summary = page.getByRole('group', { name: 'Podsumowanie partii' });
  await expect(summary).toContainText('PZ/SZC1/2026/11/0043');
  await expect(summary).toContainText('13,00 zł');
  await expect(row(page.getByRole('table', { name: 'Ruchy partii' }), 'PZ/SZC1/2026/11/0043')).toContainText('+200');

  // Stock 412 + 200.
  await menuLink(page, 'Stany i partie').click();
  await expect(foliaSzc1.getByRole('cell').nth(2)).toHaveText('612');
  await expectSameDocument(page);
});

// ---------- PF-09 ----------

test.describe('PF-09 risk review', () => {
  for (const decision of ['approve', 'reject'] as const) {
    test(`tier D order held → finance ${decision === 'approve' ? 'approves' : 'rejects'} → buyer order status`, async ({ page }) => {
      await startDemo(page, 'Zakupy');

      // BUY · SCR-105 → SCR-106 (order held: RISK_REVIEW).
      await buyerCheckout(page, 'riskReview');
      await expect(row(page, NEW_ORDER)).toContainText('Weryfikacja ryzyka');
      await expect(page.getByRole('button', { name: 'Opłać teraz' })).toBeDisabled();

      // FIN · OrderRiskReview → SCR-605 → SCR-606 → DLG-603 / DLG-604.
      await switchPersona(page, 'Finanse');
      await menuLink(page, 'Ryzyko').click();
      const queue = page.getByRole('table', { name: 'Zamówienia do weryfikacji' });
      await expect(row(queue, NEW_ORDER)).toContainText('Hurtownia Bracia Nowak');
      await expect(row(queue, NEW_ORDER)).toContainText('Do weryfikacji');
      await openRow(queue, NEW_ORDER);
      await expect(page.getByRole('heading', { name: `Weryfikacja ${NEW_ORDER}`, level: 1 })).toBeVisible();
      await expect(page.getByRole('list', { name: 'Reguły, które zadziałały' })).toContainText('R1 · tier kupującego D');

      if (decision === 'approve') {
        await page.getByRole('button', { name: 'Zatwierdź zamówienie' }).click();
        const dialog = page.getByRole('dialog', { name: 'Zatwierdź zamówienie' });
        await dialog.getByRole('textbox', { name: 'Komentarz (wymagane)' }).fill('Klient potwierdził zamówienie telefonicznie.');
        await dialog.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
      } else {
        await page.getByRole('button', { name: 'Odrzuć zamówienie' }).click();
        const dialog = page.getByRole('dialog', { name: 'Odrzuć zamówienie' });
        await expect(dialog.getByRole('alert')).toContainText('Tej decyzji nie można cofnąć');
        await dialog.getByRole('button', { name: 'Odrzuć', exact: true }).click();
      }
      await expect(page).toHaveURL(/\/admin\/risk\/reviews$/);
      await expect(row(queue, NEW_ORDER)).toHaveCount(0);

      // BUY · SCR-108 status after the decision.
      await switchPersona(page, 'Zakupy');
      await navigate(page, NEW_ORDER_PATH);
      await expect(page.getByRole('heading', { name: NEW_ORDER, level: 1 })).toBeVisible();
      const expected = decision === 'approve' ? 'Zarezerwowane' : 'Anulowane';
      await expect(content(page).getByText(expected, { exact: true }).first()).toBeVisible({ timeout: 10_000 });
      await expectSameDocument(page);
    });
  }
});

// ---------- cross-role hand-offs (src/api/fixture-bridge.ts) ----------

test.describe('cross-role hand-offs in fixture mode', () => {
  test('PF-01: OrderPaid puts the buyer order lines into warehouse fulfilment (SCR-316/317)', async ({ page }) => {
    await startDemo(page, 'Zakupy');
    await buyerCheckout(page);
    await payDemoOrder(page, '8 560,80 zł');

    // SAL · SCR-213 and WOP · SCR-316: the same order, the buyer's single line (not the 3-line Figma seed).
    await expectSellerOrderStage(page, 'Do kompletacji');
    await switchPersona(page, 'Magazyn');
    await menuLink(page, 'Wydania WZ').click();
    const queue = page.getByRole('table', { name: 'Zamówienia do realizacji' });
    await expect(row(queue, NEW_ORDER)).toContainText('1 · 400 szt.');
    await expect(row(queue, NEW_ORDER)).toContainText('Hurtownia Bracia Nowak');
    await openRow(queue, NEW_ORDER);
    const lines = page.getByRole('table', { name: 'Lista kompletacyjna' });
    await expect(lines.getByRole('row')).toHaveCount(2);
    await expect(row(lines, FOLIA)).toContainText('400');
    await expectSameDocument(page);
  });

  test('PF-01: DLG-314 moves the seller order (SCR-213) and the buyer order (SCR-108) on', async ({ page }) => {
    await startDemo(page, 'Zakupy');
    await buyerCheckout(page);
    await payDemoOrder(page, '8 560,80 zł');
    await fulfilDemoOrder(page);

    await expectSellerOrderStage(page, 'Gotowe do odbioru');
    await expectBuyerOrderStatus(page, 'W realizacji');
    await expectSameDocument(page);
  });

  test('PF-01: ShipmentReady → planner pool → trip → driver pickup and PoD advance the buyer order', async ({ page }) => {
    test.setTimeout(180_000);
    await startDemo(page, 'Zakupy');
    await buyerCheckout(page);
    await payDemoOrder(page, '8 560,80 zł');
    await fulfilDemoOrder(page);
    await planDemoOrder(page);

    // DRV · TripsApproved: the pickup loads the order → buyer "W drodze" on the driver's trip.
    await driverPickup(page);
    await expectBuyerOrderStatus(page, 'W drodze');
    await expect(content(page)).toContainText('TR-0412');

    // DRV · PoD → buyer "Doręczone"; the seller sees the delivered order.
    await switchPersona(page, 'Kierowca');
    await expect(page.getByRole('region', { name: 'Przystanki' })).toContainText('1 z 5 ukończonych');
    await driverDeliverToBuyer(page);
    await expectBuyerOrderStatus(page, 'Doręczone');
    await expectSellerOrderStage(page, 'Doręczone');
    await expectSameDocument(page);
  });

  test('PF-03: the seller proposal reaches moderation and the decision reaches the seller (SCR-212, SCR-202)', async ({ page }) => {
    const name = 'ChemPol Odtłuszczacz e2e 20 l';
    await startDemo(page, 'Sprzedaż');
    await submitProductProposal(page, name);

    // CAT · ProductProposed → SCR-701 → SCR-702 → DLG-701.
    await switchPersona(page, 'Katalog');
    await menuLink(page, 'Moderacja katalogu').click();
    const queue = page.getByRole('table', { name: 'Zgłoszenia produktów do moderacji' });
    await expect(row(queue, name)).toContainText('ChemPol S.A.');
    await openRow(queue, name);
    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    await page.getByRole('button', { name: 'Zatwierdź jako nowy produkt' }).click();
    const approve = page.getByRole('dialog', { name: 'Zatwierdzić jako nowy produkt?' });
    const catalogName = await approve.getByRole('textbox', { name: 'Nazwa w katalogu (wymagane)' }).inputValue();
    await approve.getByRole('button', { name: 'Zatwierdź', exact: true }).click();
    await expect(page).toHaveURL(/\/admin\/catalog\/moderation$/);
    await expect(row(queue, catalogName)).toContainText('Zatwierdzone');

    // SAL · decision → SCR-212 (Zatwierdzone) and SCR-202 (the offer is no longer provisional).
    await switchPersona(page, 'Sprzedaż');
    await navigate(page, '/supplier/catalog/proposals');
    await expect(row(page.getByRole('table', { name: 'Zgłoszenia produktów' }), name)).toContainText('Zatwierdzone');
    await menuLink(page, 'Oferty').click();
    const offer = row(page, catalogName);
    await expect(offer).toContainText('Aktywna');
    await expect(offer).not.toContainText('Tymczasowy');
    await expectSameDocument(page);
  });
});
