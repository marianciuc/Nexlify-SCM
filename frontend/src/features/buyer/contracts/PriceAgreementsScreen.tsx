import { Link, useNavigate } from '@tanstack/react-router';
import { Tag } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/catalog/offers-pricing';
import { usePriceAgreementsQuery } from '@/api/orders/buyer-docs-queries';
import type { PriceAgreement } from '@/api/orders/buyer-docs-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDate, formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { daysUntil } from '../invoices/shared';
import { HintBox } from '../shared/Notice';

/**
 * SCR-124 Umowy cenowe (Figma 121:67324; E1 132:14965) — read only. 84: .01 row → expand details,
 * .02 Produkt → SCR-103.
 */
export function PriceAgreementsScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = usePriceAgreementsQuery();
  const [expanded, setExpanded] = React.useState<string | null>(null);
  const toggle = (a: PriceAgreement) => setExpanded((id) => (id === a.id ? null : a.id));
  const agreements = query.data ?? [];

  const columns = React.useMemo<DataTableColumn<PriceAgreement>[]>(
    () => [
      { id: 'seller', header: t('buyer.agreements.table.seller'), meta: { label: t('buyer.agreements.table.seller'), mobile: 'subtitle', width: '170px' }, cell: ({ row }) => row.original.sellerName },
      {
        id: 'product',
        header: t('buyer.agreements.table.product'),
        meta: { label: t('buyer.agreements.table.product'), mobile: 'title' },
        cell: ({ row }) => (
          <Link
            to='/buyer/catalog/$masterProductId'
            params={{ masterProductId: row.original.masterProductId }}
            data-row-interactive=''
            onClick={(e) => e.stopPropagation()}
            className='block truncate text-foreground underline-offset-4 hover:text-primary hover:underline'
          >
            {row.original.productName}
          </Link>
        ),
      },
      { id: 'price', header: t('buyer.agreements.table.price'), meta: { label: t('buyer.agreements.table.price'), type: 'number', width: '100px' }, cell: ({ row }) => formatMoney(row.original.price) },
      {
        id: 'min',
        header: t('buyer.agreements.table.minQuantity'),
        meta: { label: t('buyer.agreements.table.minQuantity'), type: 'number', width: '100px' },
        cell: ({ row }) => formatQuantity(row.original.minQuantity, row.original.unit),
      },
      {
        id: 'period',
        header: t('buyer.agreements.table.period'),
        meta: { label: t('buyer.agreements.table.period'), width: '200px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => `${formatDate(row.original.validFrom)} – ${formatDate(row.original.validTo)}`,
      },
      {
        id: 'status',
        header: t('buyer.agreements.table.status'),
        meta: { label: t('buyer.agreements.table.status'), type: 'status', width: '160px', mobile: 'trailing' },
        cell: ({ row }) => <AgreementStatus agreement={row.original} />,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            actions={[
              { label: expanded === row.original.id ? t('buyer.agreements.actions.hide') : t('buyer.agreements.actions.details'), onSelect: () => toggle(row.original) },
              { label: t('buyer.agreements.actions.product'), onSelect: () => void navigate({ to: '/buyer/catalog/$masterProductId', params: { masterProductId: row.original.masterProductId } }) },
            ]}
          />
        ),
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t, expanded]
  );

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <ListPage
        header={{ title: t('buyer.agreements.title'), subtitle: t('buyer.agreements.subtitle') }}
        table={{
          label: t('buyer.agreements.table.label'),
          columns,
          data: agreements,
          getRowId: (a) => a.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: toggle,
          renderSubRow: (row) => (expanded === row.original.id ? <AgreementDetails agreement={row.original} /> : null),
          empty: <EmptyState size='page' title={t('buyer.agreements.empty')} description={t('buyer.agreements.emptyText')} />,
        }}
      />
      {agreements.length ? <HintBox icon={Tag}>{t('buyer.agreements.note')}</HintBox> : null}
    </div>
  );
}

function AgreementStatus({ agreement }: { agreement: PriceAgreement }) {
  const { t } = useTranslation();
  const days = daysUntil(agreement.validTo);
  if (days < 0 || agreement.status === 'EXPIRED') return <StatusChip tone='muted' label={t('buyer.agreements.status.EXPIRED')} />;
  if (days <= 45) return <StatusChip tone='warning' label={t('buyer.agreements.expiring', { count: days })} />;
  return <StatusChip tone='success' label={t('buyer.agreements.status.ACTIVE')} />;
}

function AgreementDetails({ agreement }: { agreement: PriceAgreement }) {
  const { t } = useTranslation();
  const saving = 1 - toGrosze(agreement.price) / toGrosze(agreement.catalogPrice);
  return (
    <div className='bg-muted/40 px-5 py-4'>
      <KeyValueList
        className='max-w-[640px]'
        items={[
          { id: 'number', label: t('buyer.agreements.details.number'), value: agreement.number, mono: true },
          { id: 'catalog', label: t('buyer.agreements.details.catalogPrice'), value: formatMoney(agreement.catalogPrice) },
          { id: 'saving', label: t('buyer.agreements.details.saving'), value: `${formatNumber(saving * 100, { maximumFractionDigits: 1 })}\u00a0%` },
          { id: 'signed', label: t('buyer.agreements.details.signedBy'), value: agreement.signedBy },
          { id: 'terms', label: t('buyer.agreements.details.terms'), value: agreement.terms },
        ]}
      />
    </div>
  );
}
