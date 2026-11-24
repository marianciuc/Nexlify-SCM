import { useLocale } from '@/hooks/useLocale';
import type { TranslationPath } from '@/types/generated-locale';

/**
 * Minimal loading / error / not-found notice for data screens whose API returned nothing usable.
 * Never substitutes demo data (design D-A). Superseded by `ErrorState` / `StateFrame` in phase 1.
 */
export function QueryStateNotice({
  state,
  error,
}: {
  state: 'loading' | 'error' | 'not-found';
  error?: unknown;
}) {
  const { t } = useLocale();
  if (state === 'loading') {
    return (
      <p role="status" className="p-6 text-sm text-muted-foreground">
        {t('common.loading')}
      </p>
    );
  }
  const correlationId = (error as { correlationId?: string } | undefined)?.correlationId;
  return (
    <section role="alert" className="max-w-3xl space-y-1 p-6">
      <h1 className="text-xl font-semibold">
        {state === 'error'
          ? t('common.error')
          : // i18n-pending: common.notFound
            t('common.notFound' as TranslationPath, { defaultValue: 'Nie znaleziono' })}
      </h1>
      {correlationId && <p className="font-mono text-xs text-muted-foreground">{correlationId}</p>}
    </section>
  );
}
