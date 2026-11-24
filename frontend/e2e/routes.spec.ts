import { expect, test } from '@playwright/test';

/** Canonical roles (vault 03 §5.1) with the company capabilities they need (03 §2). */
const PERSONAS = {
  buyer: { roles: ['PURCHASER'], companyCapabilities: ['BUY'] },
  seller: { roles: ['SALES_MANAGER'], companyCapabilities: ['BUY', 'SELL'] },
  warehouse: { roles: ['WAREHOUSE_OPERATOR', 'WAREHOUSE_SUPERVISOR'], companyCapabilities: ['BUY', 'SELL'] },
  logistics: { roles: ['LOGISTICS_PLANNER', 'LOGISTICS_OPERATOR'], companyCapabilities: ['PLATFORM', 'CARRY'] },
  driver: { roles: ['DRIVER'], companyCapabilities: ['PLATFORM', 'CARRY'] },
  platform: { roles: ['PLATFORM_ADMIN'], companyCapabilities: ['PLATFORM'] },
  owner: { roles: ['COMPANY_ADMIN'], companyCapabilities: ['BUY'] },
} as const;
type Role = keyof typeof PERSONAS | null;
const routes: Array<{ path: string; role: Role }> = [
  { path: '/', role: null },
  { path: '/auth/login', role: null },
  { path: '/auth/register', role: null },
  { path: '/auth/callback?error=access_denied&error_description=Test', role: null },
  { path: '/auth/callback?code=abc&state=forged', role: null },
  { path: '/auth/register/done?email=a.kowalska%40braci-nowak.pl', role: null },
  { path: '/auth/set-password?token=demo', role: null },
  { path: '/auth/set-password?token=expired', role: null },
  ...['/workspace', '/notifications', '/notifications?filter=all', '/settings/notifications', '/settings/profile', '/buyer/no-such-screen']
    .map((path) => ({ path, role: 'owner' as const })),
  ...['/workspace', '/notifications'].map((path) => ({ path, role: 'driver' as const })),
  ...[
    '/buyer', '/buyer/catalog', '/buyer/catalog/SKU-PAL-01', '/buyer/cart', '/buyer/checkout',
    '/buyer/claims', '/buyer/contracts', '/buyer/invoices', '/buyer/invoices/1', '/buyer/orders',
    '/buyer/orders/11111111-1111-1111-1111-111111111111', '/buyer/requests',
    '/buyer/requests/10000000-0000-0000-0000-000000000001', '/buyer/requests/new', '/buyer/settings',
  ].map((path) => ({ path, role: 'buyer' as const })),
  ...[
    '/supplier', '/supplier/dashboard', '/supplier/bids/board',
    '/supplier/bids/10000000-0000-0000-0000-000000000001/submit', '/supplier/edi',
    '/supplier/inventory/abc-xyz', '/supplier/orders',
    '/supplier/pricing', '/supplier/pricing/contract-demo', '/supplier/products',
    '/supplier/products/SKU-PAL-01', '/supplier/products/new', '/supplier/scorecard', '/supplier/settings',
  ].map((path) => ({ path, role: 'seller' as const })),
  ...[
    '/supplier/inventory/map', '/supplier/inventory/transfers', '/supplier/orders?view=fulfillment',
    '/supplier/orders/11111111-1111-1111-1111-111111111111/fulfillment',
  ].map((path) => ({ path, role: 'warehouse' as const })),
  ...[
    '/logistics', '/logistics/drivers', '/logistics/ecmr', '/logistics/fleet', '/logistics/fleet/veh-01',
    '/logistics/fleet/new', '/logistics/map', '/logistics/routes', '/logistics/routes/rot-01',
    '/logistics/routes/planner', '/logistics/settings',
  ].map((path) => ({ path, role: 'logistics' as const })),
  ...['/driver', '/driver/today'].map((path) => ({ path, role: 'driver' as const })),
  ...['/company', '/company/onboarding'].map((path) => ({ path, role: 'owner' as const })),
  ...[
    '/admin', '/admin/analytics', '/admin/settings', '/admin/system-audit',
    '/admin/users', '/admin/users/tenant-demo', '/admin/users/verification',
  ].map((path) => ({ path, role: 'platform' as const })),
];

for (const { path, role } of routes) {
  test(`route renders without runtime errors: ${path}${role ? ` [${role}]` : ""}`, async ({ page }) => {
    const pageErrors: string[] = [];
    page.on('pageerror', (error) => pageErrors.push(error.message));
    if (role) {
      await page.addInitScript((persona) => {
        localStorage.setItem('access_token', 'e2e-local-token');
        localStorage.setItem('user_data', JSON.stringify({
          id: 'e2e-user', email: 'e2e@example.test', firstName: 'Test', lastName: 'User', companyId: 'e2e-company', ...persona,
        }));
      }, PERSONAS[role]);
    }

    await page.goto(path);
    await expect(page.locator('#app')).not.toBeEmpty();
    await expect(page.getByText('Application Error', { exact: false })).toHaveCount(0);
    await page.setViewportSize({ width: 390, height: 844 });
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)).toBe(true);
    await page.setViewportSize({ width: 1440, height: 900 });
    expect(pageErrors, `uncaught errors on ${path}`).toEqual([]);
  });
}

test('workspace routes redirect unauthenticated visitors to login', async ({ page }) => {
  await page.goto('/admin/analytics');
  await expect(page).toHaveURL(/\/auth\/login/);
});

test('a buyer cannot enter the admin workspace', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('access_token', 'e2e-local-token');
    localStorage.setItem('user_data', JSON.stringify({
      id: 'buyer', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test',
      roles: ['PURCHASER'], companyCapabilities: ['BUY'],
    }));
  });
  await page.goto('/admin/analytics');
  await expect(page).toHaveURL(/\/buyer\/catalog/);
});

test('a warehouse operator is sent from a seller-only screen to the warehouse landing', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('access_token', 'e2e-local-token');
    localStorage.setItem('user_data', JSON.stringify({
      id: 'wop', email: 'wop@example.test', firstName: 'Marta', lastName: 'Test',
      roles: ['WAREHOUSE_OPERATOR'], companyCapabilities: ['SELL'],
    }));
  });
  await page.goto('/supplier/dashboard');
  await expect(page).toHaveURL(/\/supplier\/inventory\/map/);
});

test('legacy roles no longer open any workspace', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('access_token', 'e2e-local-token');
    localStorage.setItem('user_data', JSON.stringify({
      id: 'legacy', email: 'legacy@example.test', firstName: 'Legacy', lastName: 'Admin', roles: ['ADMIN'],
    }));
  });
  await page.goto('/admin/analytics');
  await expect(page).toHaveURL(/\/$/);
});

test('a forged OIDC state is rejected on the callback (SCR-004 · X1)', async ({ page }) => {
  await page.goto('/auth/callback?code=abc&state=forged');
  await expect(page.getByRole('link', { name: /Zaloguj się ponownie|Sign in again/ })).toBeVisible();
});

test('a user with one workspace skips the picker (SCR-007 auto-redirect)', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('access_token', 'e2e-local-token');
    localStorage.setItem('user_data', JSON.stringify({
      id: 'buyer', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test',
      roles: ['PURCHASER'], companyCapabilities: ['BUY'],
    }));
  });
  await page.goto('/workspace');
  await expect(page).toHaveURL(/\/buyer\//);
});

test('warehouse screens show the "Magazyn" breadcrumb', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('access_token', 'e2e-local-token');
    localStorage.setItem('user_data', JSON.stringify({
      id: 'wop', email: 'wop@example.test', firstName: 'Marta', lastName: 'Test',
      roles: ['WAREHOUSE_OPERATOR'], companyCapabilities: ['BUY', 'SELL'],
    }));
  });
  await page.goto('/supplier/inventory/map');
  await expect(page.getByRole('navigation', { name: /Ścieżka|Breadcrumbs/ })).toContainText(/Magazyn|Warehouse/);
});
