import { useNavigate } from '@tanstack/react-router';
import { Eye, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { contractStatus } from '@/api/catalog/seller-pricing-math';
import { useContractsQuery } from '@/api/catalog/seller-pricing-queries';
import type { PriceContract } from '@/api/catalog/seller-pricing-types';
import { useSellerOffersQuery } from '@/api/catalog/seller-queries';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { BackLink } from '@/components/navigation/BackLink';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { formatMoney, formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { periodLabel } from '../pricing/format';

import { ContractDialog } from './ContractDialog';
import { ContractStatusChip } from './ContractStatusChip';

interface ContractRow {
  key: string;
  contract: PriceContract;
  productName: string;
  unit: string;
  netPrice: string;
  minQty: number;
}

/** SCR-215 Umowy cenowe: one row per contract line. 84: .01 Nowa umowa → DLG-210, .02 row → SCR-216. */
export function ContractsScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useContractsQuery();
  const offers = useSellerOffersQuery();
  const dialog = useUrlDialog('DLG-210');

  const rows = React.useMemo<ContractRow[]>(
    () =>
      (query.data ?? []).flatMap((c) =>
        c.lines.map((line) => {
          const offer = offers.data?.find((o) => o.id === line.offerId);
          return { key: `${c.id}-${line.offerId}`, contract: c, productName: offer?.productName ?? line.offerId, unit: offer?.unit ?? 'szt.', netPrice: line.netPrice, minQty: line.minQty };
        }),
      ),
    [query.data, offers.data],
  );
  const open = React.useCallback(
    (row: ContractRow) => void navigate({ to: '/supplier/pricing/contracts/$contractId', params: { contractId: row.contract.id } }),
    [navigate],
  );

  const columns = React.useMemo<DataTableColumn<ContractRow>[]>(
    () => [
      { id: 'buyer', header: t('supplier.sales.contracts.table.buyer'), meta: { label: t('supplier.sales.contracts.table.buyer'), mobile: 'title', width: '220px' }, cell: ({ row }) => row.original.contract.buyer },
      { id: 'product', header: t('supplier.sales.contracts.table.product'), meta: { label: t('supplier.sales.contracts.table.product'), mobile: 'subtitle' }, cell: ({ row }) => <span className='block truncate'>{row.original.productName}</span> },
      { id: 'price', header: t('supplier.sales.contracts.table.price'), meta: { label: t('supplier.sales.contracts.table.price'), type: 'number', width: '100px' }, cell: ({ row }) => formatMoney(row.original.netPrice) },
      { id: 'qty', header: t('supplier.sales.contracts.table.minQty'), meta: { label: t('supplier.sales.contracts.table.minQty'), type: 'number', width: '110px' }, cell: ({ row }) => formatQuantity(row.original.minQty, row.original.unit) },
      {
        id: 'period',
        header: t('supplier.sales.contracts.table.period'),
        meta: { label: t('supplier.sales.contracts.table.period'), width: '220px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => periodLabel(row.original.contract.validFrom, row.original.contract.validTo, t),
      },
      {
        id: 'status',
        header: t('supplier.sales.contracts.table.status'),
        meta: { label: t('supplier.sales.contracts.table.status'), width: '130px', mobile: 'trailing' },
        cell: ({ row }) => <ContractStatusChip status={contractStatus(row.original.contract)} from={row.original.contract.validFrom} />,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => <ActionsCell label={t('supplier.sales.common.more')} actions={[{ label: t('supplier.sales.contracts.open'), icon: Eye, onSelect: () => open(row.original) }]} />,
      },
    ],
    [t, open],
  );

  return (
    <>
      <ListPage
        header={{
          eyebrow: <BackLink to='/supplier/pricing'>{t('supplier.sales.markup.back')}</BackLink>,
          title: t('supplier.sales.contracts.title'),
          subtitle: t('supplier.sales.contracts.subtitle'),
          actions: (
            <Button onClick={dialog.openDialog}>
              <Plus aria-hidden />
              {t('supplier.sales.contracts.new')}
            </Button>
          ),
        }}
        table={{
          label: t('supplier.sales.contracts.table.label'),
          columns,
          data: rows,
          getRowId: (r) => r.key,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: open,
          empty: (
            <EmptyState
              size='page'
              title={t('supplier.sales.contracts.empty')}
              description={t('supplier.sales.contracts.emptyText')}
              actions={
                <Button onClick={dialog.openDialog}>
                  <Plus aria-hidden />
                  {t('supplier.sales.contracts.new')}
                </Button>
              }
            />
          ),
        }}
      />
      <ContractDialog open={dialog.open} onOpenChange={dialog.onOpenChange} contract={null} />
    </>
  );
}
