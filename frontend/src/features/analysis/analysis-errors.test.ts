import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import type { TFunction } from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { analysisErrorCopy } from './analysis-errors';

const ERRORS = resolve(process.cwd(), '../backend/analytics/src/main/java/com/marianciuc/nexifly/analytics/forecast/service/ForecastErrors.java');
const codesOf = (source: string) => [...source.matchAll(/public static final String (\w+) = "(\w+)";/g)].map(m => m[2]!);
const error = (code: string, status = 409, extra: Record<string, unknown> = {}) => new ApiError({ status, code, detail: `server text for ${code}`, extra });
let i18n: Awaited<ReturnType<typeof initTestI18n>>;
let t: TFunction;
beforeAll(async () => {
  i18n = await initTestI18n('pl');
  t = i18n.getFixedT('pl');
});

describe('analysisErrorCopy', () => {
  it('everyBackendCodeHasPolishCopy', () => {
    const codes = [...codesOf(readFileSync(ERRORS, 'utf8')), 'VALIDATION_FAILED', 'DEPENDENCY_UNAVAILABLE', 'CONCURRENT_UPDATE', 'FEATURE_NOT_IN_PLAN'];
    expect(codes).toEqual(expect.arrayContaining(['FORECAST_RUN_TOO_SOON', 'FORECAST_SETTINGS_INVALID']));
    for (const code of codes) {
      const copy = analysisErrorCopy(t, error(code, 409, { nextAllowedAt: '2026-12-08T10:40:00Z' }));
      expect(copy.title, code).not.toBe('');
      expect(copy.title, code).not.toContain('analysis.errors');
      expect(copy.title, code).not.toContain(code);
      expect(copy.description, code).not.toContain(code);
      expect(i18n.exists(`analysis.errors.${code}.title`), code).toBe(true);
      expect(copy.description, code).toBeTruthy();
    }
  });

  it('tooSoonNamesTheTimeOfTheNextRun', () => {
    // 10:40 UTC in December is 11:40 in Warsaw
    const copy = analysisErrorCopy(t, error('FORECAST_RUN_TOO_SOON', 409, { nextAllowedAt: '2026-12-08T10:40:00Z' }));
    expect(copy.description).toContain('11:40');
    expect(analysisErrorCopy(t, error('FORECAST_RUN_TOO_SOON')).description).not.toContain('{{');
  });

  it('unavailableAnswersInPolish', () => {
    expect(analysisErrorCopy(t, error('DEPENDENCY_UNAVAILABLE', 503)).title).toBe('Usługa chwilowo niedostępna');
  });

  it('unknownCodeNeverShownRaw', () => {
    for (const e of [error('SOMETHING_NEW_AND_ODD', 500), new Error('boom'), null]) {
      const copy = analysisErrorCopy(t, e);
      expect(copy.title).toBeTruthy();
      expect(copy.title).not.toContain('SOMETHING_NEW_AND_ODD');
      expect(copy.title).not.toContain('analysis.errors');
      expect(copy.description).not.toContain('SOMETHING_NEW_AND_ODD');
      expect(copy.description).not.toContain('server text');
    }
  });
});
