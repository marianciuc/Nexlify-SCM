import { execFileSync } from 'node:child_process';

import { expect, test, type Page } from '@playwright/test';

import { AFTER_RELOAD, gotoSettled, realBackendOnly, ssoLogin, track5xx } from './real-backend-helpers';

/**
 * E2E-11 "warehouse only" (WS-0 plans and modules), against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e11-warehouse-only.spec.ts
 *
 *  1. registration wizard, choice "Magazyn" (no BUY/SELL) → company on plan START without the MARKET module;
 *  2. the invitation link (token read from `users.users` of the dev Postgres; no mail carries it) → set password → SSO sign-in;
 *  3. the menu of a warehouse-only company has no market sections (buyer / supplier trade, offers, RFQ);
 *  4. the first warehouse is created (START allows 1), the second answers 402 PLAN_LIMIT_EXCEEDED → upgrade dialog;
 *  5. SCR-813 "Plan i moduły": START current, MARKET off, usage 1 of 1 warehouses;
 *  6. switch to MAGAZYN → the inventory projection catches up (event) → the second warehouse is created.
 */
realBackendOnly();

const RUN = Date.now().toString(36).toUpperCase();
const SCREENS = '../docs/superpowers/w2-screens';
const EMAIL = `magazyn-${RUN.toLowerCase()}@e2e11.example`;
const NEW_PASSWORD = 'Magazyn-E2E-11!x';
const POSTGRES_CONTAINER = process.env.E2E_POSTGRES_CONTAINER ?? 'nexlify-postgres';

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
const NIP = randomNip();

function inviteToken(email: string): string {
  const out = execFileSync(
    'docker',
    ['exec', POSTGRES_CONTAINER, 'psql', '-U', 'postgres', '-d', 'nexlify', '-tAc', `select invite_token from users.users where email = '${email}'`],
    { encoding: 'utf8' }
  ).trim();
  expect(out, 'invite token of the new admin').not.toBe('');
  return out;
}

async function addWarehouse(page: Page, code: string): Promise<void> {
  await page.getByRole('button', { name: 'Dodaj magazyn' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Kod magazynu').fill(code);
  await dialog.getByRole('textbox', { name: /^Nazwa/ }).fill(`Magazyn ${code}`);
  await dialog.getByRole('textbox', { name: /^Adres/ }).fill('ul. Półwiejska 1, 61-888 Poznań');
  await dialog.getByRole('button', { name: 'Popraw pinezkę na mapie' }).click();
  await dialog.getByLabel('Szerokość geogr.').fill('52.4021');
  await dialog.getByLabel('Długość geogr.').fill('16.9214');
  await dialog.getByRole('button', { name: 'Zapisz magazyn' }).click();
}

test.describe('E2E-11 warehouse-only company (WS-0)', () => {
  test.setTimeout(240_000);
  let failures5xx: string[] = [];

  test('registration "Magazyn", set password, sign in', async ({ page }) => {
    failures5xx = track5xx(page);
    await page.addInitScript(() => window.localStorage.setItem('i18nextLng', 'pl'));
    await page.goto('/auth/register');
    await page.getByLabel(/NIP/).first().fill(NIP);
    await page.getByRole('button', { name: 'Dalej' }).click();
    await page.getByLabel('Nazwa firmy').fill(`Magazyn E2E ${RUN} sp. z o.o.`);
    await page.getByLabel('Adres siedziby').fill('ul. Półwiejska 1, 61-888 Poznań');
    await page.getByLabel('Imię i nazwisko').fill('Ewa Magazynowa');
    await page.getByLabel('E-mail służbowy').fill(EMAIL);
    await page.getByRole('button', { name: 'Dalej' }).click();

    // three choices; "Magazyn" is the default
    await expect(page.getByText('Co będzie robić Twoja firma?')).toBeVisible();
    await expect(page.getByText('Magazyn i zakupy na rynku')).toBeVisible();
    await expect(page.getByText('Magazyn, zakupy i sprzedaż na rynku')).toBeVisible();
    await expect(page.getByRole('radio', { name: /^Magazyn/ }).first()).toBeChecked();
    await page.getByLabel('Akceptuję regulamin platformy').check();
    await page.getByLabel(/Zapoznałem/).check();
    await page.screenshot({ path: `${SCREENS}/ws0-registration-choice.png`, fullPage: true });
    await page.getByRole('button', { name: 'Utwórz konto firmy' }).click();
    await page.waitForURL(/\/auth\/register\/done/, { timeout: 60_000 });

    const token = inviteToken(EMAIL);
    await page.goto(`/auth/set-password?token=${encodeURIComponent(token)}`);
    await page.getByLabel('Nowe hasło').fill(NEW_PASSWORD);
    await page.getByLabel('Powtórz hasło').fill(NEW_PASSWORD);
    await page.getByRole('button', { name: 'Ustaw hasło' }).click();
    // /auth/login hands over to Keycloak at once; under load the check may only see the Keycloak page
    await expect(page).toHaveURL(/\/auth\/login|\/realms\/nexlify\/protocol\/openid-connect\/auth/, { timeout: 30_000 });

    await ssoLogin(page, EMAIL, NEW_PASSWORD);
  });

  test('menu, warehouses, plan dialog, plan change', async ({ page }) => {
    test.setTimeout(240_000);
    await ssoLogin(page, EMAIL, NEW_PASSWORD);

    // 3. no market workspaces / sections in the menu: the switcher offers no "Zakupy" / "Sprzedaż"
    await gotoSettled(page, '/supplier/inventory/map');
    await expect(page.getByRole('button', { name: 'Dodaj magazyn' })).toBeVisible(AFTER_RELOAD);
    await page.getByRole('button', { name: /Przestrzeń robocza/ }).click();
    const workspaces = await page.locator('a[data-fan-tab]').evaluateAll((els) => els.map((e) => e.getAttribute('data-workspace') ?? ''));
    test.info().annotations.push({ type: 'workspaces', description: workspaces.join(', ') });
    expect(workspaces, 'workspaces offered to a warehouse-only company').toContain('warehouse');
    expect(workspaces.filter((w) => w === 'buyer' || w === 'supplier'), 'market workspaces').toEqual([]);
    const hrefs = await page.locator('nav a[href], aside a[href]').evaluateAll((els) => els.map((e) => e.getAttribute('href') ?? ''));
    expect(hrefs.filter((h) => /^\/(buyer|supplier\/(offers|catalog|rfq))/.test(h)), 'market links in the menu').toEqual([]);
    await page.waitForTimeout(800); // let the open animation settle before the screenshot
    await page.screenshot({ path: `${SCREENS}/ws0-warehouse-only-menu.png` });
    await page.keyboard.press('Escape');

    // 4. first warehouse ok, second → 402 dialog
    await addWarehouse(page, `E${RUN.slice(-4)}`);
    await expect(page.getByText('Zapisano magazyn')).toBeVisible();
    await addWarehouse(page, `F${RUN.slice(-4)}`);
    const upgrade = page.getByTestId('plan-upgrade-dialog');
    await expect(upgrade).toBeVisible({ timeout: 20_000 });
    await expect(upgrade).toContainText('Zmień plan');
    await page.waitForTimeout(800);
    await page.screenshot({ path: `${SCREENS}/ws0-upgrade-dialog.png` });
    await upgrade.getByRole('link', { name: 'Zmień plan' }).click();

    // 5. SCR-813
    await expect(page).toHaveURL(/\/company\/subscription/);
    const current = page.getByTestId('plan-START');
    await expect(current).toHaveAttribute('data-current', 'true', AFTER_RELOAD);
    await expect(page.getByTestId('usage-WAREHOUSES')).toContainText('1');
    // WS-6: Transport is a real module now (39 zł per vehicle), no longer "wkrótce".
    await expect(page.getByTestId('module-TRANSPORT')).toContainText('39 zł');
    await expect(page.getByTestId('module-MARKET').getByRole('switch')).not.toBeChecked();
    await expect(page.getByText('Zapisano magazyn')).toBeHidden({ timeout: 20_000 });
    await page.screenshot({ path: `${SCREENS}/ws0-subscription.png`, fullPage: true });

    // 6. MAGAZYN: the screen shows "applying" until inventory reports the new limits, then the success toast
    await page.getByTestId('plan-MAGAZYN').getByRole('button', { name: 'Wybierz plan' }).click();
    await expect(page.getByTestId('plan-MAGAZYN')).toHaveAttribute('data-current', 'true', AFTER_RELOAD);
    await expect(page.getByText('Plan i moduły zostały zapisane')).toBeVisible({ timeout: 45_000 });
    await expect(page.getByTestId('plan-applying')).toBeHidden();
    await expect(page.getByTestId('plan-applying-slow')).toBeHidden();
    await gotoSettled(page, '/supplier/inventory/map');
    await expect(page.getByRole('button', { name: 'Dodaj magazyn' })).toBeVisible(AFTER_RELOAD);
    // one attempt: the limit is already the new one in inventory
    await addWarehouse(page, `G${RUN.slice(-4)}`);
    await expect(page.getByText('Zapisano magazyn').first()).toBeVisible();
    await expect(page.getByTestId('plan-upgrade-dialog')).toBeHidden();
    expect(failures5xx, '5xx answers of the gateway').toEqual([]);
  });
});
