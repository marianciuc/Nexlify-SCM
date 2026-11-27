import { useNavigate } from '@tanstack/react-router';
import { Ban, FileText, Pencil, Plus, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fromGrosze, toGrosze } from '@/api/catalog/offers-pricing';
import { contractStatus } from '@/api/catalog/seller-pricing-math';
import { useContractQuery, useEndContractMutation } from '@/api/catalog/seller-pricing-queries';
import type { ContractLine } from '@/api/catalog/seller-pricing-types';
import { useSellerOffersQuery } from '@/api/catalog/seller-queries';
import type { SellerOffer } from '@/api/catalog/seller-types';
import { isApiError } from '@/api/http';
import { useSalesOrdersQuery } from '@/api/orders/sales-queries';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { IconList, IconListItem } from '@/components/data/IconList';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { formatDate, formatDateTime, formatMoney, formatQuantity } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { useSellerBuyers } from '../common/buyers';
import { periodLabel } from '../pricing/format';

import { ContractDialog } from './ContractDialog';
import { ContractStatusChip } from './ContractStatusChip';

interface OrderRow {
  id: string;
  number: string;
  placedAt: string;
  net: string;
  savings: string;
}

const HISTORY_ICON = { created: FileText, lineAdded: Plus, updated: RefreshCw, ended: Ban } as const;

/** SCR-216 Umowa — szczegóły. 84: .01 Edytuj → DLG-210, .02 Zakończ umowę → DLG-011. */
export function ContractDetailScreen({ contractId }: { contractId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useContractQuery(contractId);
  const sellerBuyers = useSellerBuyers();
  const offers = useSellerOffersQuery();
  const orders = useSalesOrdersQuery();
  const end = useEndContractMutation();
  const edit = useUrlDialog('DLG-210');
  const endDialog = useUrlDialog('DLG-011');
  const contract = query.data;
  const back = <BackLink to='/supplier/pricing/contracts'>{t('supplier.sales.contractDetail.back')}</BackLink>;

  const offerOf = React.useCallback((id: string): SellerOffer | undefined => offers.data?.find((o) => o.id === id), [offers.data]);

  const lineColumns = React.useMemo<DataTableColumn<ContractLine>[]>(
    () => [
      { id: 'product', header: t('supplier.sales.contractDetail.lines.product'), meta: { label: t('supplier.sales.contractDetail.lines.product'), mobile: 'title' }, cell: ({ row }) => offerOf(row.original.offerId)?.productName ?? row.original.offerId },
      { id: 'price', header: t('supplier.sales.contractDetail.lines.price'), meta: { label: t('supplier.sales.contractDetail.lines.price'), type: 'number', width: '110px' }, cell: ({ row }) => formatMoney(row.original.netPrice) },
      { id: 'qty', header: t('supplier.sales.contractDetail.lines.minQty'), meta: { label: t('supplier.sales.contractDetail.lines.minQty'), type: 'number', width: '110px' }, cell: ({ row }) => formatQuantity(row.original.minQty, offerOf(row.original.offerId)?.unit ?? 'szt.') },
      {
        id: 'list',
        header: t('supplier.sales.contractDetail.lines.listPrice'),
        meta: { label: t('supplier.sales.contractDetail.lines.listPrice'), type: 'number', width: '130px', mobile: 'trailing' },
        cell: ({ row }) => {
          const o = offerOf(row.original.offerId);
          return o ? formatMoney(o.netPrice) : '—';
        },
      },
    ],
    [t, offerOf],
  );

  const orderRows = React.useMemo<OrderRow[]>(() => {
    if (!contract) return [];
    return (orders.data ?? [])
      .filter((o) => o.buyer.name === contract.buyer && o.stage !== 'cancelled')
      .flatMap((o) => {
        let savings = 0;
        let matched = false;
        for (const line of o.lines) {
          const cl = contract.lines.find((l) => offerOf(l.offerId)?.gtin === line.gtin);
          if (!cl) continue;
          matched = true;
          if (line.quantity >= cl.minQty) savings += Math.max(0, toGrosze(offerOf(cl.offerId)!.netPrice) - toGrosze(cl.netPrice)) * line.quantity;
        }
        return matched ? [{ id: o.id, number: o.number, placedAt: o.placedAt, net: o.goodsNet, savings: fromGrosze(savings) }] : [];
      });
  }, [contract, orders.data, offerOf]);

  const orderColumns = React.useMemo<DataTableColumn<OrderRow>[]>(
    () => [
      { id: 'number', header: t('supplier.sales.contractDetail.orders.order'), meta: { label: t('supplier.sales.contractDetail.orders.order'), type: 'mono', mobile: 'title' }, cell: ({ row }) => row.original.number },
      { id: 'date', header: t('supplier.sales.contractDetail.orders.date'), meta: { label: t('supplier.sales.contractDetail.orders.date'), width: '120px' }, cell: ({ row }) => formatDate(row.original.placedAt) },
      { id: 'net', header: t('supplier.sales.contractDetail.orders.net'), meta: { label: t('supplier.sales.contractDetail.orders.net'), type: 'number', width: '130px' }, cell: ({ row }) => formatMoney(row.original.net) },
      { id: 'savings', header: t('supplier.sales.contractDetail.orders.savings'), meta: { label: t('supplier.sales.contractDetail.orders.savings'), type: 'number', width: '180px', mobile: 'trailing' }, cell: ({ row }) => formatMoney(row.original.savings) },
    ],
    [t],
  );

  if (!contract) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('supplier.sales.contractDetail.title', { number: decodeURIComponent(contractId) }) }}
        state={
          query.isError
            ? {
                type: notFound ? 'notFound' : 'error',
                title: notFound ? t('supplier.sales.contractDetail.notFound') : undefined,
                onRetry: notFound ? undefined : () => void query.refetch(),
                onBack: () => void navigate({ to: '/supplier/pricing/contracts' }),
              }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const status = contractStatus(contract);
  const legal = sellerBuyers.find((b) => b.name === contract.buyer)?.legalName ?? contract.buyer;
  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: t('supplier.sales.contractDetail.title', { number: contract.number }),
        status: <ContractStatusChip size='md' status={status} from={contract.validFrom} />,
        meta: `${legal} · ${periodLabel(contract.validFrom, contract.validTo, t)}`,
        actions:
          status === 'ENDED' ? undefined : (
            <>
              <Button variant='outline' onClick={endDialog.openDialog}>
                <Ban aria-hidden />
                {t('supplier.sales.contractDetail.end')}
              </Button>
              <Button onClick={edit.openDialog}>
                <Pencil aria-hidden />
                {t('supplier.sales.contractDetail.edit')}
              </Button>
            </>
          ),
      }}
      aside={
        <Section title={t('supplier.sales.contractDetail.history.title')} contentClassName='py-1'>
          <IconList label={t('supplier.sales.contractDetail.history.title')}>
            {contract.history.map((h, i) => (
              <IconListItem truncate
                key={`${h.at}-${i}`}
                icon={HISTORY_ICON[h.event]}
                title={t(`supplier.sales.contractDetail.history.${h.event}`, { subject: h.subject ?? '' })}
                caption={`${formatDateTime(h.at).split(',')[0]} · ${h.by}`}
              />
            ))}
          </IconList>
        </Section>
      }
      asideLabel={t('supplier.sales.contractDetail.history.title')}
    >
      <Section title={t('supplier.sales.contractDetail.lines.title')} contentClassName='pt-3'>
        <DataTable label={t('supplier.sales.contractDetail.lines.title')} columns={lineColumns} data={contract.lines} getRowId={(l) => l.offerId} />
      </Section>
      <Section title={t('supplier.sales.contractDetail.orders.title')} contentClassName='pt-3'>
        <DataTable
          label={t('supplier.sales.contractDetail.orders.title')}
          columns={orderColumns}
          data={orderRows}
          getRowId={(r) => r.id}
          loading={orders.isLoading}
          onRowClick={(r) => void navigate({ to: '/supplier/orders/$orderId', params: { orderId: r.id } })}
          empty={<EmptyState size='inline' title={t('supplier.sales.contractDetail.orders.empty')} />}
        />
      </Section>
      <ContractDialog open={edit.open} onOpenChange={edit.onOpenChange} contract={contract} />
      <ConfirmDialog
        open={endDialog.open}
        onOpenChange={endDialog.onOpenChange}
        type='destructive'
        title={t('supplier.sales.contractDetail.endDialog.title', { number: contract.number })}
        description={t('supplier.sales.contractDetail.endDialog.text', { buyer: contract.buyer })}
        confirmLabel={t('supplier.sales.contractDetail.end')}
        cancelLabel={t('supplier.sales.contractDetail.endDialog.keep')}
        onConfirm={() =>
          end.mutateAsync({ id: contract.id }).then(() => {
            endDialog.closeDialog();
            toast.success(t('supplier.sales.contractDetail.endDialog.toast'));
          })
        }
      />
    </DetailPage>
  );
}

