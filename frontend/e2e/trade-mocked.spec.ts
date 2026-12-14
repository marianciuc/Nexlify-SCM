import { expect, test, type Page } from '@playwright/test';

import { content } from './helpers';

/**
 * Direct sales and purchases (WS-2) in fixture mode (`VITE_FIXTURES=true`, data of `src/api/trade/fixtures.ts`):
 * the counterparty form with its registry lookup and the sales order screen with price sources and the operator view.
 * Like `routes.spec.ts`, a role is a fixture session in `sessionStorage` (no token); the Polish UI is forced.
 */

const SUPERVISOR = { roles: ['WAREHOUSE_SUPERVISOR'], companyCapabilities: ['BUY', 'SELL'] };
const OPERATOR = { roles: ['WAREHOUSE_OPERATOR'], companyCapabilities: ['BUY', 'SELL'] };

const TRADE = '/supplier/inventory/trade';
/** Fixture NIPs (src/api/trade/fixtures.ts). */
const NIP_IN_DIRECTORY = '5260250274'; // Hurtownia Bracia Nowak
const NIP_INACTIVE = '1234567854'; // PHU Zefir, registry says the entity is closed
const NIP_UNAVAILABLE = '1112223332';
/** Valid check digit, unknown to the registry fixtures. */
const NIP_UNKNOWN = '7250003210';
/** Check digit wrong. */
const NIP_INVALID = '7250003211';

async function signInAs(page: Page, persona: { roles: string[]; companyCapabilities: string[] }): Promise<void> {
  await page.addInitScript((who) => {
    window.localStorage.setItem('i18nextLng', 'pl');
    // Fixture-mode session (no token): auth-store restores it from sessionStorage.
    sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
      id: 'e2e-user', email: 'e2e@example.test', firstName: 'Test', lastName: 'User', companyId: 'e2e-company', ...who,
    }));
  }, persona);
}

test.describe('counterparty form (SCR-T02)', () => {
  test.beforeEach(async ({ page }) => {
    await signInAs(page, SUPERVISOR);
    await page.goto(`${TRADE}/counterparties/new`);
    await expect(page.getByRole('heading', { name: 'Nowy kontrahent' }).first()).toBeVisible();
  });

  const nip = (page: Page) => page.getByLabel(/^NIP/).first();
  const name = (page: Page) => page.getByLabel(/^Nazwa(?! skrócona)/).first();
  const fetchButton = (page: Page) => page.getByRole('button', { name: 'Pobierz z rejestru' });

  test('the lookup button is off until a NIP is typed, then fills name, address, REGON and KRS', async ({ page }) => {
    await expect(fetchButton(page)).toBeDisabled();
    await nip(page).fill(NIP_INACTIVE);
    await expect(fetchButton(page)).toBeEnabled();
    await fetchButton(page).click();
    await expect(page.getByText('Uzupełniono nazwę, adres, REGON i KRS.')).toBeVisible();
    await expect(page.getByTestId('registry-mock')).toHaveText('dane testowe');
    await expect(name(page)).toHaveValue('PHU ZEFIR JAN KOWALCZYK');
    await expect(page.getByLabel('Miejscowość')).toHaveValue('Gdańsk');
    await expect(page.getByLabel('REGON')).toHaveValue('456789012');
    // an entity the registry reports as closed is flagged, but the form stays usable
    await expect(page.getByText('Podmiot nieaktywny w rejestrze')).toBeVisible();
  });

  test('then the counterparty is saved and its card opens', async ({ page }) => {
    await nip(page).fill(NIP_INACTIVE);
    await fetchButton(page).click();
    await expect(name(page)).toHaveValue('PHU ZEFIR JAN KOWALCZYK');
    await page.getByRole('button', { name: 'Zapisz kontrahenta' }).first().click();
    await expect(page.getByText(/Zapisano kontrahenta PHU ZEFIR/).first()).toBeVisible();
    await expect(page).toHaveURL(/\/counterparties\/(?!new)[^/]+$/);
  });

  test('an invalid NIP shows the error on the field and fills nothing', async ({ page }) => {
    await nip(page).fill(NIP_INVALID);
    await fetchButton(page).click();
    await expect(page.getByText('Nieprawidłowy NIP — sprawdź cyfry i cyfrę kontrolną.')).toBeVisible();
    await expect(nip(page)).toHaveAttribute('aria-invalid', 'true');
    await expect(name(page)).toHaveValue('');
    // editing the NIP clears the error that belonged to the old value
    await nip(page).fill(NIP_UNKNOWN);
    await expect(page.getByText('Nieprawidłowy NIP — sprawdź cyfry i cyfrę kontrolną.')).toHaveCount(0);
  });

  test('a NIP the registry does not know, one that is unreachable and one already in the directory', async ({ page }) => {
    await nip(page).fill(NIP_UNKNOWN);
    await fetchButton(page).click();
    await expect(page.getByText('Nie znaleziono podmiotu')).toBeVisible();
    await expect(name(page)).toHaveValue('');

    await nip(page).fill(NIP_UNAVAILABLE);
    await fetchButton(page).click();
    await expect(page.getByText('Rejestr jest niedostępny')).toBeVisible();
    await expect(name(page)).toHaveValue('');

    await nip(page).fill(NIP_IN_DIRECTORY);
    await fetchButton(page).click();
    await expect(page.getByText('Ten kontrahent już jest w Twojej bazie')).toBeVisible();
  });

  test('a form without a name or a role is not saved', async ({ page }) => {
    await page.getByRole('button', { name: 'Zapisz kontrahenta' }).first().click();
    await expect(page.getByText('Pole wymagane').first()).toBeVisible();
    await expect(page).toHaveURL(/\/counterparties\/new$/);
    await page.getByRole('checkbox', { name: 'Klient' }).uncheck();
    await expect(page.getByText('Zaznacz klienta, dostawcę albo oba.')).toBeVisible();
  });
});

test.describe('sales order screen (SCR-T07)', () => {
  test('a supervisor sees the price of every line with its source', async ({ page }) => {
    await signInAs(page, SUPERVISOR);
    await page.goto(`${TRADE}/sales-orders/so-1`);
    await expect(page.getByRole('heading', { name: 'ZS/2026/11/0003' }).first()).toBeVisible();
    const main = content(page);
    // text only: the lines table is laid out differently per width
    await expect(main.getByText(/15,90\s*zł/).first()).toBeVisible();
    await expect(main.getByText('Cena indywidualna', { exact: true })).toBeVisible();
    await expect(main.getByText(/2,33\s*zł/).first()).toBeVisible();
    await expect(main.getByText('Cennik', { exact: true })).toBeVisible();
    await expect(main.getByText('Brak towaru')).toBeVisible(); // 300 ordered, 20 left after the other orders
    await expect(page.getByRole('button', { name: 'Wydaj' })).toBeEnabled();
  });

  test('a new order: the server prices the line from the price list and the 3 % discount of the customer', async ({ page }) => {
    await signInAs(page, SUPERVISOR);
    await page.goto(`${TRADE}/sales-orders/new`);
    await expect(page.getByRole('heading', { name: 'Nowe zamówienie klienta' }).first()).toBeVisible();

    await page.getByRole('combobox', { name: 'Klient', exact: true }).click();
    await page.getByRole('option', { name: /Bracia Nowak/ }).first().click();
    await expect(page.getByText(/Klient ma stały rabat 3\s*%/)).toBeVisible();

    await page.getByRole('combobox', { name: 'Dodaj towar' }).click();
    await page.getByRole('option', { name: /Taśma pakowa 48 mm/ }).first().click();
    await page.getByRole('textbox', { name: /^Ilość: Taśma pakowa 48 mm/ }).fill('10');
    // price list 2,4000 less 3 % = 2,328, the list is the source, the discount is said to be inside
    await expect(page.getByRole('textbox', { name: /^Cena netto: Taśma pakowa 48 mm/ })).toHaveValue('2,328', { timeout: 10_000 });
    const main = content(page);
    await expect(main.getByText('Cennik', { exact: true })).toBeVisible();
    await expect(main.getByText(/zawiera rabat klienta 3\s*%/)).toBeVisible();

    // typing a price makes it a manual one
    await page.getByRole('textbox', { name: /^Cena netto: Taśma pakowa 48 mm/ }).fill('2,5');
    await expect(main.getByText('Ręczna', { exact: true })).toBeVisible();
  });

  test('an operator sees the order without any price, discount, value or margin', async ({ page }) => {
    await signInAs(page, OPERATOR);
    await page.goto(`${TRADE}/sales-orders/so-1`);
    await expect(page.getByRole('heading', { name: 'ZS/2026/11/0003' }).first()).toBeVisible();
    const main = content(page);
    await expect(main.getByText('Folia stretch 23 µm, 500 mm, 2,4 kg').first()).toBeVisible();
    await expect(main.getByRole('columnheader', { name: /Cena netto|Rabat|Wartość netto|Marża/ })).toHaveCount(0);
    await expect(main.getByText(/15,90\s*zł/)).toHaveCount(0);
    await expect(main.getByText(/\d\s*zł/)).toHaveCount(0);
    await expect(main.getByText('Cena indywidualna')).toHaveCount(0);
    await expect(main.getByText('Cennik', { exact: true })).toHaveCount(0);
    await expect(main.getByText('Podsumowanie')).toHaveCount(0);
    // what a warehouse needs stays: quantities and availability
    await expect(main.getByRole('columnheader', { name: 'Ilość' })).toBeVisible();
    await expect(main.getByRole('columnheader', { name: 'Dostępność' })).toBeVisible();
  });
});
