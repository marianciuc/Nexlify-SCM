import { Pencil, Plus, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { applyMarkup } from '@/api/catalog/seller-pricing-math';
import {
  offersPerRule,
  useMarkupRulesQuery,
  useRecalculatePricesMutation,
} from '@/api/catalog/seller-pricing-queries';
import type { MarkupRule } from '@/api/catalog/seller-pricing-types';
import { useSellerOffersQuery } from '@/api/catalog/seller-queries';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { formatMoney, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';


import { ruleScopeLabel } from './format';
import { MarkupRuleDialog } from './MarkupRuleDialog';

const money = (v: string) => formatMoney(v).replace(/\s?zł$/, '');

/** SCR-205 Reguły narzutu. 84: .01 Nowa reguła → DLG-205, .02 Przelicz ceny, .03 row → DLG-205. */
export function MarkupRulesScreen() {
  const { t } = useTranslation();
  const query = useMarkupRulesQuery();
  const offers = useSellerOffersQuery();
  const recalc = useRecalculatePricesMutation();
  const dialog = useUrlDialog('DLG-205');
  const [editing, setEditing] = React.useState<MarkupRule | null>(null);
  const rules = React.useMemo(() => query.data ?? [], [query.data]);
  const counts = React.useMemo(() => offersPerRule(rules, offers.data ?? []), [rules, offers.data]);

  const edit = React.useCallback(
    (rule: MarkupRule | null) => {
      setEditing(rule);
      dialog.openDialog();
    },
    [dialog],
  );

  const columns = React.useMemo<DataTableColumn<MarkupRule>[]>(
    () => [
      { id: 'scope', header: t('supplier.sales.markup.table.scope'), meta: { label: t('supplier.sales.markup.table.scope'), mobile: 'title' }, cell: ({ row }) => ruleScopeLabel(row.original, t, offers.data ?? []) },
      { id: 'markup', header: t('supplier.sales.markup.table.markup'), meta: { label: t('supplier.sales.markup.table.markup'), type: 'number', width: '90px' }, cell: ({ row }) => `${formatNumber(row.original.markupPct)}\u00a0%` },
      { id: 'min', header: t('supplier.sales.markup.table.minMargin'), meta: { label: t('supplier.sales.markup.table.minMargin'), type: 'number', width: '110px' }, cell: ({ row }) => `${formatNumber(row.original.minMarginPct)}\u00a0%` },
      {
        id: 'rounding',
        header: t('supplier.sales.markup.table.rounding'),
        meta: { label: t('supplier.sales.markup.table.rounding'), width: '140px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => t('supplier.sales.markup.roundingTo', { step: formatMoney(row.original.rounding) }),
      },
      {
        id: 'example',
        header: t('supplier.sales.markup.table.example'),
        meta: { label: t('supplier.sales.markup.table.example'), width: '220px' },
        cell: ({ row }) =>
          t('supplier.sales.markup.example', {
            cost: money(row.original.exampleCost),
            price: money(applyMarkup(row.original.exampleCost, row.original.markupPct, row.original.rounding)),
          }),
      },
      { id: 'offers', header: t('supplier.sales.markup.table.offers'), meta: { label: t('supplier.sales.markup.table.offers'), type: 'number', width: '80px', mobile: 'trailing' }, cell: ({ row }) => counts[row.original.id] ?? 0 },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => <ActionsCell label={t('supplier.sales.common.more')} actions={[{ label: t('supplier.sales.markup.edit'), icon: Pencil, onSelect: () => edit(row.original) }]} />,
      },
    ],
    [t, counts, edit, offers.data],
  );

  return (
    <>
      <ListPage
        header={{
          eyebrow: <BackLink to='/supplier/pricing'>{t('supplier.sales.markup.back')}</BackLink>,
          title: t('supplier.sales.markup.title'),
          subtitle: t('supplier.sales.markup.subtitle'),
          actions: (
            <>
              <Button
                variant='outline'
                loading={recalc.isPending}
                disabled={!rules.length}
                onClick={() => recalc.mutate(undefined, { onSuccess: (count) => toast.success(t('supplier.sales.markup.recalculated', { count })) })}
              >
                <RefreshCw aria-hidden />
                {t('supplier.sales.markup.recalculate')}
              </Button>
              <Button onClick={() => edit(null)}>
                <Plus aria-hidden />
                {t('supplier.sales.markup.new')}
              </Button>
            </>
          ),
        }}
        table={{
          label: t('supplier.sales.markup.table.label'),
          columns,
          data: rules,
          getRowId: (r) => r.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: (r) => edit(r),
          empty: (
            <EmptyState
              size='page'
              title={t('supplier.sales.markup.empty')}
              description={t('supplier.sales.markup.emptyText')}
              actions={
                <Button onClick={() => edit(null)}>
                  <Plus aria-hidden />
                  {t('supplier.sales.markup.new')}
                </Button>
              }
            />
          ),
        }}
      />
      <MarkupRuleDialog open={dialog.open} onOpenChange={dialog.onOpenChange} rule={editing} offersCount={counts} />
    </>
  );
}
