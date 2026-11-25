import { useRouter } from '@tanstack/react-router';
import { TriangleAlert, Upload, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { EmptyState } from '@/components/feedback/EmptyState';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';

/**
 * SCR-417 Huby przeładunkowe (/logistics/hubs, 🗓️ PLAN): placeholder for HUB_OPERATOR (82). "Importuj CSV" shows the
 * S state «Funkcja niedostępna w tej wersji» (Figma S1); "Wróć" goes back (84 SCR-417.01).
 */
export function HubsScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const [unavailable, setUnavailable] = React.useState(false);

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <h1 className='sr-only'>{t('logistics.hubs.title')}</h1>
      {unavailable ? (
        <Alert tone='warning' layout='banner'>
          <TriangleAlert aria-hidden />
          <AlertTitle>{t('logistics.hubs.bannerTitle')}</AlertTitle>
          <AlertDescription>{t('logistics.hubs.bannerBody')}</AlertDescription>
        </Alert>
      ) : null}
      <EmptyState
        icon={Warehouse}
        title={t('logistics.hubs.planned')}
        description={t('logistics.hubs.body')}
        actions={
          <>
            <Button onClick={() => router.history.back()}>{t('logistics.hubs.back')}</Button>
            <Button variant='outline' onClick={() => setUnavailable(true)}>
              <Upload aria-hidden />
              {t('logistics.hubs.import')}
            </Button>
          </>
        }
      />
    </div>
  );
}
