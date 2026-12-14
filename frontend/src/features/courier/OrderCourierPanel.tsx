import { Link, useNavigate } from '@tanstack/react-router';
import { Send } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCourierListQuery } from '@/api/logistics/courier';
import { useCounterpartyQuery, type SalesOrder } from '@/api/trade';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { formatDateTime } from '@/lib/format';

import { useCourierAccess } from './access';
import { CourierStatusChip } from './CourierStatusChip';
import { CreateParcelDialog } from './CreateParcelDialog';
import { prefillFromSalesOrder } from './sales-prefill';

/**
 * "Kurier" on a sales order: the parcels sent for it and "Wyślij kurierem" (the form opens with the order, the customer
 * and its address filled in). Hidden without the COURIERS module / a permitted role.
 */
export function OrderCourierPanel({ order }: { order: SalesOrder }) {
  const { t } = useTranslation();
  const allowed = useCourierAccess();
  const sent = order.status !== 'DRAFT' && order.status !== 'CANCELLED';
  const query = useCourierListQuery({ salesOrderId: order.id, limit: 50 }, allowed && sent);
  const counterparty = useCounterpartyQuery(allowed && sent ? order.counterpartyId : undefined);
  const navigate = useNavigate();
  const [open, setOpen] = React.useState(false);
  if (!allowed || !sent) return null;
  const parcels = Array.isArray(query.data) ? query.data : [];
  return (
    <>
      <Section
        title={t('courier.salesOrder.title')}
        data-testid='order-courier-panel'
        actions={
          <Button type='button' size='sm' variant='outline' onClick={() => setOpen(true)}>
            <Send aria-hidden />
            {t('courier.salesOrder.send')}
          </Button>
        }
      >
        {query.isLoading ? (
          <p className='type-body text-muted-foreground'>{t('courier.form.loading')}</p>
        ) : parcels.length === 0 ? (
          <p className='type-body text-muted-foreground'>{t('courier.salesOrder.empty')}</p>
        ) : (
          <ul className='flex flex-col divide-y divide-border' data-testid='order-courier-list'>
            {parcels.map(p => (
              <li key={p.id} className='flex flex-wrap items-center gap-x-4 gap-y-1 py-2'>
                <Link to='/supplier/couriers/$id' params={{ id: p.id }} className='type-mono text-primary hover:underline'>
                  {p.number}
                </Link>
                <CourierStatusChip status={p.status} />
                <span className='type-body'>{p.receiverName}</span>
                <span className='type-caption text-muted-foreground'>
                  {p.trackingNumber ?? t('courier.detail.trackingPending')} · {formatDateTime(p.createdAt)}
                </span>
              </li>
            ))}
          </ul>
        )}
      </Section>
      <CreateParcelDialog
        open={open}
        onOpenChange={setOpen}
        initial={prefillFromSalesOrder(order, counterparty.data)}
        sourceLabel={t('courier.salesOrder.source', { number: order.number ?? '' })}
        onCreated={p => void navigate({ to: '/supplier/couriers/$id', params: { id: p.id } })}
      />
    </>
  );
}
