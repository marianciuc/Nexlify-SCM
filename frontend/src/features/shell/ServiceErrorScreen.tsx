import { useRouter, type ErrorComponentProps } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { StateFrame } from '@/patterns/StateFrame';

import { ShellOrStandalone } from './ShellOrStandalone';

function correlationOf(error: unknown): string {
  if (isApiError(error) && error.correlationId) return error.correlationId;
  // Client-side failure without a server id: a short local reference for support.
  return Math.random().toString(16).slice(2, 6) + '-' + Math.random().toString(16).slice(2, 6);
}

/** SCR-012 Usługa niedostępna — router errorComponent: correlation id + retry, no demo fallback (82). */
export function ServiceErrorScreen({ error, reset }: ErrorComponentProps) {
  const { t } = useTranslation();
  const router = useRouter();
  const [id] = React.useState(() => correlationOf(error));
  if (import.meta.env.DEV) console.error(error);
  return (
    <ShellOrStandalone>
      <StateFrame
        type='error'
        title={t('shell.states.serviceTitle')}
        description={t('shell.states.serviceText')}
        correlationId={id}
        onRetry={() => {
          reset();
          void router.invalidate();
        }}
      />
    </ShellOrStandalone>
  );
}
