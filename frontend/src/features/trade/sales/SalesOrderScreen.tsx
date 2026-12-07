import { Link, useNavigate } from '@tanstack/react-router';
import { Ban, Check, CircleCheck, PackageMinus, XCircle } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  AVAILABILITY_HIDDEN,
  useCounterpartyQuery,
  useIssueSalesOrder,
  useResolvePrices,
  useSalesOrderAction,
  useSalesOrderQuery,
  useSaveSalesOrder,
  type SalesOrder,
  type SalesOrderVerb,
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
import { dateInRange, OrderDocuments, orderMoney, OrderStatusChip, WithReason } from '../orders/order-ui';
import { useTradeError } from '../trade-errors';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

import {
  applyResolved,
  lineErrors,
  lineFromServer,
  quantityOf,
  sumLines,
  toLineInput,
  type SalesLineDraft,
} from './order-model';
import { SalesOrderLinesTable } from './SalesOrderLinesTable';

/** `new` in the URL = an order that does not exist yet. */
export const NEW_ORDER = 'new';

/** SCR-T07 Zamówienie klienta: header, lines (editable while DRAFT), totals, documents and the actions of its status. */
export function SalesOrderScreen({ orderId }: { orderId: string }) {
  const { t } = useTranslation();
  const isNew = orderId === NEW_ORDER;
  const query = useSalesOrderQuery(isNew ? undefined : orderId);
  const back = (
    <BackLink to={TRADE_PATHS.salesOrders} variant='link'>
      {t('trade.sales.back')}
    </BackLink>
  );
  if (!isNew && !query.data) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('trade.sales.title') }}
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
  return <SalesOrderView key={orderId} order={query.data ?? null} back={back} />;
}

const today = () => toIsoDay(new Date());

function SalesOrderView({ order: loaded, back }: { order: SalesOrder | null; back: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canManageSales, canManageDocs, canSeePrices } = useTradeAccess();
  const toError = useTradeError();
  const save = useSaveSalesOrder();
  const confirm = useSalesOrderAction('confirm');
  const cancel = useSalesOrderAction('cancel');
  const close = useSalesOrderAction('close');
  const issue = useIssueSalesOrder();
  const resolve = useResolvePrices();
  const warehouses = useSellerWarehousesQuery();

  // The order as the server has it; after a save the response replaces what was loaded.
  const [order, setOrder] = React.useState<SalesOrder | null>(loaded);
  React.useEffect(() => {
    // a refetched order (after an action, a posted WZ) replaces the stored one unless it is being edited
    if (loaded && order && loaded.status !== 'DRAFT') setOrder(loaded);
  }, [loaded]); // eslint-disable-line react-hooks/exhaustive-deps

  const editable = canManageSales && (order === null || order.status === 'DRAFT');
  const status = order?.status ?? 'DRAFT';

  const [counterpartyId, setCounterpartyId] = React.useState(order?.counterpartyId ?? '');
  const [warehouseId, setWarehouseId] = React.useState(order?.warehouseId ?? '');
  const [orderDate, setOrderDate] = React.useState(order?.orderDate ?? today());
  const [dueDate, setDueDate] = React.useState(order?.dueDate ?? '');
  const [term, setTerm] = React.useState(order ? String(order.paymentTermDays) : '');
  const [customerRef, setCustomerRef] = React.useState(order?.customerRef ?? '');
  const [note, setNote] = React.useState(order?.note ?? '');
  const [lines, setLines] = React.useState<SalesLineDraft[]>(() => (order?.lines ?? []).map(lineFromServer));
  const [submitted, setSubmitted] = React.useState(false);
  const [confirming, setConfirming] = React.useState<null | 'cancel' | 'close'>(null);

  const counterparty = useCounterpartyQuery(counterpartyId || undefined);
  const whOptions = warehouses.data ?? [];
  // a single warehouse is taken without asking
  React.useEffect(() => {
    if (!order && !warehouseId && whOptions.length === 1) setWarehouseId(whOptions[0]!.id);
  }, [order, warehouseId, whOptions]);

  // ---- prices: the server resolves what the user did not type
  const auto = lines.filter(l => !l.manual && quantityOf(l) !== null);
  const signature = JSON.stringify({
    c: counterpartyId,
    d: orderDate,
    l: auto.map(l => [l.key, l.productId, l.unit, l.quantity]),
  });
  const applied = React.useRef(signature);
  React.useEffect(() => {
    if (!editable || signature === applied.current) return;
    if (!counterpartyId || auto.length === 0) {
      applied.current = signature;
      return;
    }
    let stale = false;
    const keys = auto.map(l => l.key);
    const timer = window.setTimeout(() => {
      resolve
        .mutateAsync({
          counterpartyId,
          date: orderDate || null,
          lines: auto.map(l => ({ productId: l.productId, unit: l.unit, quantity: quantityOf(l)! })),
        })
        .then(result => {
          if (stale) return;
          applied.current = signature;
          setLines(current =>
            current.map(l => {
              const at = keys.indexOf(l.key);
              const r = result[at];
              // a line the user priced meanwhile keeps their price
              return at < 0 || !r || l.manual ? l : applyResolved(l, r);
            })
          );
        })
        .catch(() => undefined);
    }, 250);
    return () => {
      stale = true;
      window.clearTimeout(timer);
    };
  }, [signature, editable]); // eslint-disable-line react-hooks/exhaustive-deps

  // ---- validation
  const termNumber = term.trim() === '' ? null : Number(term);
  const errors = {
    counterparty: counterpartyId ? undefined : t('trade.sales.form.required'),
    warehouse: warehouseId ? undefined : t('trade.sales.form.required'),
    orderDate: !orderDate || !dateInRange(orderDate) ? t('trade.sales.form.dateRange') : undefined,
    dueDate: !dateInRange(dueDate)
      ? t('trade.sales.form.dateRange')
      : dueDate && orderDate && dueDate < orderDate
        ? t('trade.sales.form.dueBeforeOrder')
        : undefined,
    term:
      termNumber !== null && (!Number.isInteger(termNumber) || termNumber < 0 || termNumber > 365)
        ? t('trade.sales.form.termRange')
        : undefined,
  };
  const lineProblem = lines.some(l => Object.values(lineErrors(l)).some(Boolean));
  const invalid = Object.values(errors).some(Boolean) || lineProblem;

  const payload = () => ({
    id: order?.id,
    counterpartyId,
    warehouseId,
    orderDate,
    dueDate: dueDate || null,
    paymentTermDays: termNumber,
    customerRef: customerRef.trim() || null,
    note: note.trim() || null,
    lines: lines.map(toLineInput),
  });

  const hydrate = (saved: SalesOrder) => {
    setOrder(saved);
    setLines(saved.lines.map(lineFromServer));
    setDueDate(saved.dueDate ?? '');
    setTerm(String(saved.paymentTermDays));
    applied.current = JSON.stringify({
      c: saved.counterpartyId,
      d: saved.orderDate,
      l: saved.lines
        .map(lineFromServer)
        .filter(l => !l.manual)
        .map(l => [l.key, l.productId, l.unit, l.quantity]),
    });
  };

  /** Saves the draft; answers the saved order, or null when the form is not valid (errors shown) or the server refused. */
  const persist = async (): Promise<SalesOrder | null> => {
    setSubmitted(true);
    if (invalid) return null;
    try {
      const saved = await save.mutateAsync(payload());
      hydrate(saved);
      return saved;
    } catch {
      return null;
    }
  };

  const onSave = async () => {
    const saved = await persist();
    if (!saved) return;
    toast.success(t('trade.sales.saved'));
    if (!order) void navigate({ to: TRADE_PATHS.salesOrder(saved.id), replace: true });
  };

  const onConfirm = async () => {
    const saved = await persist();
    if (!saved) return;
    try {
      const done = await confirm.mutateAsync(saved.id);
      setOrder(done);
      toast.success(t('trade.sales.confirmed', { number: done.number ?? '' }));
      if (!order) void navigate({ to: TRADE_PATHS.salesOrder(done.id), replace: true });
    } catch {
      /* the banner shows the server message */
    }
  };

  const draftDoc = order?.documents.some(d => d.status === 'DRAFT') ?? false;
  const docReason = draftDoc ? t('trade.sales.actions.draftDocOpen') : null;
  const onIssue = () =>
    order &&
    issue.mutate(order.id, {
      onSuccess: ({ documentId }) => {
        toast.success(t('trade.sales.issue.created'));
        void navigate(documentTarget({ id: documentId, type: 'WZ', status: 'DRAFT' }));
      },
    });

  const runVerb = async (verb: SalesOrderVerb) => {
    if (!order) return;
    const action = verb === 'cancel' ? cancel : close;
    const done = await action.mutateAsync(order.id);
    setOrder(done);
    toast.success(t(`trade.sales.${verb === 'cancel' ? 'cancelled' : 'closed'}`, { number: done.number ?? '' }));
  };

  const failure = save.error ?? confirm.error ?? cancel.error ?? close.error ?? issue.error;
  const issueForbidden = isApiError(issue.error) && issue.error.status === 403;
  const banner = failure && !issueForbidden ? toError(failure) : null;
  const pending = save.isPending || confirm.isPending;
  const title = order?.number ?? t(order ? 'trade.sales.draftTitle' : 'trade.sales.newTitle');
  useCrumbLabel(title);

  const showPrices = canSeePrices;
  const showAvailability = Boolean(order) && !AVAILABILITY_HIDDEN.has(status);
  // a read-only order shows the server's lines (availability, issued quantities); a draft the lines being edited
  const readLines = React.useMemo(() => (order?.lines ?? []).map(lineFromServer), [order]);
  const shownLines = editable ? lines : readLines;
  const sums = sumLines(lines);
  const hasUnpriced = showPrices && lines.some(l => l.price === '');

  const headerActions = (
    <>
      {editable ? (
        <>
          <Button type='button' variant='outline' loading={save.isPending} disabled={pending} onClick={() => void onSave()}>
            <Check aria-hidden />
            {t('trade.sales.actions.save')}
          </Button>
          <Button type='button' loading={confirm.isPending} disabled={pending} onClick={() => void onConfirm()}>
            <CircleCheck aria-hidden />
            {t('trade.sales.actions.confirm')}
          </Button>
        </>
      ) : null}
      {order && (status === 'CONFIRMED' || status === 'PARTIALLY_ISSUED') && (canManageSales || canManageDocs) ? (
        <WithReason reason={!canManageDocs ? t('trade.sales.issue.needsWarehouseRole') : docReason}>
          <Button type='button' loading={issue.isPending} disabled={!canManageDocs || draftDoc} onClick={onIssue}>
            <PackageMinus aria-hidden />
            {t('trade.sales.actions.issue')}
          </Button>
        </WithReason>
      ) : null}
      {order && canManageSales && status === 'PARTIALLY_ISSUED' ? (
        <WithReason reason={docReason}>
          <Button type='button' variant='outline' disabled={draftDoc} onClick={() => setConfirming('close')}>
            <XCircle aria-hidden />
            {t('trade.sales.actions.close')}
          </Button>
        </WithReason>
      ) : null}
      {order && canManageSales && (status === 'DRAFT' || status === 'CONFIRMED') ? (
        <WithReason reason={docReason}>
          <Button type='button' variant='outline' disabled={draftDoc || pending} onClick={() => setConfirming('cancel')}>
            <Ban aria-hidden />
            {t('trade.sales.actions.cancel')}
          </Button>
        </WithReason>
      ) : null}
    </>
  );

  const view = order;
  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title,
          monoTitle: Boolean(order?.number),
          status: order ? <OrderStatusChip status={status} size='md' /> : undefined,
          subtitle: order ? undefined : t('trade.sales.newSubtitle'),
          actions: headerActions,
        }}
        above={
          <>
            {!canManageSales ? (
              <Notice tone='info' layout='banner' title={t('trade.sales.readOnly.title')}>
                {t('trade.sales.readOnly.text')}
              </Notice>
            ) : null}
            {banner ? (
              <Notice tone='danger' layout='banner' title={banner.title} role='alert'>
                {banner.description}
              </Notice>
            ) : null}
            {issueForbidden ? (
              <Notice tone='danger' layout='banner' title={t('trade.sales.issue.forbiddenTitle')} role='alert'>
                {t('trade.sales.issue.needsWarehouseRole')}
              </Notice>
            ) : null}
          </>
        }
        aside={
          showPrices ? (
            <Section title={t('trade.sales.totals.title')}>
              <KeyValueList
                items={[
                  { id: 'net', label: t('trade.sales.totals.net'), value: orderMoney(editable ? sums.net : view?.totalNet) },
                  { id: 'vat', label: t('trade.sales.totals.vat'), value: orderMoney(editable ? sums.vat : view?.totalVat) },
                  { id: 'gross', label: t('trade.sales.totals.gross'), value: orderMoney(editable ? sums.gross : view?.totalGross) },
                ]}
              />
              {hasUnpriced && editable ? (
                <p className='type-caption mt-3 text-muted-foreground'>{t('trade.sales.totals.unpriced', { value: sums.unpriced })}</p>
              ) : null}
            </Section>
          ) : undefined
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <Section title={t('trade.sales.form.header')}>
            {editable ? (
              <form
                noValidate
                onSubmit={e => {
                  e.preventDefault();
                  void onSave();
                }}
                className='grid gap-4 sm:grid-cols-2'
              >
                <Field label={t('trade.sales.form.counterparty')} required error={submitted ? errors.counterparty : undefined} className='sm:col-span-2'>
                  <CounterpartyPicker
                    value={counterpartyId || null}
                    kind='CUSTOMER'
                    clearable={false}
                    aria-label={t('trade.sales.form.counterparty')}
                    onChange={c => c && setCounterpartyId(c.id)}
                  />
                </Field>
                <Field label={t('trade.sales.form.warehouse')} required error={submitted ? errors.warehouse : undefined}>
                  <Select value={warehouseId} onValueChange={setWarehouseId}>
                    <SelectTrigger className='w-full min-w-0' aria-label={t('trade.sales.form.warehouse')}>
                      <SelectValue placeholder={t('trade.sales.form.warehousePlaceholder')} />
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
                <Field label={t('trade.sales.form.orderDate')} required error={submitted ? errors.orderDate : undefined}>
                  <DatePicker
                    mode='single'
                    value={orderDate ? fromIsoDay(orderDate) : undefined}
                    onChange={date => setOrderDate(date ? toIsoDay(date) : '')}
                    aria-label={t('trade.sales.form.orderDate')}
                  />
                </Field>
                <Field label={t('trade.sales.form.dueDate')} hint={t('trade.sales.form.dueDateHint')} error={submitted ? errors.dueDate : undefined}>
                  <DatePicker
                    mode='single'
                    value={dueDate ? fromIsoDay(dueDate) : undefined}
                    onChange={date => setDueDate(date ? toIsoDay(date) : '')}
                    placeholder={t('trade.sales.form.noDate')}
                    aria-label={t('trade.sales.form.dueDate')}
                  />
                </Field>
                <Field
                  label={t('trade.sales.form.term')}
                  hint={
                    counterparty.data
                      ? t('trade.sales.form.termHint', { days: t('trade.counterparties.days', { count: counterparty.data.paymentTermDays }) })
                      : undefined
                  }
                  error={submitted ? errors.term : undefined}
                >
                  <Input
                    value={term}
                    onChange={e => setTerm(e.target.value)}
                    inputMode='numeric'
                    suffix={t('trade.sales.form.days')}
                    placeholder={counterparty.data ? String(counterparty.data.paymentTermDays) : undefined}
                    aria-label={t('trade.sales.form.term')}
                    className='text-right tabular-nums'
                  />
                </Field>
                <Field label={t('trade.sales.form.customerRef')}>
                  <Input value={customerRef} onChange={e => setCustomerRef(e.target.value)} maxLength={80} aria-label={t('trade.sales.form.customerRef')} />
                </Field>
                <Field label={t('trade.sales.form.note')} className='sm:col-span-2'>
                  <Textarea value={note} onChange={e => setNote(e.target.value)} maxLength={2000} rows={2} aria-label={t('trade.sales.form.note')} />
                </Field>
                {canSeePrices && counterparty.data?.discountPct ? (
                  <p className='type-caption text-muted-foreground sm:col-span-2'>
                    {t('trade.sales.form.discountHint', { pct: counterparty.data.discountPct })}
                  </p>
                ) : null}
              </form>
            ) : view ? (
              <KeyValueList
                items={[
                  {
                    id: 'counterparty',
                    label: t('trade.sales.form.counterparty'),
                    value: (
                      <Link to={TRADE_PATHS.counterparty(view.counterpartyId)} className='text-primary hover:underline'>
                        {view.counterpartyName}
                      </Link>
                    ),
                  },
                  { id: 'warehouse', label: t('trade.sales.form.warehouse'), value: view.warehouseCode ?? view.warehouseId },
                  { id: 'orderDate', label: t('trade.sales.form.orderDate'), value: formatDate(view.orderDate) },
                  ...(view.dueDate ? [{ id: 'dueDate', label: t('trade.sales.form.dueDate'), value: formatDate(view.dueDate) }] : []),
                  { id: 'term', label: t('trade.sales.form.term'), value: t('trade.counterparties.days', { count: view.paymentTermDays }) },
                  ...(view.customerRef ? [{ id: 'ref', label: t('trade.sales.form.customerRef'), value: view.customerRef }] : []),
                  ...(view.note ? [{ id: 'note', label: t('trade.sales.form.note'), value: view.note }] : []),
                ]}
              />
            ) : null}
          </Section>

          <Section title={t('trade.sales.lines.title')}>
            <SalesOrderLinesTable
              lines={shownLines}
              onChange={editable ? setLines : undefined}
              showPrices={showPrices}
              showAvailability={showAvailability}
              counterpartyDiscount={counterparty.data?.discountPct ?? null}
              showErrors={submitted}
              pricing={resolve.isPending}
            />
          </Section>

          {order ? (
            <Section title={t('trade.sales.documents')}>
              <OrderDocuments documents={order.documents} />
            </Section>
          ) : null}
        </div>
      </DetailPage>
      <ConfirmDialog
        open={confirming !== null}
        onOpenChange={next => !next && setConfirming(null)}
        type='destructive'
        title={t(`trade.sales.${confirming ?? 'cancel'}Dialog.title`, { number: order?.number ?? t('trade.sales.draftTitle') })}
        description={t(`trade.sales.${confirming ?? 'cancel'}Dialog.description`)}
        confirmLabel={t(`trade.sales.${confirming ?? 'cancel'}Dialog.confirm`)}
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
