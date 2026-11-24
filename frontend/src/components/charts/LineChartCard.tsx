import { CartesianGrid, Line, LineChart, XAxis, YAxis } from 'recharts';

import { ChartContainer, ChartTooltip, ChartTooltipContent } from '@/components/ui/chart';
import { formatNumber } from '@/lib/format';

import { buildChartConfig, chartColorVar, seriesColor, type ChartDatum, type ChartSeries } from './chart-types';
import { ChartCard, type ChartCardProps } from './ChartCard';
import { ChartDataTable } from './ChartDataTable';

export interface LineChartCardProps extends Omit<ChartCardProps, 'children' | 'legend'> {
  data: ChartDatum[];
  /** Key of the x-axis category (e.g. month label "lis"). */
  categoryKey: string;
  series: ChartSeries[];
  /** Tooltip + screen-reader table values (e.g. formatMoney). */
  valueFormatter?: (value: number) => string;
  /** Y-axis ticks (e.g. compact "100 k"). */
  axisFormatter?: (value: number) => string;
}

/** Figma Chart Type=Line — trend over time, one line per series; `null` values leave gaps. */
export function LineChartCard({
  data,
  categoryKey,
  series,
  valueFormatter,
  axisFormatter = (v) => formatNumber(v),
  height = 200,
  ...card
}: LineChartCardProps) {
  const config = buildChartConfig(series);
  return (
    <ChartCard
      {...card}
      height={height}
      legend={series.map((s, i) => ({ label: s.label, color: seriesColor(s, i) }))}
    >
      <ChartContainer config={config} className='aspect-auto w-full' style={{ height }}>
        <LineChart data={data} margin={{ top: 8, right: 8, bottom: 0, left: 0 }} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey={categoryKey} tickLine={false} axisLine={false} tickMargin={8} />
          <YAxis tickLine={false} axisLine={false} width={44} tickFormatter={axisFormatter} />
          <ChartTooltip
            cursor={{ stroke: 'var(--border)' }}
            content={<ChartTooltipContent formatter={valueFormatter ? (v) => valueFormatter(Number(v)) : undefined} />}
          />
          {series.map((s, i) => (
            <Line
              key={s.key}
              dataKey={s.key}
              name={s.label}
              type='linear'
              stroke={chartColorVar(seriesColor(s, i))}
              strokeWidth={2}
              dot={false}
              activeDot={{ r: 4 }}
              connectNulls={false}
              isAnimationActive={false}
            />
          ))}
        </LineChart>
      </ChartContainer>
      <ChartDataTable data={data} categoryKey={categoryKey} series={series} valueFormatter={valueFormatter} />
    </ChartCard>
  );
}
LineChartCard.displayName = 'LineChartCard';
