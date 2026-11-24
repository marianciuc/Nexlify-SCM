import type { ChartConfig } from '@/components/ui/chart';

/** Series colours are limited to the chart-1…5 tokens (Figma Chart description). */
export type ChartColor = 1 | 2 | 3 | 4 | 5;

export interface ChartSeries {
  /** Key in each data row. */
  key: string;
  /** Already-translated legend label. */
  label: string;
  /** chart-N token; defaults to the series index + 1. */
  color?: ChartColor;
}

/** One category (x value) with numeric values per series; `null` is a gap, never drawn as 0. */
export type ChartDatum = Record<string, string | number | null>;

export const chartColorVar = (color: ChartColor) => `var(--chart-${color})`;

export const seriesColor = (series: ChartSeries, index: number): ChartColor =>
  series.color ?? ((((index % 5) + 1) as ChartColor));

/** ChartConfig for `ui/chart` so tooltips pick up labels and `--color-<key>` variables. */
export function buildChartConfig(series: ChartSeries[]): ChartConfig {
  return Object.fromEntries(
    series.map((s, i) => [s.key, { label: s.label, color: chartColorVar(seriesColor(s, i)) }])
  );
}
