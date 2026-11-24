import type { UseQueryResult } from '@tanstack/react-query';
import { Inbox } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { DriverTrip } from '@/api/driver';
import { MobilePage } from '@/patterns/MobileShell';
import { StateFrame } from '@/patterns/StateFrame';

import { useDriverBanner } from '../hooks';

export interface DriverStateScreenProps {
  query: UseQueryResult<DriverTrip | null>;
  title: React.ReactNode;
  onBack?: () => void;
  /** Overrides the empty state (no trip today). */
  empty?: { title: React.ReactNode; description?: React.ReactNode };
}

/** L / X / E of a driver screen while today's trip is loading, failed or absent (SCR-501 E1). */
export function DriverStateScreen({ query, title, onBack, empty }: DriverStateScreenProps) {
  const { t } = useTranslation();
  const banner = useDriverBanner();
  let body: React.ReactNode;
  if (query.isPending) body = <StateFrame type='loading' loadingPreset='card' loadingCount={3} />;
  else if (query.isError)
    body = (
      <StateFrame
        type='error'
        description={t('driver.common.loadError')}
        onRetry={() => void query.refetch()}
      />
    );
  else
    body = (
      <StateFrame
        type='empty'
        icon={Inbox}
        title={empty?.title ?? t('driver.today.emptyTitle')}
        description={empty?.description ?? t('driver.today.emptyBody')}
      />
    );
  return (
    <MobilePage title={title} onBack={onBack} banner={banner}>
      {body}
    </MobilePage>
  );
}
