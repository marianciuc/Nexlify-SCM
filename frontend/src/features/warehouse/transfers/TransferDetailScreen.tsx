import { Link } from '@tanstack/react-router';
import { ArrowLeft, Ban, Check, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  CANCELLABLE_TRANSFER,
  useCancelTransferMutation,
  useReceiveTransferMutation,
  useWarehouseTransferQuery,
  type WarehouseTransfer,
} from '@/api/warehouse/transfers';
import { OrderTimeline } from '@/components/domain/orders/OrderTimeline';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Notice } from '@/features/supplier/common';
import { formatAmount, formatDate, formatDateTime, formatMoney, formatQuantity, formatTime } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { useWarehouseError } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';

import { ReportDiscrepancyDialog } from './ReportDiscrepancyDialog';
import { documentPath, shortMm, transferTimeline } from './transfers-model';

/** SCR-314 Przesunięcie — szczegóły (84 SCR-314.01 Potwierdź przyjęcie, .02 Zgłoś rozbieżność, .03 Anuluj → DLG-011). */
export function TransferDetailScreen({ transferId }: { transferId: string }) {
  const { t } = useTranslation();
  const query = useWarehouseTransferQuery(transferId);
  const receive = useReceiveTransferMutation();
  const cancel = useCancelTransferMutation();
  const toError = useWarehouseError();
  const [discrepancyOpen, setDiscrepancyOpen] = React.useState(false);
  const [cancelOpen, setCancelOpen] = React.useState(false);

  const back = (
    <Link
      to='/supplier/inventory/transfers'
      className={buttonVariants({ variant: 'link', className: 'h-auto self-start px-0' })}
    >
      <ArrowLeft aria-hidden />
      {t('warehouse.transfers.detail.back')}
    </Link>
  );

  const transfer = query.data;
  if (!transfer) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('warehouse.transfers.detail.title', { number: transferId }) }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const inTransit = transfer.status === 'IN_TRANSIT';
  const cancellable = CANCELLABLE_TRANSFER.includes(transfer.status);
  const lastError = toError(receive.error ?? cancel.error);
  const route = `${transfer.from} → ${transfer.to}`;
  const docLink = (number: string, sign: '−' | '+') => (
    <a href={documentPath(number)} className='text-primary hover:underline'>
      {shortMm(number, sign)}
    </a>
  );

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('warehouse.transfers.detail.title', { number: transfer.number }),
          status: <StatusChip machine='transfer' status={transfer.status} size='md' />,
          meta: [transfer.productName, formatQuantity(transfer.quantity), route].join(' · '),
          actions:
            inTransit || cancellable ? (
              <>
                <Button variant='ghost' onClick={() => setCancelOpen(true)} disabled={!cancellable}>
                  <Ban aria-hidden />
                  {t('warehouse.transfers.detail.cancel')}
                </Button>
                <Button variant='outline' onClick={() => setDiscrepancyOpen(true)} disabled={!inTransit}>
                  <TriangleAlert aria-hidden />
                  {t('warehouse.transfers.detail.discrepancy')}
                </Button>
                <Button
                  onClick={() =>
                    receive.mutate(
                      { id: transfer.id },
                      { onSuccess: () => toast.success(t('warehouse.transfers.detail.received')) }
                    )
                  }
                  disabled={!inTransit}
                  loading={receive.isPending}
                >
                  <Check aria-hidden />
                  {t('warehouse.transfers.detail.confirm')}
                </Button>
              </>
            ) : undefined,
        }}
        above={lastError ? <OperationErrorBanner error={lastError} /> : <StateBanner transfer={transfer} />}
        aside={
          <>
            <Section title={t('warehouse.transfers.detail.settlement')}>
              <KeyValueList
                items={[
                  { label: t('warehouse.transfers.detail.price'), value: formatMoney(transfer.price) },
                  {
                    label: t('warehouse.transfers.detail.unitCost'),
                    value: t('warehouse.transfers.detail.unitCostValue', {
                      before: formatAmount(transfer.unitCostBefore),
                      after: formatMoney(transfer.unitCostAfter),
                      delta: formatMoney(
                        (Number(transfer.unitCostAfter) - Number(transfer.unitCostBefore)).toFixed(2)
                      ),
                    }),
                  },
                  {
                    label: t('warehouse.transfers.detail.documents'),
                    value: (
                      <>
                        {transfer.mmOut ? docLink(transfer.mmOut, '−') : t('warehouse.transfers.detail.mmOutPending')}
                        {' · '}
                        {transfer.mmIn ? docLink(transfer.mmIn, '+') : t('warehouse.transfers.detail.mmInPending')}
                      </>
                    ),
                  },
                ]}
              />
            </Section>
            <Section title={t('warehouse.transfers.detail.trip')}>
              {transfer.tripNo ? (
                <KeyValueList
                  items={[
                    {
                      label: t('warehouse.transfers.detail.trip'),
                      value: [transfer.tripNo, transfer.driverName].filter(Boolean).join(' · '),
                    },
                    {
                      label: t('warehouse.transfers.detail.vehicle'),
                      value: transfer.vehicle ? `${transfer.vehicle.plate} · ${transfer.vehicle.type}` : '—',
                    },
                    {
                      label: t('warehouse.transfers.detail.eta', { warehouse: transfer.to }),
                      value: transfer.eta ? formatTime(transfer.eta) : '—',
                    },
                  ]}
                />
              ) : (
                <p className='type-body text-muted-foreground'>
                  {transfer.neededBy
                    ? t('warehouse.transfers.detail.noTripNeededBy', { date: formatDate(transfer.neededBy) })
                    : t('warehouse.transfers.detail.noTrip')}
                </p>
              )}
            </Section>
          </>
        }
      >
        <Section title={t('warehouse.transfers.detail.timeline')}>
          <OrderTimeline steps={transferTimeline(transfer, t)} aria-label={t('warehouse.transfers.detail.timeline')} />
        </Section>
      </DetailPage>
      <ReportDiscrepancyDialog transfer={transfer} open={discrepancyOpen && inTransit} onOpenChange={setDiscrepancyOpen} />
      {/* DLG-011 confirmation of a hard-to-undo action. */}
      <ConfirmDialog
        open={cancelOpen}
        onOpenChange={setCancelOpen}
        type='destructive'
        title={t('warehouse.transfers.cancelDialog.title')}
        description={t('warehouse.transfers.cancelDialog.description', { number: transfer.number })}
        confirmLabel={t('warehouse.transfers.cancelDialog.confirm')}
        onConfirm={() =>
          cancel.mutateAsync({ id: transfer.id }).then(() => toast.success(t('warehouse.transfers.cancelDialog.done')))
        }
      />
    </>
  );
}

/** S1 IN_TRANSIT (132:38077), S2 RECEIVED_WITH_DISCREPANCY (132:40532), S3 FAILED (132:40732). */
function StateBanner({ transfer }: { transfer: WarehouseTransfer }) {
  const { t } = useTranslation();
  switch (transfer.status) {
    case 'IN_TRANSIT':
      return (
        <Notice tone='info' layout='banner' title={t('warehouse.transfers.banner.inTransit.title')}>
          {t('warehouse.transfers.banner.inTransit.text', {
            number: transfer.number,
            from: transfer.from,
            to: transfer.to,
            eta: transfer.eta ? formatDateTime(transfer.eta) : '—',
          })}
        </Notice>
      );
    case 'RECEIVED_WITH_DISCREPANCY':
      return (
        <Notice tone='warning' layout='banner' title={t('warehouse.transfers.banner.discrepancy.title')}>
          {t('warehouse.transfers.banner.discrepancy.text', {
            count: transfer.quantity - (transfer.receivedQuantity ?? transfer.quantity),
          })}
        </Notice>
      );
    case 'FAILED':
      return (
        <Notice tone='warning' layout='banner' title={t('warehouse.transfers.banner.failed.title')}>
          {t('warehouse.transfers.banner.failed.text', { from: transfer.from })}
        </Notice>
      );
    default:
      return null;
  }
}
