import { Bar, BarChart, CartesianGrid, XAxis, YAxis } from 'recharts';

import { ChartContainer, ChartTooltip, ChartTooltipContent } from '@/components/ui/chart';
import { formatNumber } from '@/lib/format';

import { buildChartConfig, chartColorVar, seriesColor, type ChartDatum, type ChartSeries } from './chart-types';
import { ChartCard, type ChartCardProps } from './ChartCard';
import { ChartDataTable } from './ChartDataTable';

export interface BarChartCardProps extends Omit<ChartCardProps, 'children' | 'legend'> {
  data: ChartDatum[];
  categoryKey: string;
  series: ChartSeries[];
  /** Figma Chart Type=Stacked — series stacked in one bar per category (top segment rounded). */
  stacked?: boolean;
  valueFormatter?: (value: number) => string;
  axisFormatter?: (value: number) => string;
}

const RADIUS_TOP: [number, number, number, number] = [4, 4, 0, 0];

/** Figma Chart Type=Bar / Stacked — 28 px bars, radius 4 on top, horizontal gridlines only. */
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
      <ChartContainer config={config} className='aspect-auto w-full' style={{ height }}>
        <BarChart data={data} margin={{ top: 8, right: 8, bottom: 0, left: 0 }} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey={categoryKey} tickLine={false} axisLine={false} tickMargin={8} />
          <YAxis tickLine={false} axisLine={false} width={44} tickFormatter={axisFormatter} />
          <ChartTooltip
            cursor={{ fill: 'var(--muted)' }}
            content={<ChartTooltipContent formatter={valueFormatter ? (v) => valueFormatter(Number(v)) : undefined} />}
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
