import { History } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useStockLevelChanges } from '@/api/warehouse';
import type { StockLevelChange } from '@/api/warehouse/types';
import { formatDateTime } from '@/lib/format';

const num = (n: number | null) => (n === null ? '—' : String(n));

/** "Punkt zamówienia: 40 → 88", plus the max and the quantity when they moved. Old values `null` = the row was created by it. */
function changeLines(t: (k: string, o?: Record<string, unknown>) => string, c: StockLevelChange): string[] {
  const lines: string[] = [];
  const pair = (key: string, from: number | null, to: number | null) => {
    if (from !== to) lines.push(t(`analysis.stockLevelHistory.${key}`, { from: num(from), to: num(to) }));
  };
  pair('reorderPoint', c.oldReorderPoint, c.newReorderPoint);
  pair('maxLevel', c.oldMaxLevel, c.newMaxLevel);
  pair('reorderQty', c.oldReorderQty, c.newReorderQty);
  return lines.length ? lines : [t('analysis.stockLevelHistory.unchanged')];
}

/**
 * Who changed a product's reorder point, max and reorder quantity, when, and where it came from (the forecast, a
 * person, an import). `warehouseCode` narrows it to one warehouse (the stock-level dialog); without it, all of them.
 */
export function StockLevelHistoryList({ productId, warehouseCode, limit = 20 }: { productId: string | undefined; warehouseCode?: string; limit?: number }) {
  const { t } = useTranslation();
  const query = useStockLevelChanges(productId, 50);
  const rows = (query.data ?? []).filter((c) => !warehouseCode || c.warehouseCode === warehouseCode).slice(0, limit);
  return (
    <div className='flex flex-col gap-2' data-testid='stock-level-history'>
      <h3 className='type-body-strong flex items-center gap-1.5'>
        <History aria-hidden className='size-4 text-muted-foreground' />
        {t('analysis.stockLevelHistory.title')}
      </h3>
      {query.isLoading ? (
        <p className='type-caption text-muted-foreground'>{t('analysis.stockLevelHistory.loading')}</p>
      ) : query.isError ? (
        <p className='type-caption text-muted-foreground'>{t('analysis.stockLevelHistory.error')}</p>
      ) : rows.length === 0 ? (
        <p className='type-caption text-muted-foreground'>{t('analysis.stockLevelHistory.empty')}</p>
      ) : (
        <ol className='flex flex-col divide-y divide-border rounded-md border border-border'>
          {rows.map((c) => (
            <li key={c.id} className='flex flex-col gap-0.5 px-3 py-2' data-testid='stock-level-change'>
              <span className='type-body tabular-nums'>{changeLines(t, c).join(' · ')}</span>
              <span className='type-caption text-muted-foreground'>
                {formatDateTime(c.at)} · {c.warehouseCode} · {c.actorEmail}
              </span>
              <span className='type-caption text-muted-foreground'>
                {c.source === 'FORECAST' ? t('analysis.stockLevelHistory.fromForecast') : t(`analysis.stockLevelHistory.source.${c.source}`)}
              </span>
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}
