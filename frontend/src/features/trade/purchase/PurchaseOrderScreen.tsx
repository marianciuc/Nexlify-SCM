import { Link, useNavigate } from '@tanstack/react-router';
import { Ban, Check, FileDown, PackagePlus, Send, XCircle } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  usePurchaseOrderAction,
  usePurchaseOrderPdf,
  usePurchaseOrderQuery,
  useReceivePurchaseOrder,
  useSavePurchaseOrder,
  type PurchaseOrder,
  type PurchaseOrderVerb,
} from '@/api/trade';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { formatDate, fromIsoDay, toIsoDay } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { documentTarget } from '../../warehouse/documents/doc-meta';
import { CounterpartyPicker } from '../counterparties/CounterpartyPicker';
import { clearOrderFlash, peekOrderFlash, setOrderFlash } from '../orders/order-flash';
import { dateInRange, OrderDocuments, orderMoney, OrderStatusChip, WithReason } from '../orders/order-ui';
import { useTradeError } from '../trade-errors';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

import { isSavedLine, lineInvalid, purchaseLineFromServer, sumPurchaseLines, toPurchaseLineInput, type PurchaseLineDraft } from './order-model';
import { PurchaseOrderLinesTable } from './PurchaseOrderLinesTable';

/** `new` in the URL = an order that does not exist yet. */
export const NEW_PURCHASE_ORDER = 'new';

/** SCR-T09 Zamówienie do dostawcy. */
export function PurchaseOrderScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const isNew = orderId === NEW_PURCHASE_ORDER;
  const query = usePurchaseOrderQuery(isNew ? undefined : orderId);
  const { canManagePurchases } = useTradeAccess();
  const back = (
    <BackLink to={TRADE_PATHS.purchaseOrders} variant='link'>
      {t('trade.purchase.back')}
    </BackLink>
  );
  // `/new` is for those who may write; the others have no empty form to look at
  if (isNew && !canManagePurchases) {
    return (
      <DetailPage header={{ eyebrow: back, title: t('trade.purchase.title') }} state={{ type: 'noPermission' }}>
        {null}
      </DetailPage>
    );
  }
  if (!isNew && !query.data) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('trade.purchase.title') }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError && !missing
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }
  return <PurchaseOrderView key={orderId} order={query.data ?? null} back={back} />;
}

const today = () => toIsoDay(new Date());

function PurchaseOrderView({ order: loaded, back }: { order: PurchaseOrder | null; back: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canManagePurchases, canManageDocs, canSeePrices, canPdf } = useTradeAccess();
  const toError = useTradeError();
  const save = useSavePurchaseOrder();
  const send = usePurchaseOrderAction('send');
  const cancel = usePurchaseOrderAction('cancel');
  const close = usePurchaseOrderAction('close');
  const receive = useReceivePurchaseOrder();
  const warehouses = useSellerWarehousesQuery();

  const [order, setOrder] = React.useState<PurchaseOrder | null>(loaded);
  React.useEffect(() => {
    if (loaded && order && loaded.status !== 'DRAFT') setOrder(loaded);
  }, [loaded]); // eslint-disable-line react-hooks/exhaustive-deps
  const pdf = usePurchaseOrderPdf(order?.id, order?.number);

  const status = order?.status ?? 'DRAFT';
  const editable = canManagePurchases && (order === null || order.status === 'DRAFT');

  const [counterpartyId, setCounterpartyId] = React.useState(order?.counterpartyId ?? '');
  const [warehouseId, setWarehouseId] = React.useState(order?.warehouseId ?? '');
  const [orderDate, setOrderDate] = React.useState(order?.orderDate ?? today());
  const [expectedDate, setExpectedDate] = React.useState(order?.expectedDate ?? '');
  const [supplierRef, setSupplierRef] = React.useState(order?.supplierRef ?? '');
  const [note, setNote] = React.useState(order?.note ?? '');
  const [lines, setLines] = React.useState<PurchaseLineDraft[]>(() => (order?.lines ?? []).map(purchaseLineFromServer));
  const [submitted, setSubmitted] = React.useState(false);
  const [confirming, setConfirming] = React.useState<null | 'cancel' | 'close'>(null);
  // an error of the screen of `/new` that waited for the screen of the order (see order-flash.ts)
  const [flash, setFlash] = React.useState<unknown>(() => peekOrderFlash(loaded?.id));
  React.useEffect(() => clearOrderFlash(loaded?.id), []); // eslint-disable-line react-hooks/exhaustive-deps

  const whOptions = warehouses.data ?? [];
  React.useEffect(() => {
    if (!order && !warehouseId && whOptions.length === 1) setWarehouseId(whOptions[0]!.id);
  }, [order, warehouseId, whOptions]);

  const errors = {
    counterparty: counterpartyId ? undefined : t('trade.purchase.form.required'),
    warehouse: warehouseId ? undefined : t('trade.purchase.form.required'),
    orderDate: !orderDate || !dateInRange(orderDate) ? t('trade.purchase.form.dateRange') : undefined,
    expectedDate: !dateInRange(expectedDate)
      ? t('trade.purchase.form.dateRange')
      : expectedDate && orderDate && expectedDate < orderDate
        ? t('trade.purchase.form.expectedBeforeOrder')
        : undefined,
  };
  const invalid = Object.values(errors).some(Boolean) || lines.some(lineInvalid);

  const hydrate = (saved: PurchaseOrder) => {
    setOrder(saved);
    setLines(saved.lines.map(purchaseLineFromServer));
    setExpectedDate(saved.expectedDate ?? '');
  };

  const persist = async (): Promise<PurchaseOrder | null> => {
    setSubmitted(true);
    if (invalid) return null;
    try {
      const saved = await save.mutateAsync({
        id: order?.id,
        counterpartyId,
        warehouseId,
        orderDate,
        expectedDate: expectedDate || null,
        supplierRef: supplierRef.trim() || null,
        note: note.trim() || null,
        lines: lines.map(toPurchaseLineInput),
      });
      hydrate(saved);
      return saved;
    } catch {
      return null;
    }
  };

  /** A new action starts: what the earlier ones reported is no longer true. */
  const clearErrors = () => {
    save.reset();
    send.reset();
    cancel.reset();
    close.reset();
    receive.reset();
    pdf.reset();
    setFlash(null);
  };

  const onSave = async () => {
    clearErrors();
    const saved = await persist();
    if (!saved) return;
    toast.success(t('trade.purchase.saved'));
    if (!order) void navigate({ to: TRADE_PATHS.purchaseOrder(saved.id), replace: true });
  };

  const onSend = async () => {
    clearErrors();
    const created = !order;
    const saved = await persist();
    if (!saved) return;
    try {
      const done = await send.mutateAsync(saved.id);
      setOrder(done);
      toast.success(t('trade.purchase.sent', { number: done.number ?? '' }));
    } catch (error) {
      // the draft exists now: its screen shows the server's refusal (this one is about to be left)
      if (created) setOrderFlash(saved.id, error);
    }
    if (created) void navigate({ to: TRADE_PATHS.purchaseOrder(saved.id), replace: true });
  };

  const draftDoc = order?.documents.some(d => d.status === 'DRAFT') ?? false;
  const docReason = draftDoc ? t('trade.purchase.actions.draftDocOpen') : null;
  const onReceive = () => {
    if (!order) return;
    clearErrors();
    receive.mutate(order.id, {
      onSuccess: ({ documentId }) => {
        toast.success(t('trade.purchase.receive.created'));
        void navigate(documentTarget({ id: documentId, type: 'PZ', status: 'DRAFT' }));
      },
    });
  };

  const runVerb = async (verb: Exclude<PurchaseOrderVerb, 'send'>) => {
    if (!order) return;
    setFlash(null);
    const done = await (verb === 'cancel' ? cancel : close).mutateAsync(order.id);
    setOrder(done);
    toast.success(t(`trade.purchase.${verb === 'cancel' ? 'cancelled' : 'closed'}`, { number: done.number ?? '' }));
  };

  // a failed cancel / close is shown in its dialog only
  const failure = save.error ?? send.error ?? receive.error ?? pdf.error ?? flash;
  const receiveForbidden = isApiError(receive.error) && receive.error.status === 403;
  const banner = failure && !receiveForbidden ? toError(failure) : null;
  const pending = save.isPending || send.isPending;
  const title = order?.number ?? t(order ? 'trade.purchase.draftTitle' : 'trade.purchase.newTitle');
  useCrumbLabel(title);

  const readLines = React.useMemo(() => (order?.lines ?? []).map(purchaseLineFromServer), [order]);
  const shownLines = editable ? lines : readLines;
  const sums = sumPurchaseLines(lines);
  // the totals are the server's while the lines are as saved; any edit turns them into an estimate
  const estimating = editable && (!order || lines.length !== order.lines.length || lines.some(l => !isSavedLine(l)));
  const showReceived = Boolean(order) && status !== 'DRAFT';
  const canReceive = status === 'SENT' || status === 'PARTIALLY_RECEIVED';
  const view = order;

  const headerActions = (
    <>
      {editable ? (
        <>
          <Button type='button' variant='outline' loading={save.isPending} disabled={pending} onClick={() => void onSave()}>
            <Check aria-hidden />
            {t('trade.purchase.actions.save')}
          </Button>
          <Button type='button' loading={send.isPending} disabled={pending} onClick={() => void onSend()}>
            <Send aria-hidden />
            {t('trade.purchase.actions.send')}
          </Button>
        </>
      ) : null}
      {/* the PDF exists for a numbered order only (after "Wyślij") and needs the PDF permission */}
      {order?.number && canPdf ? (
        <Button type='button' variant='outline' loading={pdf.isPending} onClick={() => pdf.mutate()}>
          <FileDown aria-hidden />
          {t('trade.purchase.actions.pdf')}
        </Button>
      ) : null}
      {order && canReceive && (canManagePurchases || canManageDocs) ? (
        <WithReason reason={!canManageDocs ? t('trade.purchase.receive.needsWarehouseRole') : docReason}>
          <Button type='button' loading={receive.isPending} disabled={!canManageDocs || draftDoc} onClick={onReceive}>
            <PackagePlus aria-hidden />
            {t('trade.purchase.actions.receive')}
          </Button>
        </WithReason>
      ) : null}
      {order && canManagePurchases && status === 'PARTIALLY_RECEIVED' ? (
        <WithReason reason={docReason}>
          <Button type='button' variant='outline' disabled={draftDoc} onClick={() => setConfirming('close')}>
            <XCircle aria-hidden />
            {t('trade.purchase.actions.close')}
          </Button>
        </WithReason>
      ) : null}
      {order && canManagePurchases && (status === 'DRAFT' || status === 'SENT') ? (
        <WithReason reason={docReason}>
          <Button type='button' variant='outline' disabled={draftDoc || pending} onClick={() => setConfirming('cancel')}>
            <Ban aria-hidden />
            {t('trade.purchase.actions.cancel')}
          </Button>
        </WithReason>
      ) : null}
    </>
  );

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title,
          monoTitle: Boolean(order?.number),
          status: order ? <OrderStatusChip status={status} size='md' /> : undefined,
          subtitle: order ? undefined : t('trade.purchase.newSubtitle'),
          actions: headerActions,
        }}
        above={
          <>
            {!canManagePurchases ? (
              <Notice tone='info' layout='banner' title={t('trade.purchase.readOnly.title')}>
                {t('trade.purchase.readOnly.text')}
              </Notice>
            ) : null}
            {status === 'CANCELLED' && canPdf && order?.number ? (
              <Notice tone='neutral' layout='banner' title={t('trade.purchase.cancelledNotice.title')}>
                {t('trade.purchase.cancelledNotice.text')}
              </Notice>
            ) : null}
            {banner ? (
              <Notice tone='danger' layout='banner' title={banner.title} role='alert'>
                {banner.description}
              </Notice>
            ) : null}
            {receiveForbidden ? (
              <Notice tone='danger' layout='banner' title={t('trade.purchase.receive.forbiddenTitle')} role='alert'>
                {t('trade.purchase.receive.needsWarehouseRole')}
              </Notice>
            ) : null}
          </>
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <div className={canSeePrices ? 'grid min-w-0 items-start gap-5 lg:grid-cols-[minmax(0,1fr)_20rem]' : 'min-w-0'}>
          <Section title={t('trade.purchase.form.header')}>
            {editable ? (
              <form
                noValidate
                onSubmit={e => {
                  e.preventDefault();
                  void onSave();
                }}
                className='grid gap-4 sm:grid-cols-2'
              >
                <Field label={t('trade.purchase.form.counterparty')} required error={submitted ? errors.counterparty : undefined} className='sm:col-span-2'>
                  <CounterpartyPicker
                    value={counterpartyId || null}
                    kind='SUPPLIER'
                    clearable={false}
                    aria-label={t('trade.purchase.form.counterparty')}
                    onChange={c => c && setCounterpartyId(c.id)}
                  />
                </Field>
                <Field label={t('trade.purchase.form.warehouse')} required error={submitted ? errors.warehouse : undefined}>
                  <Select value={warehouseId} onValueChange={setWarehouseId}>
                    <SelectTrigger className='w-full min-w-0' aria-label={t('trade.purchase.form.warehouse')}>
                      <SelectValue placeholder={t('trade.purchase.form.warehousePlaceholder')} />
                    </SelectTrigger>
                    <SelectContent>
                      {whOptions.map(w => (
                        <SelectItem key={w.id} value={w.id}>
                          {w.code} · {w.name}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                </Field>
                <Field label={t('trade.purchase.form.orderDate')} required error={submitted ? errors.orderDate : undefined}>
                  <DatePicker
                    mode='single'
                    value={orderDate ? fromIsoDay(orderDate) : undefined}
                    onChange={date => setOrderDate(date ? toIsoDay(date) : '')}
                    aria-label={t('trade.purchase.form.orderDate')}
                  />
                </Field>
                <Field label={t('trade.purchase.form.expectedDate')} hint={t('trade.purchase.form.expectedDateHint')} error={submitted ? errors.expectedDate : undefined}>
                  <DatePicker
                    mode='single'
                    value={expectedDate ? fromIsoDay(expectedDate) : undefined}
                    onChange={date => setExpectedDate(date ? toIsoDay(date) : '')}
                    placeholder={t('trade.purchase.form.noDate')}
                    aria-label={t('trade.purchase.form.expectedDate')}
                  />
                </Field>
                <Field label={t('trade.purchase.form.supplierRef')}>
                  <Input value={supplierRef} onChange={e => setSupplierRef(e.target.value)} maxLength={80} aria-label={t('trade.purchase.form.supplierRef')} />
                </Field>
                <Field label={t('trade.purchase.form.note')} className='sm:col-span-2'>
                  <Textarea value={note} onChange={e => setNote(e.target.value)} maxLength={2000} rows={2} aria-label={t('trade.purchase.form.note')} />
                </Field>
              </form>
            ) : view ? (
              <KeyValueList
                items={[
                  {
                    id: 'counterparty',
                    label: t('trade.purchase.form.counterparty'),
                    value: (
                      <Link to={TRADE_PATHS.counterparty(view.counterpartyId)} className='text-primary hover:underline'>
                        {view.counterpartyName}
                      </Link>
                    ),
                  },
                  { id: 'warehouse', label: t('trade.purchase.form.warehouse'), value: view.warehouseCode ?? view.warehouseId },
                  { id: 'orderDate', label: t('trade.purchase.form.orderDate'), value: formatDate(view.orderDate) },
                  ...(view.expectedDate ? [{ id: 'expected', label: t('trade.purchase.form.expectedDate'), value: formatDate(view.expectedDate) }] : []),
                  ...(view.supplierRef ? [{ id: 'ref', label: t('trade.purchase.form.supplierRef'), value: view.supplierRef }] : []),
                  ...(view.note ? [{ id: 'note', label: t('trade.purchase.form.note'), value: view.note }] : []),
                ]}
              />
            ) : null}
          </Section>
          {canSeePrices ? (
            <Section title={t('trade.purchase.totals.title')}>
              <KeyValueList
                items={[
                  { id: 'net', label: t('trade.purchase.totals.net'), value: orderMoney(estimating ? sums.net : view?.totalNet) },
                  { id: 'vat', label: t('trade.purchase.totals.vat'), value: orderMoney(estimating ? sums.vat : view?.totalVat) },
                  { id: 'gross', label: t('trade.purchase.totals.gross'), value: orderMoney(estimating ? sums.gross : view?.totalGross) },
                ]}
              />
              {estimating ? <p className='type-caption mt-3 text-muted-foreground'>{t('trade.orders.estimateTotals')}</p> : null}
              {editable && sums.unpriced > 0 ? (
                <p className='type-caption mt-3 text-muted-foreground'>{t('trade.purchase.totals.unpriced', { value: sums.unpriced })}</p>
              ) : null}
            </Section>
          ) : null}
          </div>

          <Section title={t('trade.purchase.lines.title')}>
            <PurchaseOrderLinesTable
              lines={shownLines}
              onChange={editable ? setLines : undefined}
              showPrices={canSeePrices}
              showReceived={showReceived}
              showErrors={submitted}
            />
          </Section>

          {order ? (
            <Section title={t('trade.purchase.documents')}>
              <OrderDocuments documents={order.documents} />
            </Section>
          ) : null}
        </div>
      </DetailPage>
      <ConfirmDialog
        open={confirming !== null}
        onOpenChange={next => {
          if (next) return;
          setConfirming(null);
          cancel.reset();
          close.reset();
        }}
        type='destructive'
        title={t(`trade.purchase.${confirming ?? 'cancel'}Dialog.title`, { number: order?.number ?? t('trade.purchase.draftTitle') })}
        description={t(`trade.purchase.${confirming ?? 'cancel'}Dialog.description`)}
        confirmLabel={t(`trade.purchase.${confirming ?? 'cancel'}Dialog.confirm`)}
        onConfirm={async () => {
          if (!confirming) return;
          await runVerb(confirming);
          setConfirming(null);
        }}
      >
        {(cancel.error ?? close.error) ? (
          <p role='alert' className='type-caption text-destructive'>
            {`${toError(cancel.error ?? close.error).title}. ${toError(cancel.error ?? close.error).description}`}
          </p>
        ) : null}
      </ConfirmDialog>
    </>
  );
}
