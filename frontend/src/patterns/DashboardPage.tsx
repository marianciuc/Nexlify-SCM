import * as React from 'react';

import { KpiGrid } from '@/components/data/KpiGrid';
import { PageHeader, type PageHeaderProps } from '@/components/layout/PageHeader';
import { cn } from '@/lib/utils';

export interface DashboardPageProps {
  /** Greeting + date line, actions (period, primary action). */
  header: Omit<PageHeaderProps, 'type'>;
  /** Full-width content between the header and the KPI row (state banners). */
  above?: React.ReactNode;
  /** KpiCard elements (4 × 262 at 1440). */
  kpis?: React.ReactNode;
  kpiLabel?: string;
  /** Chart cards, two per row (548 each). */
  charts?: React.ReactNode;
  /** Attention list / sections below the charts. */
  children?: React.ReactNode;
  className?: string;
}

/** PAT-05 Dashboard (26:2687): PageHeader + KPI row + 2-column charts + "Wymaga uwagi" sections. */
export function DashboardPage({ header, above, kpis, kpiLabel, charts, children, className }: DashboardPageProps) {
  return (
    <div data-slot='dashboard-page' className={cn('flex min-w-0 flex-col gap-5', className)}>
      <PageHeader type='list' {...header} />
      {above}
      {kpis ? <KpiGrid label={kpiLabel}>{kpis}</KpiGrid> : null}
      {charts ? <div className='grid min-w-0 grid-cols-1 gap-3 lg:grid-cols-2'>{charts}</div> : null}
      {children}
    </div>
  );
}
