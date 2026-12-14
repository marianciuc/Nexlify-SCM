import { useRouter } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { StateFrame } from '@/patterns/StateFrame';

import { ShellOrStandalone } from './ShellOrStandalone';

/** SCR-011 Nie znaleziono — the same answer for a missing and a foreign resource (TenantGuard, 82). */
export function NotFoundScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const back = () => {
    if (window.history.length > 1) router.history.back();
    else void router.navigate({ to: '/workspace' });
  };
  return (
    <ShellOrStandalone>
      <StateFrame
        type='notFound'
        title={t('shell.states.notFoundTitle')}
        description={t('shell.states.notFoundText')}
        actions={
          <Button variant='outline' onClick={back}>
            {t('shell.states.backToList')}
          </Button>
        }
      />
    </ShellOrStandalone>
  );
}
