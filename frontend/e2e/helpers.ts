import { expect, type Locator, type Page } from '@playwright/test';

/**
 * Helpers for the prototype-flow e2e tests (fixture mode, Polish UI).
 *
 * The fixture store lives in memory, so a flow must never reload the page: personas are switched through the
 * DemoRoleBar and screens without a visible link are opened with a client-side router navigation.
 */

/** DemoRoleBar short labels (src/components/navigation/DemoRoleBar.tsx). */
export type Persona =
  | 'Zakupy'
  | 'Firma'
  | 'Sprzedaż'
  | 'Magazyn'
  | 'Logistyka'
  | 'Kierowca'
  | 'Weryfikacja'
  | 'Katalog'
  | 'Finanse';

/** Opens the app once with the demo role bar enabled and marks the document to detect accidental reloads. */
export async function startDemo(page: Page, persona: Persona): Promise<void> {
  await page.addInitScript(() => {
    window.localStorage.setItem('nexlify_demo_mode', 'true');
    window.localStorage.setItem('i18nextLng', 'pl');
  });
  await page.goto('/');
  await page.evaluate(() => {
    (window as unknown as { __e2eSession?: boolean }).__e2eSession = true;
  });
  await switchPersona(page, persona);
}

/** The fixture store survived: no full page load happened since `startDemo`. */
export async function expectSameDocument(page: Page): Promise<void> {
  expect(await page.evaluate(() => (window as unknown as { __e2eSession?: boolean }).__e2eSession)).toBe(true);
}

/**
 * Switches persona through the DemoRoleBar (client-side navigate to the persona's landing route), then
 * minimises the bar so it does not cover fixed footer actions (driver screens, wizards).
 */
export async function switchPersona(page: Page, persona: Persona): Promise<void> {
  const expand = page.getByRole('button', { name: /^Demo ·/ });
  const bar = page.getByRole('complementary', { name: 'Demo role selector' });
  // The bar is either expanded or minimised to a "Demo · <persona>" pill; open it if needed.
  await expect(async () => {
    // A toast of the previous screen may cover the pill: dispatch the click on the button itself.
    if (await expand.isVisible()) await expand.dispatchEvent('click');
    await expect(bar).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 10_000 });
  // `\b` does not work after Polish letters (Sprzedaż), so match the following space of "Sprzedaż Alt+3".
  await bar.getByRole('button', { name: new RegExp(`^${persona}(\\s|$)`) }).dispatchEvent('click');
  await bar.getByRole('button', { name: 'Minimize' }).dispatchEvent('click');
  await expect(page.getByRole('button', { name: `Demo · ${persona}` })).toBeVisible({ timeout: 15_000 });
}

/** Client-side navigation (history push + popstate) — keeps the in-memory fixtures, unlike `page.goto`. */
export async function navigate(page: Page, path: string): Promise<void> {
  await page.evaluate((url) => {
    window.history.pushState({}, '', url);
    window.dispatchEvent(new PopStateEvent('popstate', { state: window.history.state }));
  }, path);
  await expect(page).toHaveURL(new RegExp(`${escapeRegExp(path.split('?')[0]!)}`));
}

/** Sidebar entry of the current workspace (the breadcrumb may repeat the same label). */
export function menuLink(page: Page, name: string): Locator {
  return page.getByRole('link', { name, exact: true }).first();
}

/** Page content: the innermost `main` (the workspace shell nests the screen inside its own `main`). */
export function content(page: Page): Locator {
  return page.getByRole('main').last();
}

/** Table row containing the given text. */
export function row(scope: Page | Locator, text: string | RegExp): Locator {
  return scope.getByRole('row', { name: typeof text === 'string' ? new RegExp(escapeRegExp(text)) : text });
}

/** Opens a list row (rows navigate on click; the first cell is never an action cell). */
export async function openRow(scope: Page | Locator, text: string | RegExp): Promise<void> {
  await row(scope, text).getByRole('cell').first().click();
}

const PNG_1PX = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
  'base64'
);

/** "Zrób zdjęcie" opens the camera file input — feed it a 1×1 PNG. */
export async function takePhoto(page: Page, scope: Locator): Promise<void> {
  const [chooser] = await Promise.all([
    page.waitForEvent('filechooser'),
    scope.getByRole('button', { name: 'Zrób zdjęcie' }).click(),
  ]);
  await chooser.setFiles({ name: 'zdjecie.png', mimeType: 'image/png', buffer: PNG_1PX });
}

/** Uploads a small PDF through a file-drop button. */
export async function uploadPdf(page: Page, trigger: Locator, name: string): Promise<void> {
  const [chooser] = await Promise.all([page.waitForEvent('filechooser'), trigger.click()]);
  await chooser.setFiles({ name, mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n% e2e\n') });
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&');
}
