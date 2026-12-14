import { useTranslation } from 'react-i18next';

import { EMPTY_VALUE } from '@/lib/format';

import type { ChartDatum, ChartSeries } from './chart-types';

export interface ChartDataTableProps {
  data: ChartDatum[];
  categoryKey: string;
  series: ChartSeries[];
  valueFormatter?: (value: number) => string;
  caption?: string;
}

/** Text alternative for a chart (screen readers only) — Figma Chart: "Alternatywa tekstowa: tabela". */
export function ChartDataTable({ data, categoryKey, series, valueFormatter, caption }: ChartDataTableProps) {
  const { t } = useTranslation();
  const fmt = (v: string | number | null | undefined) =>
    v === null || v === undefined ? EMPTY_VALUE : typeof v === 'number' && valueFormatter ? valueFormatter(v) : String(v);
  return (
    <table className='sr-only'>
      <caption>{caption ?? t('components.chart.dataTable')}</caption>
      <thead>
        <tr>
          <th scope='col'>{t('components.chart.category')}</th>
          {series.map((s) => (
            <th key={s.key} scope='col'>
              {s.label}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {data.map((row, i) => (
          <tr key={i}>
            <th scope='row'>{fmt(row[categoryKey])}</th>
            {series.map((s) => (
              <td key={s.key}>{fmt(row[s.key])}</td>
            ))}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
ChartDataTable.displayName = 'ChartDataTable';
