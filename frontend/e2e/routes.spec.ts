import { expect, test } from '@playwright/test';

/** Canonical roles (vault 03 §5.1) with the company capabilities they need (03 §2). */
const PERSONAS = {
  buyer: { roles: ['PURCHASER'], companyCapabilities: ['BUY'] },
  seller: { roles: ['SALES_MANAGER'], companyCapabilities: ['BUY', 'SELL'] },
  warehouse: { roles: ['WAREHOUSE_OPERATOR', 'WAREHOUSE_SUPERVISOR'], companyCapabilities: ['BUY', 'SELL'] },
  logistics: { roles: ['LOGISTICS_PLANNER', 'LOGISTICS_OPERATOR'], companyCapabilities: ['PLATFORM', 'CARRY'] },
  driver: { roles: ['DRIVER'], companyCapabilities: ['PLATFORM', 'CARRY'] },
  platform: { roles: ['PLATFORM_ADMIN'], companyCapabilities: ['PLATFORM'] },
  verifier: { roles: ['VERIFICATION_OFFICER'], companyCapabilities: ['PLATFORM'] },
  moderator: { roles: ['CATALOG_MODERATOR'], companyCapabilities: ['PLATFORM'] },
  finance: { roles: ['FINANCE_OFFICER'], companyCapabilities: ['PLATFORM'] },
  fleetManager: { roles: ['FLEET_MANAGER'], companyCapabilities: ['BUY', 'SELL', 'CARRY'] },
  hub: { roles: ['HUB_OPERATOR'], companyCapabilities: ['PLATFORM', 'CARRY'] },
  owner: { roles: ['COMPANY_ADMIN'], companyCapabilities: ['BUY'] },
} as const;
type Role = keyof typeof PERSONAS | null;
// Partner fleet (WS-6): the 15 thin routes of the `transport` workspace over the /logistics screens.
const TRANSPORT_ROUTES = [
  '/transport/planner', '/transport/planner/runs/1187', '/transport/routes', '/transport/routes/TR-0408',
  '/transport/fleet', '/transport/fleet/zs-4521k', '/transport/fleet/new', '/transport/drivers', '/transport/depots',
  '/transport/map', '/transport/settings', '/transport/history', '/transport/reports',
  '/transport/pool', '/transport/documents',
];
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
    '/buyer', '/buyer/catalog', '/buyer/catalog/folia-stretch-23', '/buyer/checkout/done', '/buyer/payments/return?payment=demo', '/buyer/cart', '/buyer/checkout',
    '/buyer/claims', '/buyer/contracts', '/buyer/invoices', '/buyer/invoices/FV%2F2026%2F11%2F00101', '/buyer/dashboard', '/buyer/finance', '/buyer/claims/SPR%2F2026%2F11%2F0004', '/buyer/orders',
    '/buyer/orders/ZAM%2F2026%2F11%2F0139', '/buyer/requests',
    '/buyer/requests/ZO%2F2026%2F11%2F0018', '/buyer/requests/ZO%2F2026%2F11%2F0018/compare',
    '/buyer/requests/ZO%2F2026%2F11%2F0018/award', '/buyer/requests/ZO%2F2026%2F11%2F0018/result',
    '/buyer/requests/new?step=1', '/buyer/requests/new?step=2', '/buyer/requests/new?step=3', '/buyer/requests/new?step=4', '/buyer/settings',
  ].map((path) => ({ path, role: 'buyer' as const })),
  ...[
    '/supplier', '/supplier/dashboard', '/supplier/bids/board',
    '/supplier/bids', '/supplier/bids/board/ZO-2026-11-0018', '/supplier/bids/ZO-2026-11-0025/submit',
    '/supplier/bids/counter/ctr-0018', '/supplier/offers', '/supplier/catalog/new?step=find',
    '/supplier/catalog/new?step=proposal', '/supplier/catalog/proposals', '/supplier/offers/off-fs-23-500', '/supplier/pricing/markup',
    '/supplier/pricing/contracts', '/supplier/pricing/contracts/UM%2F2026%2F04', '/supplier/orders/ZAM%2F2026%2F11%2F0137',
    '/supplier/profit', '/supplier/profit/ZAM%2F2026%2F11%2F0140', '/supplier/inventory/forecast', '/supplier/finance',
    '/supplier/inventory/abc-xyz', '/supplier/orders',
    '/supplier/pricing', '/supplier/pricing/contract-demo', '/supplier/products',
    '/supplier/products/SKU-PAL-01', '/supplier/products/new', '/supplier/scorecard', '/supplier/settings',
  ].map((path) => ({ path, role: 'seller' as const })),
  ...[
    '/supplier/inventory/map', '/supplier/inventory/transfers', '/supplier/orders?view=fulfillment',
    '/supplier/orders/ZAM%2F2026%2F11%2F0142/fulfillment', '/supplier/inventory/stock',
    '/supplier/loading', '/supplier/loading/TR-0412',
    '/supplier/inventory/warehouses', '/supplier/inventory/batches', '/supplier/inventory/batches/F-2611-07',
    '/supplier/orders/ZAM%2F2026%2F11%2F0142/trace', '/supplier/inventory/documents',
    '/supplier/inventory/documents/new?type=PZ', '/supplier/inventory/documents/new?type=MM',
    '/supplier/inventory/documents/new?type=PZK', '/supplier/inventory/documents/PZ%2FSZC1%2F2026%2F11%2F0042',
    '/supplier/inventory/stocktakes', '/supplier/inventory/stocktakes/INW%2FSZC1%2F2026%2F11%2F0004',
    '/supplier/inventory/transfers/MM%2F2026%2F11%2F0019', '/supplier/inventory/rebalance',
  ].map((path) => ({ path, role: 'warehouse' as const })),
  // Direct sales and purchases (WS-2): fixture ids of src/api/trade/fixtures.ts (cp-nowak, pl-hurt, so-1, po-1)
  ...[
    '/supplier/inventory/trade/counterparties', '/supplier/inventory/trade/counterparties/new',
    '/supplier/inventory/trade/counterparties/cp-nowak', '/supplier/inventory/trade/price-lists',
    '/supplier/inventory/trade/price-lists/pl-hurt', '/supplier/inventory/trade/sales-orders',
    '/supplier/inventory/trade/sales-orders/new', '/supplier/inventory/trade/sales-orders/so-1',
    '/supplier/inventory/trade/purchase-orders', '/supplier/inventory/trade/purchase-orders/new',
    '/supplier/inventory/trade/purchase-orders/po-1', '/supplier/inventory/trade/reports',
    // Invoices and KSeF (WS-3): list and card (fixture invoice inv-fv-1 of src/api/billing/direct-invoices fixtures)
    '/supplier/inventory/trade/invoices', '/supplier/inventory/trade/invoices/inv-fv-1',
  ].map((path) => ({ path, role: 'warehouse' as const })),
  // Cash desk and settlements (WS-4): the eight Finanse routes, fixture ids of src/api/billing/settlements-fixtures.ts
  ...[
    '/supplier/inventory/finance/cash', '/supplier/inventory/finance/cash/reg-k1',
    '/supplier/inventory/finance/payments', '/supplier/inventory/finance/payments/pay-pb-1',
    '/supplier/inventory/finance/settlements', '/supplier/inventory/finance/settlements/cp-polnoc',
    '/supplier/inventory/finance/purchase-invoices', '/supplier/inventory/finance/purchase-invoices/pi-118',
  ].map((path) => ({ path, role: 'warehouse' as const })),
  // Analytics and forecast (WS-5): A01-A04 (fixture product ids of src/api/analytics/forecast-fixtures.ts) and the redirected stub
  ...[
    '/supplier/inventory/analysis/replenishment', '/supplier/inventory/analysis/products/prd-tp-48-66',
    '/supplier/inventory/analysis/stock-health', '/supplier/inventory/analysis/prices', '/supplier/inventory/forecast',
  ].map((path) => ({ path, role: 'warehouse' as const })),
  ...[
    '/logistics', '/logistics/drivers', '/logistics/ecmr', '/logistics/fleet', '/logistics/fleet/veh-01',
    '/logistics/fleet/new', '/logistics/map', '/logistics/routes', '/logistics/routes/rot-01',
    '/logistics/routes/planner', '/logistics/settings', '/logistics/planner', '/logistics/planner/runs/1187',
    '/logistics/routes/TR-0408', '/logistics/reports', '/logistics/pool', '/logistics/fleet/types',
    '/logistics/depots', '/logistics/docks', '/logistics/transfers', '/logistics/at-risk', '/logistics/documents',
    '/logistics/fleet/zs-4521k',
  ].map((path) => ({ path, role: 'logistics' as const })),
  { path: '/logistics/hubs', role: 'hub' },
  ...TRANSPORT_ROUTES.map((path) => ({ path, role: 'fleetManager' as const })),
  ...['/driver', '/driver/today', '/driver/stops/stp-0412-1?type=pickup', '/driver/stops/stp-0412-3?type=delivery',
    '/driver/stops/stp-0412-1/scan', '/driver/stops/stp-0412-3/pod', '/driver/map', '/driver/finish', '/driver/documents'].map((path) => ({ path, role: 'driver' as const })),
  ...['/company', '/company/onboarding', '/company/profile', '/company/verification', '/company/users',
    '/company/locations', '/company/integrations', '/company/integrations/con-optima',
    '/company/integrations/con-optima/mapping', '/company/integrations/imports/2211',
    '/company/integrations/webhooks', '/company/integrations/webhooks/all/log', '/company/integrations/exports',
    '/company/subscription', '/company/invoicing',
  ].map((path) => ({ path, role: 'owner' as const })),
  ...[
    '/admin', '/admin/analytics', '/admin/settings', '/admin/system-audit',
    '/admin/users', '/admin/users/tenant-demo', '/admin/users/verification',
  ].map((path) => ({ path, role: 'platform' as const })),
  ...['/admin/catalog/duplicates', '/admin/catalog/duplicates/dup-0088', '/admin/catalog/attributes',
    '/admin/catalog/products', '/admin/catalog/products/mp-chempol-pro-5', '/admin/companies',
    '/admin/companies/cmp-maxbud', '/admin/disputes', '/admin/disputes/SPR%2F2026%2F11%2F0007', '/admin/audit',
    '/admin/roles',
  ].map((path) => ({ path, role: 'platform' as const })),
  ...['/admin/verification', '/admin/verification/KYB-2026-0141'].map((path) => ({ path, role: 'verifier' as const })),
  ...['/admin/catalog/moderation', '/admin/catalog/moderation/PRP-2026-0187'].map((path) => ({ path, role: 'moderator' as const })),
  ...['/admin/finance', '/admin/finance/commissions', '/admin/finance/rates', '/admin/finance/transfers',
    '/admin/finance/refunds', '/admin/risk/reviews', '/admin/risk/reviews/ZAM%2F2026%2F11%2F0151', '/admin/risk/companies',
  ].map((path) => ({ path, role: 'finance' as const })),
];

for (const { path, role } of routes) {
  test(`route renders without runtime errors: ${path}${role ? ` [${role}]` : ""}`, async ({ page }) => {
    const pageErrors: string[] = [];
    page.on('pageerror', (error) => pageErrors.push(error.message));
    if (role) {
      await page.addInitScript((persona) => {
        // Fixture-mode session (no token): auth-store restores it from sessionStorage.
        sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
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

for (const path of TRANSPORT_ROUTES) {
  test(`the platform planner cannot open the partner fleet: ${path}`, async ({ page }) => {
    await page.addInitScript((persona) => {
      sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
        id: 'e2e-user', email: 'e2e@example.test', firstName: 'Test', lastName: 'User', companyId: 'e2e-company', ...persona,
      }));
    }, PERSONAS.logistics);
    await page.goto(path);
    await expect(page).not.toHaveURL(/\/transport/);
    await expect(page).toHaveURL(/\/logistics\//);
  });
}

test('workspace routes redirect unauthenticated visitors to login', async ({ page }) => {
  await page.goto('/admin/analytics');
  await expect(page).toHaveURL(/\/auth\/login/);
});

test('a buyer cannot enter the admin workspace', async ({ page }) => {
  await page.addInitScript(() => {
    // Fixture-mode session (no token): auth-store restores it from sessionStorage.
    sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
      id: 'buyer', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test',
      roles: ['PURCHASER'], companyCapabilities: ['BUY'],
    }));
  });
  await page.goto('/admin/analytics');
  await expect(page).toHaveURL(/\/buyer\/dashboard/);
});

test('a warehouse operator is sent from a seller-only screen to the warehouse landing', async ({ page }) => {
  await page.addInitScript(() => {
    // Fixture-mode session (no token): auth-store restores it from sessionStorage.
    sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
      id: 'wop', email: 'wop@example.test', firstName: 'Marta', lastName: 'Test',
      roles: ['WAREHOUSE_OPERATOR'], companyCapabilities: ['SELL'],
    }));
  });
  await page.goto('/supplier/dashboard');
  await expect(page).toHaveURL(/\/supplier\/inventory\/stock/);
});

test('legacy roles no longer open any workspace', async ({ page }) => {
  await page.addInitScript(() => {
    // Fixture-mode session (no token): auth-store restores it from sessionStorage.
    sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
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
    // Fixture-mode session (no token): auth-store restores it from sessionStorage.
    sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
      id: 'buyer', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test',
      roles: ['PURCHASER'], companyCapabilities: ['BUY'],
    }));
  });
  await page.goto('/workspace');
  await expect(page).toHaveURL(/\/buyer\//);
});

test('warehouse screens show the "Magazyn" breadcrumb', async ({ page }) => {
  await page.addInitScript(() => {
    // Fixture-mode session (no token): auth-store restores it from sessionStorage.
    sessionStorage.setItem('nexlify_fixture_user', JSON.stringify({
      id: 'wop', email: 'wop@example.test', firstName: 'Marta', lastName: 'Test',
      roles: ['WAREHOUSE_OPERATOR'], companyCapabilities: ['BUY', 'SELL'],
    }));
  });
  await page.goto('/supplier/inventory/map');
  await expect(page.getByRole('navigation', { name: /Ścieżka|Breadcrumbs/ })).toContainText(/Magazyn|Warehouse/);
});
