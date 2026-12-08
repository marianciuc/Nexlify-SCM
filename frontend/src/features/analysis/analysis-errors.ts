import type { TFunction } from 'i18next';

import { isApiError } from '@/api/http';
import { apiErrorCopy } from '@/lib/api-error-copy';
import { formatTime } from '@/lib/format';

/**
 * Codes of the forecast and analysis API that have copy under `analysis.errors.{CODE}.title|description`: the two of
 * analytics `ForecastErrors` plus the shared ones the screens can meet. The test parses the Java file, so a new
 * code fails it until it has Polish copy.
 */
export const ANALYSIS_ERROR_CODES = [
  'FORECAST_RUN_TOO_SOON',
  'FORECAST_SETTINGS_INVALID',
  'DEPENDENCY_UNAVAILABLE',
  'VALIDATION_FAILED',
  'CONCURRENT_UPDATE',
  'FEATURE_NOT_IN_PLAN',
] as const;

const KNOWN = new Set<string>(ANALYSIS_ERROR_CODES);

export interface AnalysisErrorCopy {
  code: string;
  title: string;
  description: string;
}

/**
 * API error → copy (`analysis.errors.{CODE}`), never the code itself. `FORECAST_RUN_TOO_SOON` names the time of the
 * next allowed run (`nextAllowedAt`, Warsaw time). An unknown code, a network error or a non-API error gets the
 * generic text, with the correlation id when the server sent one.
 */
export function analysisErrorCopy(t: TFunction, error: unknown): AnalysisErrorCopy {
  const next = isApiError(error) ? error.extra.nextAllowedAt : undefined;
  const time = typeof next === 'string' ? formatTime(next) : '';
  const { code, title, description } = apiErrorCopy(t, error, {
    scope: 'analysis.errors',
    known: KNOWN,
    params: { time: time === '—' ? '' : time },
    generic: {
      title: 'analysis.errors.generic.title',
      description: 'analysis.errors.generic.description',
      descriptionWithId: 'analysis.errors.generic.descriptionWithId',
    },
    fallbackCode: 'generic',
  });
  return { code, title, description };
}
