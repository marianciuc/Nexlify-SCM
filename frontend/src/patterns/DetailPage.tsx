import * as React from 'react';

import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader, type PageHeaderProps } from '@/components/layout/PageHeader';
import { cn } from '@/lib/utils';

import { StateFrame, type StateFrameProps } from './StateFrame';

export interface DetailPageProps {
  /** PageHeader Type=Detail: back, document number (mono), status chip, meta row, actions. */
  header: Omit<PageHeaderProps, 'type'>;
  /** Line tabs (Przegląd / Pozycje / Dostawy / Dokumenty / Historia). */
  tabs?: React.ReactNode;
  /** Main column (736 at 1440): alerts, items, documents. */
  children: React.ReactNode;
  /** Side column (360): payment, timeline, totals. */
  aside?: React.ReactNode;
  stickyAside?: boolean;
  asideLabel?: string;
  /** Whole-page state instead of the content (loading / error / notFound / noPermission). */
  state?: StateFrameProps | null;
  className?: string;
}

/** PAT-03 Detail page (25:1972): PageHeader Detail + Tabs + 2-column DetailLayout. Composition only. */
export function DetailPage({ header, tabs, children, aside, stickyAside, asideLabel, state, className }: DetailPageProps) {
  return (
    <div data-slot='detail-page' className={cn('flex min-w-0 flex-col gap-6', className)}>
      <PageHeader type='detail' {...header} />
      {state ? (
        <StateFrame loadingPreset='card' loadingCount={3} {...state} />
      ) : (
        <>
          {tabs}
          <DetailLayout aside={aside} stickyAside={stickyAside} asideLabel={asideLabel}>
            {children}
          </DetailLayout>
        </>
      )}
    </div>
  );
}
