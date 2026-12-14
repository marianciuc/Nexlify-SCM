import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { StatusChip } from '@/components/status/StatusChip';
import { cn } from '@/lib/utils';

/** Text that wraps instead of truncating: names of counterparties and products (no horizontal scroll at 1280 px). */
export function WrapCell({
  children,
  secondary,
  className,
}: {
  children: React.ReactNode;
  secondary?: React.ReactNode;
  className?: string;
}) {
  return (
    <span className={cn('block min-w-0 whitespace-normal break-words', className)}>
      {children}
      {secondary ? (
        <span className='type-caption block text-muted-foreground'>{secondary}</span>
      ) : null}
    </span>
  );
}

/** Customer / supplier chips of a counterparty. */
export function KindChips({ isCustomer, isSupplier }: { isCustomer: boolean; isSupplier: boolean }) {
  const { t } = useTranslation();
  return (
    <span className='flex flex-wrap gap-1'>
      {isCustomer ? <StatusChip tone='info' label={t('trade.kind.CUSTOMER')} /> : null}
      {isSupplier ? <StatusChip tone='neutral' label={t('trade.kind.SUPPLIER')} /> : null}
    </span>
  );
}
