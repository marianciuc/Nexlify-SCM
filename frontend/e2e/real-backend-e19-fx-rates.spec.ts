import { expect, test } from '@playwright/test';

import { api, apiOk, realBackendOnly, session } from './real-backend-helpers';

/**
 * E2E-19 "NBP exchange rates" (WS-9) against the REAL backend, through the gateway:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e19-fx-rates.spec.ts
 *
 * Works in MOCK (stand default, deterministic rates) and LIVE (`NEXLIFY_FX_MODE=LIVE`, api.nbp.pl); both publish on
 * business days only, so the calendar assertions hold in either mode:
 *   - Sunday 2026-12-13 has no table: the rate of Friday 2026-12-11 is returned;
 *   - Polish VAT rule (art. 31a): tax point Monday 2026-12-14 -> the rate of the last business day BEFORE it (Friday);
 *     net and VAT are converted separately and rounded to grosze;
 *   - a currency outside table A is 422 FX_CURRENCY_UNSUPPORTED, a future date 422 FX_DATE_INVALID, no token 401.
 */
realBackendOnly();

const BUYER = 'purchaser@baltyk.pl';

interface Rate {
  currency: string;
  requestedDate: string;
  rateDate: string;
  mid: number;
  table: string;
  source: string;
}
interface Conversion extends Rate {
  taxPoint: string;
  net: number;
  vat: number;
  gross: number;
  netPln: number;
  vatPln: number;
  grossPln: number;
}

test.describe('E2E-19 NBP exchange rates', () => {
  test('weekend walks back to Friday and the VAT rule uses the day before the tax point', async ({ request }) => {
    const buyer = await session(request, BUYER);

    const sunday = await apiOk<Rate>(request, buyer, 'GET', '/api/v1/integration/fx-rates/EUR?date=2026-12-13');
    expect(sunday.rateDate).toBe('2026-12-11');
    expect(sunday.requestedDate).toBe('2026-12-13');
    expect(sunday.mid).toBeGreaterThan(0);
    expect(['MOCK', 'LIVE']).toContain(sunday.source);

    const friday = await apiOk<Rate>(request, buyer, 'GET', '/api/v1/integration/fx-rates/eur?date=2026-12-11');
    expect(friday.mid).toBe(sunday.mid);

    const c = await apiOk<Conversion>(
      request, buyer, 'GET', '/api/v1/integration/fx-rates/EUR/vat-conversion?taxPoint=2026-12-14&net=1000.00&vat=230.00'
    );
    expect(c.rateDate).toBe('2026-12-11');
    expect(c.mid).toBe(sunday.mid);
    expect(c.netPln).toBeCloseTo(Math.round(1000 * c.mid * 100) / 100, 2);
    expect(c.vatPln).toBeCloseTo(Math.round(230 * c.mid * 100) / 100, 2);
    expect(c.grossPln).toBeCloseTo(c.netPln + c.vatPln, 2);
    expect(c.gross).toBe(1230);
  });

  test('refuses unknown currencies, future dates and anonymous callers', async ({ request }) => {
    const buyer = await session(request, BUYER);

    const unknown = await api<{ code: string }>(request, buyer, 'GET', '/api/v1/integration/fx-rates/XXX');
    expect(unknown.status).toBe(422);
    expect(unknown.body.code).toBe('FX_CURRENCY_UNSUPPORTED');

    const future = await api<{ code: string }>(request, buyer, 'GET', '/api/v1/integration/fx-rates/EUR?date=2099-01-01');
    expect(future.status).toBe(422);
    expect(future.body.code).toBe('FX_DATE_INVALID');

    const bad = await api(request, buyer, 'GET', '/api/v1/integration/fx-rates/EUR?date=13.12.2026');
    expect(bad.status).toBe(400);

    const anon = await request.get(`${process.env.E2E_API_URL ?? 'http://localhost:8090'}/api/v1/integration/fx-rates/EUR`);
    expect(anon.status()).toBe(401);
  });
});
