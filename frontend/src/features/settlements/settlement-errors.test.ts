import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import type { TFunction } from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { settlementErrorCopy } from './settlement-errors';

const ERRORS = resolve(process.cwd(), '../backend/billing/src/main/java/com/marianciuc/nexifly/billing/settlement/SettlementErrors.java');
const codesOf = (source: string) => [...source.matchAll(/public static final String (\w+) = "(\w+)";/g)].map(m => m[2]!);
const error = (code: string, status = 409) => new ApiError({ status, code, detail: `server text for ${code}` });
let i18n: Awaited<ReturnType<typeof initTestI18n>>;
let t: TFunction;
beforeAll(async () => {
  i18n = await initTestI18n('pl');
  t = i18n.getFixedT('pl');
});

describe('settlementErrorCopy', () => {
  it('everyBackendCodeHasPolishCopy', () => {
    const codes = [...codesOf(readFileSync(ERRORS, 'utf8')), 'INVOICE_ADVANCE_PAYMENT_INVALID', 'SALES_ORDER_HAS_ADVANCES', 'NOT_FOUND', 'IDEMPOTENCY_IN_PROGRESS', 'IDEMPOTENCY_KEY_REUSED'];
    expect(codes.length).toBeGreaterThan(30);
    for (const code of codes) {
      const copy = settlementErrorCopy(t, error(code));
      expect(copy.title, code).not.toBe('');
      expect(copy.title, code).not.toContain('settlement.errors');
      expect(copy.title, code).not.toContain(code);
      expect(copy.description ?? '', code).not.toContain(code);
      expect(i18n.exists(`settlement.errors.${code}.title`), code).toBe(true);
      expect(i18n.exists(`settlement.errors.${code}.description`), code).toBe(true);
      expect(copy.description, code).toBeTruthy();
    }
  });

  it('unknownCodeNeverShownRaw', () => {
    for (const e of [error('SOMETHING_NEW_AND_ODD', 500), new Error('boom'), null]) {
      const copy = settlementErrorCopy(t, e);
      expect(copy.title).not.toBe('');
      expect(JSON.stringify(copy)).not.toContain('SOMETHING_NEW_AND_ODD');
      expect(JSON.stringify(copy)).not.toContain('settlement.errors');
    }
  });
});
