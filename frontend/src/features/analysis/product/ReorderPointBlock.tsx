import { Calculator } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { ReplenishmentDetail } from '@/api/analytics/forecast-types';
import { Notice } from '@/components/feedback/Notice';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useCan } from '@/lib/access';

import { qty } from '../analysis-format';
import { SetReorderPointDialog } from '../replenishment/SetReorderPointDialog';
import { StockLevelHistoryList } from '../StockLevelHistoryList';

import { Block, Caption } from './Block';
import { explainReorder, methodLabel } from './reorder-explanation';
import { verdictText } from './verdict-text';

/**
 * "Punkt zamówienia" (Pro): the six lines of spec §9 with the run's frozen numbers, the levels set in each warehouse,
 * "Ustaw punkt zamówienia" and the history of those settings. `overstockWeeks` (company setting) is the third part of
 * "weeks the stock has to last" in the purchase verdict.
 */
export function ReorderPointBlock({ detail, overstockWeeks }: { detail: ReplenishmentDetail; overstockWeeks: number | null }) {
  const { t } = useTranslation();
  const canSet = useCan('product.manage');
  const [open, setOpen] = React.useState(false);
  const { item, calculation: calc, leadTime } = detail;
  const chosen = detail.candidates.find((c) => c.method === item.method);

  const lines = calc && leadTime && item.method ? explainReorder(calc, item, leadTime, methodLabel(t, item.method, chosen?.alpha), t) : null;
  const need = calc && overstockWeeks !== null ? calc.leadTimeWeeks + calc.reviewWeeks + overstockWeeks : null;
  const verdict = verdictText(item, need, t);

  return (
    <Block
      id='reorder-point'
      title={t('analysis.product.reorder.title')}
      description={t('analysis.product.reorder.description')}
      actions={
        canSet && calc ? (
          <Button size='sm' onClick={() => setOpen(true)}>
            <Calculator aria-hidden />
            {t('analysis.replenishment.actions.setRop')}
          </Button>
        ) : null
      }
    >
      {lines ? (
        <ol className='flex flex-col gap-1.5' data-testid='reorder-explanation'>
          {lines.map((line, i) => (
            <li key={i} className='type-body tabular-nums'>
              {line}
            </li>
          ))}
        </ol>
      ) : (
        <Notice tone='info' title={t('analysis.product.reorder.none.title')} description={t(`analysis.reasons.${item.wapeReason ?? 'NO_HISTORY'}`, { defaultValue: t('analysis.reasons.generic') })} />
      )}
      {verdict ? (
        <p className='type-body-strong' data-testid='purchase-verdict'>
          {verdict}
        </p>
      ) : null}
      {calc ? <Caption>{t('analysis.product.reorder.frozen')}</Caption> : null}
      <div className='flex flex-col gap-1'>
        <h3 className='type-body-strong'>{t('analysis.product.reorder.levels')}</h3>
        {detail.levels.length === 0 ? (
          <Caption>{t('analysis.product.reorder.noLevels')}</Caption>
        ) : (
          <div className='overflow-x-auto'>
            <Table data-testid='levels'>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('analysis.reorderPoint.warehouse')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.reorderPoint.min')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.reorderPoint.max')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.reorderPoint.qty')}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {detail.levels.map((l) => (
                  <TableRow key={l.warehouseId}>
                    <TableCell>{l.code}</TableCell>
                    <TableCell className='text-right tabular-nums'>{qty(l.reorderPoint)}</TableCell>
                    <TableCell className='text-right tabular-nums'>{qty(l.maxLevel)}</TableCell>
                    <TableCell className='text-right tabular-nums'>{qty(l.reorderQty)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </div>
      <StockLevelHistoryList productId={item.productId} />
      {open && calc ? <SetReorderPointDialog item={item} detail={detail} runId={detail.runId} open onOpenChange={setOpen} /> : null}
    </Block>
  );
}
