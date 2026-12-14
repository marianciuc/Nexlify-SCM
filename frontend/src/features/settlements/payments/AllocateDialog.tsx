import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { toGrosze } from '@/api/billing/invoice-money';
import { useAllocatePayment, useAllocationProposal, useOpenItems, warningsOf } from '@/api/billing/settlements';
import type { PaymentView, PaymentWarning } from '@/api/billing/settlements-types';
import { isApiError } from '@/api/http';
import { Notice } from '@/components/feedback/Notice';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { useSettlementError } from '../settlement-errors';

import { exceedsUnallocated, isValid, leftToAllocate, toAllocateInput, validateAllocation } from './allocate-model';
import { AllocationRowsEditor } from './AllocationRowsEditor';
import type { AllocationFormRow } from './payment-dialog-model';

export interface AllocateDialogProps {
  payment: PaymentView;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/**
 * Allocates the unallocated part of a posted payment to the open documents of its counterparty: one amount per document,
 * "Rozlicz automatycznie (najstarsze)" fills the FIFO proposal. One `Idempotency-Key` per opening; mounted only while open.
 */
export function AllocateDialog(props: AllocateDialogProps) {
  return props.open ? <AllocateDialogBody {...props} /> : null;
}

function AllocateDialogBody({ payment, onOpenChange }: AllocateDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const allocate = useAllocatePayment();
  const keys = useIdempotencyKey();
  const [rows, setRows] = React.useState<AllocationFormRow[]>([]);
  const [submitted, setSubmitted] = React.useState(false);
  const [warnings, setWarnings] = React.useState<PaymentWarning[]>([]);
  const [acknowledged, setAcknowledged] = React.useState(false);
  const [nothingProposed, setNothingProposed] = React.useState(false);
  const [rowGone, setRowGone] = React.useState(false);
  const counterpartyId = payment.counterparty?.id ?? '';

  const openItems = useOpenItems({ counterpartyId, side: payment.direction === 'IN' ? 'RECEIVABLE' : 'PAYABLE', size: 100 }, Boolean(counterpartyId));
  const items = React.useMemo(() => (openItems.data?.content ?? []).filter(i => (toGrosze(i.open) ?? 0n) > 0n), [openItems.data]);
  const openByTarget = React.useMemo(() => Object.fromEntries(items.map(i => [i.id, i.open])), [items]);
  const shown = openItems.data?.content.length ?? 0;
  const totalItems = openItems.data?.totalElements ?? 0;
  const proposal = useAllocationProposal(counterpartyId || null, payment.direction, payment.unallocated);

  const errors = validateAllocation(rows, payment.unallocated, openByTarget);
  const left = leftToAllocate(payment.unallocated, rows);
  const over = exceedsUnallocated(payment.unallocated, rows.filter(r => r.amount.trim() !== ''));
  const locked = keys.locked;
  const frozen = locked || allocate.isPending;
  const needsAcknowledgement = warnings.length > 0;

  const rowErrors = Object.fromEntries(
    Object.entries(errors.byTarget)
      .filter(([, kind]) => kind === 'rowAboveOpen' || submitted)
      .map(([id, kind]) => [id, t(`settlement.allocate.errors.${kind}`, { open: formatMoney(openByTarget[id] ?? '0.00') })])
  );
  const blockError = (errors.rows === 'rowsRequired' || errors.rows === 'rowInvalid') && !submitted ? undefined : errors.rows;

  const failure = allocate.error;
  const exceedsOpen = isApiError(failure) && failure.code === 'ALLOCATION_EXCEEDS_OPEN';
  // the server refused a row because the document's balance changed meanwhile: the refreshed list marks the row
  const shownOnRow = exceedsOpen && Object.values(errors.byTarget).includes('rowAboveOpen');
  const operationError = failure && !shownOnRow && !(exceedsOpen && rowGone) && warningsOf(failure).length === 0 ? toError(failure) : null;

  const warningsRef = React.useRef<HTMLDivElement>(null);
  React.useEffect(() => {
    if (!warnings.length) return;
    warningsRef.current?.scrollIntoView?.({ block: 'nearest' });
    warningsRef.current?.querySelector<HTMLElement>('[role=checkbox]')?.focus();
  }, [warnings]);
  // a refetch that no longer lists a document the user filled in (settled by someone else): drop its row and say so
  React.useEffect(() => {
    if (!openItems.data || openItems.isFetching) return;
    setRows(current => {
      const kept = current.filter(r => r.targetId in openByTarget);
      if (kept.length === current.length) return current;
      setRowGone(true);
      return kept;
    });
  }, [openItems.data, openItems.isFetching, openByTarget]);
  const refetchOpen = openItems.refetch;
  React.useEffect(() => {
    if (exceedsOpen) void refetchOpen();
  }, [exceedsOpen, failure, refetchOpen]);

  const autoAllocate = async () => {
    const answer = await proposal.refetch();
    const proposed = (answer.data ?? []).map(r => ({ targetType: r.targetType, targetId: r.targetId, amount: r.amount }));
    // the oldest-first plan skips advance invoices: say so instead of leaving the click without an effect
    setNothingProposed(proposed.length === 0);
    setRows(proposed);
  };

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (!isValid(errors)) return;
    if (needsAcknowledgement && !acknowledged) return;
    const sent = keys.send(toAllocateInput(rows, needsAcknowledgement && acknowledged ? warnings : []));
    allocate.mutate(
      { id: payment.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: problem => {
          // a 422 for unacknowledged warnings is a definite answer: `failed` takes a new key for the acknowledged resend
          keys.failed(problem);
          const pending = warningsOf(problem);
          if (pending.length > 0) {
            setWarnings(pending);
            setAcknowledged(false);
          }
        },
        onSuccess: () => {
          keys.settled();
          toast.success(t('settlement.allocate.saved', { number: payment.number }));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='lg'
      title={t('settlement.allocate.title', { number: payment.number })}
      description={t('settlement.allocate.description', { amount: formatMoney(payment.unallocated) })}
      submitLabel={locked ? t('settlement.allocate.retry') : t('settlement.allocate.submit')}
      submitDisabled={(needsAcknowledgement && !acknowledged && !locked) || !counterpartyId}
      onSubmit={submit}
      submitting={allocate.isPending}
      error={operationError}
    >
      <div className='flex flex-col gap-4'>
        {locked ? <SettlementOutcomeUnknownNote /> : null}
        {!counterpartyId ? (
          <p className='type-body text-muted-foreground'>{t('settlement.allocate.noCounterparty')}</p>
        ) : (
          <section className='flex flex-col gap-3' aria-label={t('settlement.payment.alloc.title')} data-testid='allocation-block'>
            <div className='flex flex-wrap items-center justify-between gap-2'>
              <h3 className='type-body-strong'>{t('settlement.payment.alloc.title')}</h3>
              <button
                type='button'
                className='type-body text-primary hover:underline disabled:pointer-events-none disabled:opacity-50'
                disabled={frozen || items.length === 0}
                onClick={() => void autoAllocate()}
              >
                {t('settlement.payment.alloc.auto')}
              </button>
            </div>
            {items.length === 0 ? (
              <p className='type-body text-muted-foreground'>{openItems.isLoading ? t('settlement.payment.alloc.loading') : t('settlement.payment.alloc.none')}</p>
            ) : (
              <AllocationRowsEditor
                items={items}
                rows={rows}
                amount={payment.unallocated}
                disabled={frozen}
                rowErrors={rowErrors}
                onChange={next => {
                  setNothingProposed(false);
                  setRowGone(false);
                  setRows(next);
                }}
              />
            )}
            {totalItems > shown ? (
              <p className='type-caption text-muted-foreground' data-testid='open-items-capped'>
                {t('settlement.payment.alloc.capped', { count: shown, total: totalItems })}
              </p>
            ) : null}
            {rowGone ? (
              <p role='alert' className='type-caption text-destructive' data-testid='row-gone'>
                {t('settlement.allocate.rowGone')}
              </p>
            ) : null}
            {nothingProposed ? (
              <p role='status' className='type-caption text-muted-foreground' data-testid='auto-nothing'>
                {t('settlement.allocate.autoNothing')}
              </p>
            ) : null}
            {blockError || over ? (
              <p role='alert' className='type-caption text-destructive'>
                {t(`settlement.allocate.errors.${blockError ?? 'aboveUnallocated'}`)}
              </p>
            ) : null}
            <p className={cn('type-body text-right tabular-nums')} data-testid='allocation-left'>
              {t('settlement.payment.alloc.left', { amount: formatMoney(left) })}
            </p>
          </section>
        )}

        {needsAcknowledgement ? (
          <div ref={warningsRef}>
            <Notice tone='warning' layout='inline' title={t('settlement.payment.warnings.title')} data-testid='payment-warnings' role='alert'>
              <ul className='mb-3 list-disc pl-5'>
                {warnings.map(w => (
                  <li key={w}>{t(`settlement.warning.${w}`)}</li>
                ))}
              </ul>
              <label className='flex items-center gap-2 type-body-strong'>
                <Checkbox checked={acknowledged} onCheckedChange={checked => setAcknowledged(checked === true)} disabled={frozen} aria-label={t('settlement.payment.warnings.acknowledge')} />
                {t('settlement.payment.warnings.acknowledge')}
              </label>
            </Notice>
          </div>
        ) : null}
      </div>
    </FormDialog>
  );
}
