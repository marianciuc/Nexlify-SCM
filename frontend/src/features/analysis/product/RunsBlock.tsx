import { useTranslation } from 'react-i18next';

import type { ReplenishmentDetail } from '@/api/analytics/forecast-types';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDateTime } from '@/lib/format';

import { pct, qty } from '../analysis-format';
import { runAuthor } from '../replenishment/RunHistoryPanel';

import { Block, Caption } from './Block';

/** "Historia przeliczeń" (Pro): the last 20 runs of this product, what each said. */
export function RunsBlock({ detail }: { detail: ReplenishmentDetail }) {
  const { t } = useTranslation();
  return (
    <Block id='runs' title={t('analysis.replenishment.runs.title')} description={t('analysis.product.runs.description')}>
      {detail.runs.length === 0 ? (
        <Caption>{t('analysis.replenishment.runs.empty')}</Caption>
      ) : (
        <div className='overflow-x-auto'>
          <Table data-testid='product-runs'>
            <TableHeader>
              <TableRow>
                <TableHead>{t('analysis.product.runs.at')}</TableHead>
                <TableHead>{t('analysis.product.runs.who')}</TableHead>
                <TableHead>{t('analysis.product.runs.method')}</TableHead>
                <TableHead className='text-right'>{t('analysis.replenishment.columns.forecast')}</TableHead>
                <TableHead className='text-right'>ROP</TableHead>
                <TableHead className='text-right'>WAPE</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {detail.runs.map((r) => (
                <TableRow key={r.runId}>
                  <TableCell className='tabular-nums'>{formatDateTime(r.finishedAt)}</TableCell>
                  <TableCell>
                    {t(`analysis.replenishment.run.trigger.${r.trigger}`)} · {runAuthor(t, r)}
                  </TableCell>
                  <TableCell>{r.method ? t(`analysis.replenishment.method.${r.method}`) : '—'}</TableCell>
                  <TableCell className='text-right tabular-nums'>{qty(r.forecastWeekly)}</TableCell>
                  <TableCell className='text-right tabular-nums'>{qty(r.reorderPoint)}</TableCell>
                  <TableCell className='text-right tabular-nums'>{pct(r.wape)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </Block>
  );
}
