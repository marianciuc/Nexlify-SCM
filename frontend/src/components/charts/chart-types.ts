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

/** RAL code of each chart enamel — every series colour is printed with its code (RAL fan-deck rule). */
export const CHART_RAL: Record<ChartColor, string> = {
  1: 'RAL 5010',
  2: 'RAL 2009',
  3: 'RAL 6024',
  4: 'RAL 4005',
  5: 'RAL 3020',
};

export const seriesColor = (series: ChartSeries, index: number): ChartColor =>
  series.color ?? ((((index % 5) + 1) as ChartColor));

/** ChartConfig for `ui/chart` so tooltips pick up labels and `--color-<key>` variables. */
export function buildChartConfig(series: ChartSeries[]): ChartConfig {
  return Object.fromEntries(
    series.map((s, i) => [s.key, { label: s.label, color: chartColorVar(seriesColor(s, i)) }])
  );
}

/** Plot frame classes: 1px border-colour gridlines, mono tabular numeric ticks in caption size. */
export const CHART_PLOT_CLASS =
  'aspect-auto w-full text-xs [&_.recharts-cartesian-axis-tick_text]:text-[11px] [&_.recharts-yAxis_.recharts-cartesian-axis-tick_text]:font-mono [&_.recharts-yAxis_.recharts-cartesian-axis-tick_text]:[font-variant-numeric:tabular-nums_slashed-zero]';

/** Tooltip as an enamel plate: square, hairline border, card surface, overlay shadow only. */
export const CHART_TOOLTIP_CLASS = 'rounded-sm border-border bg-card shadow-md';
export const CHART_TOOLTIP_LABEL_CLASS = 'type-label text-muted-foreground';
