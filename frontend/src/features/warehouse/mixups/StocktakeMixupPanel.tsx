import { Check, Shuffle, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useDecideMixupMutation,
  useStocktakeMixupHintsQuery,
  type MixupHint,
} from '@/api/warehouse/mixups';
import type { Stocktake } from '@/api/warehouse/stocktakes';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';

import { useWarehouseError } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';

import {
  MixupStatusChip,
  qtyText,
  scorePercent,
  useDecisionText,
  valueDiffText,
} from './mixup-model';

/**
 * Mix-up hints of one stocktake (SCR-312): two products that look alike, one short and one in surplus by about the
 * same quantity. Accepting posts nothing by itself; posting the stocktake books the pair as linked INW lines.
 * Operators may read the hints, only approvers decide (the server answers 403 to the others, so no buttons).
 */
export function StocktakeMixupPanel({ stocktake }: { stocktake: Pick<Stocktake, 'id' | 'status'> }) {
  const { t } = useTranslation();
  const closed = ['POSTED', 'APPROVED', 'CANCELLED'].includes(stocktake.status);
  const query = useStocktakeMixupHintsQuery(stocktake.id);
  const canDecide = useCan('mixup.decide');
  const canViewCost = useCan('stock.viewCost');
  const accept = useDecideMixupMutation('accept');
  const dismiss = useDecideMixupMutation('dismiss');
  const toError = useWarehouseError();
  const decisionText = useDecisionText();
  const hints = query.data ?? [];
  const pending = accept.isPending ? accept.variables : dismiss.isPending ? dismiss.variables : null;

  if (query.isLoading) return null;
  if (query.isError) {
    return (
      <Section title={t('warehouse.mixups.panel.titleFailed')}>
        <OperationErrorBanner error={toError(query.error)} />
      </Section>
    );
  }
  if (hints.length === 0) return null;

  const decide = (kind: 'accept' | 'dismiss', hint: MixupHint) =>
    (kind === 'accept' ? accept : dismiss).mutate(hint.id, {
      onSuccess: () =>
        toast.success(t(kind === 'accept' ? 'warehouse.mixups.accepted' : 'warehouse.mixups.dismissed')),
    });

  return (
    <Section
      title={t('warehouse.mixups.panel.title', { count: hints.length })}
      description={t(closed ? 'warehouse.mixups.panel.descriptionClosed' : 'warehouse.mixups.panel.description')}
    >
      <OperationErrorBanner error={toError(accept.error ?? dismiss.error)} />
      <ul className='flex flex-col gap-3' aria-label={t('warehouse.mixups.panel.list')}>
        {hints.map(hint => {
          const text = decisionText(hint);
          const canAct = canDecide && hint.decidable && hint.status === 'NEW';
          return (
            <li
              key={hint.id}
              data-testid='mixup-hint'
              className='flex flex-col gap-3 rounded-md border border-border bg-card p-4 lg:flex-row lg:items-center'
            >
              <Shuffle aria-hidden className='size-5 shrink-0 text-muted-foreground' />
              <div className='grid min-w-0 flex-1 gap-1'>
                <p className='type-body'>
                  <span className='text-muted-foreground'>{t('warehouse.mixups.panel.shortage')} </span>
                  <span className='type-body-strong'>{hint.shortageProductName}</span>
                  <span className='tabular-nums'> (−{qtyText(hint.shortageQty)})</span>
                </p>
                <p className='type-body'>
                  <span className='text-muted-foreground'>{t('warehouse.mixups.panel.surplus')} </span>
                  <span className='type-body-strong'>{hint.surplusProductName}</span>
                  <span className='tabular-nums'> (+{qtyText(hint.surplusQty)})</span>
                </p>
                <p className='type-caption text-muted-foreground'>
                  {canViewCost
                    ? t('warehouse.mixups.panel.meta', { score: scorePercent(hint.score), value: valueDiffText(hint) })
                    : t('warehouse.mixups.panel.metaNoCost', { score: scorePercent(hint.score) })}
                </p>
                {text ? <p className='type-caption text-muted-foreground'>{text}</p> : null}
              </div>
              <div className='flex shrink-0 flex-wrap items-center gap-2'>
                <MixupStatusChip status={hint.status} />
                {canAct ? (
                  <>
                    <Button
                      size='sm'
                      onClick={() => decide('accept', hint)}
                      loading={pending === hint.id && accept.isPending}
                      disabled={pending === hint.id}
                    >
                      <Check aria-hidden />
                      {t('warehouse.mixups.accept')}
                    </Button>
                    <Button
                      variant='ghost'
                      size='sm'
                      onClick={() => decide('dismiss', hint)}
                      loading={pending === hint.id && dismiss.isPending}
                      disabled={pending === hint.id}
                    >
                      <X aria-hidden />
                      {t('warehouse.mixups.dismiss')}
                    </Button>
                  </>
                ) : null}
              </div>
            </li>
          );
        })}
      </ul>
    </Section>
  );
}
