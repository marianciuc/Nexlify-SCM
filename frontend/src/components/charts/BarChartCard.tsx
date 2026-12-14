import { Bar, BarChart, CartesianGrid, XAxis, YAxis } from 'recharts';

import { ChartContainer, ChartTooltip, ChartTooltipContent } from '@/components/ui/chart';
import { formatNumber } from '@/lib/format';

import {
  buildChartConfig,
  CHART_PLOT_CLASS,
  CHART_TOOLTIP_CLASS,
  CHART_TOOLTIP_LABEL_CLASS,
  chartColorVar,
  seriesColor,
  type ChartDatum,
  type ChartSeries,
} from './chart-types';
import { ChartCard, type ChartCardProps } from './ChartCard';
import { ChartDataTable } from './ChartDataTable';

export interface BarChartCardProps extends Omit<ChartCardProps, 'children' | 'legend'> {
  data: ChartDatum[];
  categoryKey: string;
  series: ChartSeries[];
  /** Figma Chart Type=Stacked — series stacked in one bar per category. */
  stacked?: boolean;
  valueFormatter?: (value: number) => string;
  axisFormatter?: (value: number) => string;
}

/** Square enamel bar ends (radius 1 keeps the edge crisp without rounding). */
const RADIUS_TOP: [number, number, number, number] = [1, 1, 0, 0];

/** Figma Chart Type=Bar / Stacked — 28 px bars, square ends, horizontal 1px gridlines only. */
export function BarChartCard({
  data,
  categoryKey,
  series,
  stacked = false,
  valueFormatter,
  axisFormatter = (v) => formatNumber(v),
  height = 200,
  ...card
}: BarChartCardProps) {
  const config = buildChartConfig(series);
  return (
    <ChartCard
      {...card}
      height={height}
      legend={series.map((s, i) => ({ label: s.label, color: seriesColor(s, i) }))}
    >
      <ChartContainer config={config} className={CHART_PLOT_CLASS} style={{ height }}>
        <BarChart data={data} margin={{ top: 8, right: 8, bottom: 0, left: 0 }} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' strokeWidth={1} />
          <XAxis dataKey={categoryKey} tickLine={false} axisLine={{ stroke: 'var(--border)' }} tickMargin={8} />
          <YAxis tickLine={false} axisLine={false} width={48} tickMargin={4} tickFormatter={axisFormatter} />
          <ChartTooltip
            cursor={{ fill: 'var(--accent)', fillOpacity: 0.4 }}
            content={<ChartTooltipContent className={CHART_TOOLTIP_CLASS} labelClassName={CHART_TOOLTIP_LABEL_CLASS} formatter={valueFormatter ? (v) => valueFormatter(Number(v)) : undefined} />}
          />
          {series.map((s, i) => (
            <Bar
              key={s.key}
              dataKey={s.key}
              name={s.label}
              stackId={stacked ? 'stack' : undefined}
              fill={chartColorVar(seriesColor(s, i))}
              maxBarSize={28}
              radius={!stacked || i === series.length - 1 ? RADIUS_TOP : 0}
              isAnimationActive={false}
            />
          ))}
        </BarChart>
      </ChartContainer>
      <ChartDataTable data={data} categoryKey={categoryKey} series={series} valueFormatter={valueFormatter} />
    </ChartCard>
  );
}
BarChartCard.displayName = 'BarChartCard';
