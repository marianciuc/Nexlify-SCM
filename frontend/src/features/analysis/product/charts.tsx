import { Area, Bar, BarChart, CartesianGrid, ComposedChart, Line, LineChart, ReferenceArea, ReferenceLine, XAxis, YAxis } from 'recharts';

import type { BacktestPointView, ForecastPointView, HistoryWeek } from '@/api/analytics/forecast-types';
import { buildChartConfig, CHART_PLOT_CLASS, CHART_TOOLTIP_CLASS, CHART_TOOLTIP_LABEL_CLASS, chartColorVar, type ChartDatum, type ChartSeries } from '@/components/charts/chart-types';
import { ChartDataTable } from '@/components/charts/ChartDataTable';
import { ChartContainer, ChartTooltip, ChartTooltipContent } from '@/components/ui/chart';
import { formatDayMonth, formatNumber } from '@/lib/format';

/** Square legend row: swatch, label (the cards' own legend lives in `ChartCard`, these plots sit inside a block). */
export function Legend({ items }: { items: { label: string; color: 1 | 2 | 3 | 4 | 5; dashed?: boolean; band?: boolean }[] }) {
  return (
    <ul className='flex flex-wrap items-center gap-x-4 gap-y-1'>
      {items.map((item) => (
        <li key={item.label} className='type-caption flex items-center gap-1.5 text-foreground'>
          <span aria-hidden className='size-3 shrink-0 rounded-[1px]' style={{ background: chartColorVar(item.color), opacity: item.band ? 0.25 : 1, outline: item.dashed ? `1px dashed ${chartColorVar(item.color)}` : undefined }} />
          {item.label}
        </li>
      ))}
    </ul>
  );
}

const axisNumber = (v: number) => formatNumber(v, { maximumFractionDigits: 1 });
const margin = { top: 8, right: 8, bottom: 0, left: 0 };

/** Weekly sales by channel, stacked (direct, market). */
export function WeeklyBars({ weeks, series, height = 200, label }: { weeks: HistoryWeek[]; series: [ChartSeries, ChartSeries]; height?: number; label: string }) {
  const data: ChartDatum[] = weeks.map((w) => ({ week: formatDayMonth(w.week), direct: w.direct, market: w.market }));
  return (
    <>
      <ChartContainer config={buildChartConfig(series)} className={CHART_PLOT_CLASS} style={{ height }} aria-label={label}>
        <BarChart data={data} margin={margin} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey='week' tickLine={false} axisLine={{ stroke: 'var(--border)' }} tickMargin={8} minTickGap={24} />
          <YAxis tickLine={false} axisLine={false} width={44} tickMargin={4} tickFormatter={axisNumber} />
          <ChartTooltip cursor={{ fill: 'var(--accent)', fillOpacity: 0.4 }} content={<ChartTooltipContent className={CHART_TOOLTIP_CLASS} labelClassName={CHART_TOOLTIP_LABEL_CLASS} />} />
          {series.map((s, i) => (
            <Bar key={s.key} dataKey={s.key} name={s.label} stackId='sales' fill={chartColorVar((i + 1) as 1 | 2)} maxBarSize={14} isAnimationActive={false} />
          ))}
        </BarChart>
      </ChartContainer>
      <ChartDataTable data={data} categoryKey='week' series={series} caption={label} />
    </>
  );
}

export interface ForecastChartLabels {
  actual: string;
  backtest: string;
  forecast: string;
  band: string;
  window: string;
  aria: string;
}

/** History vs sales, the backtest window (what the method would have said), the 12-week forecast with the 80 % band. */
export function ForecastChart({ history, backtest, forecast, labels, height = 260 }: { history: HistoryWeek[]; backtest: BacktestPointView[]; forecast: ForecastPointView[]; labels: ForecastChartLabels; height?: number }) {
  const shown = history.slice(-52);
  const backtestByWeek = new Map(backtest.map((b) => [b.week, b.forecast]));
  const rows = [
    ...shown.map((w) => ({ week: w.week, actual: w.direct + w.market, backtest: backtestByWeek.get(w.week) ?? null, forecast: null as number | null, band: null as [number, number] | null })),
    ...forecast.map((f) => ({ week: f.week, actual: null as number | null, backtest: null as number | null, forecast: f.value, band: [f.lo80, f.hi80] as [number, number] })),
  ];
  const first = backtest[0]?.week;
  const last = backtest[backtest.length - 1]?.week;
  const config = buildChartConfig([
    { key: 'actual', label: labels.actual },
    { key: 'backtest', label: labels.backtest },
    { key: 'forecast', label: labels.forecast },
  ]);
  const table: ChartDatum[] = rows.map((r) => ({ week: formatDayMonth(r.week), actual: r.actual, backtest: r.backtest, forecast: r.forecast, low: r.band?.[0] ?? null, high: r.band?.[1] ?? null }));
  const nowWeek = forecast[0]?.week;
  return (
    <>
      <ChartContainer config={config} className={CHART_PLOT_CLASS} style={{ height }} aria-label={labels.aria}>
        <ComposedChart data={rows} margin={margin} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey='week' tickLine={false} axisLine={{ stroke: 'var(--border)' }} tickMargin={8} minTickGap={28} tickFormatter={(v: string) => formatDayMonth(v)} />
          <YAxis tickLine={false} axisLine={false} width={44} tickMargin={4} tickFormatter={axisNumber} />
          {first && last ? <ReferenceArea x1={first} x2={last} fill='var(--chart-4)' fillOpacity={0.08} stroke='none' ifOverflow='extendDomain' label={{ value: labels.window, position: 'insideTopLeft', fontSize: 11, fill: 'var(--muted-foreground)' }} /> : null}
          {nowWeek ? <ReferenceLine x={nowWeek} stroke='var(--border)' strokeDasharray='3 3' /> : null}
          <ChartTooltip cursor={{ stroke: 'var(--border)' }} content={<ChartTooltipContent className={CHART_TOOLTIP_CLASS} labelClassName={CHART_TOOLTIP_LABEL_CLASS} labelFormatter={(v) => formatDayMonth(String(v))} formatter={(v, name) => (Array.isArray(v) ? `${axisNumber(Number(v[0]))} – ${axisNumber(Number(v[1]))}` : `${name}: ${axisNumber(Number(v))}`)} />} />
          <Area dataKey='band' name={labels.band} type='linear' stroke='none' fill={chartColorVar(2)} fillOpacity={0.2} connectNulls={false} isAnimationActive={false} activeDot={false} />
          <Line dataKey='actual' name={labels.actual} type='linear' stroke={chartColorVar(1)} strokeWidth={2} dot={false} connectNulls={false} isAnimationActive={false} />
          <Line dataKey='backtest' name={labels.backtest} type='linear' stroke={chartColorVar(4)} strokeWidth={2} strokeDasharray='4 3' dot={false} connectNulls={false} isAnimationActive={false} />
          <Line dataKey='forecast' name={labels.forecast} type='linear' stroke={chartColorVar(2)} strokeWidth={2} dot={false} connectNulls={false} isAnimationActive={false} />
        </ComposedChart>
      </ChartContainer>
      <ChartDataTable data={table} categoryKey='week' series={[{ key: 'actual', label: labels.actual }, { key: 'backtest', label: labels.backtest }, { key: 'forecast', label: labels.forecast }, { key: 'low', label: `${labels.band} −` }, { key: 'high', label: `${labels.band} +` }]} caption={labels.aria} />
    </>
  );
}

/** Twelve monthly indices as bars, with the neutral level 1 marked. */
export function IndexBars({ indices, months, label, height = 200 }: { indices: (number | null)[]; months: string[]; label: string; height?: number }) {
  const series: ChartSeries[] = [{ key: 'index', label, color: 1 }];
  const data: ChartDatum[] = months.map((m, i) => ({ month: m, index: indices[i] ?? null }));
  return (
    <>
      <ChartContainer config={buildChartConfig(series)} className={CHART_PLOT_CLASS} style={{ height }} aria-label={label}>
        <BarChart data={data} margin={margin} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey='month' tickLine={false} axisLine={{ stroke: 'var(--border)' }} tickMargin={8} />
          <YAxis tickLine={false} axisLine={false} width={44} tickMargin={4} domain={[0, 'auto']} tickFormatter={(v: number) => formatNumber(v, { maximumFractionDigits: 1 })} />
          <ReferenceLine y={1} stroke='var(--muted-foreground)' strokeDasharray='3 3' />
          <ChartTooltip cursor={{ fill: 'var(--accent)', fillOpacity: 0.4 }} content={<ChartTooltipContent className={CHART_TOOLTIP_CLASS} labelClassName={CHART_TOOLTIP_LABEL_CLASS} formatter={(v) => formatNumber(Number(v), { maximumFractionDigits: 2 })} />} />
          <Bar dataKey='index' name={label} fill={chartColorVar(1)} maxBarSize={28} radius={[1, 1, 0, 0]} isAnimationActive={false} />
        </BarChart>
      </ChartContainer>
      <ChartDataTable data={data} categoryKey='month' series={series} caption={label} valueFormatter={(v) => formatNumber(v, { maximumFractionDigits: 2 })} />
    </>
  );
}

/** Monthly demand of every year on one axis (the year overlay of the seasonality). */
export function YearLines({ years, months, label, height = 200 }: { years: { year: number; months: (number | null)[] }[]; months: string[]; label: string; height?: number }) {
  const series: ChartSeries[] = years.map((y, i) => ({ key: `y${y.year}`, label: String(y.year), color: ((i % 5) + 1) as 1 | 2 | 3 | 4 | 5 }));
  const data: ChartDatum[] = months.map((m, i) => Object.fromEntries([['month', m], ...years.map((y) => [`y${y.year}`, y.months[i] ?? null])]));
  return (
    <>
      <ChartContainer config={buildChartConfig(series)} className={CHART_PLOT_CLASS} style={{ height }} aria-label={label}>
        <LineChart data={data} margin={margin} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey='month' tickLine={false} axisLine={{ stroke: 'var(--border)' }} tickMargin={8} />
          <YAxis tickLine={false} axisLine={false} width={44} tickMargin={4} tickFormatter={axisNumber} />
          <ChartTooltip cursor={{ stroke: 'var(--border)' }} content={<ChartTooltipContent className={CHART_TOOLTIP_CLASS} labelClassName={CHART_TOOLTIP_LABEL_CLASS} />} />
          {series.map((s) => (
            <Line key={s.key} dataKey={s.key} name={s.label} type='linear' stroke={chartColorVar(s.color ?? 1)} strokeWidth={2} dot={false} connectNulls={false} isAnimationActive={false} />
          ))}
        </LineChart>
      </ChartContainer>
      <ChartDataTable data={data} categoryKey='month' series={series} caption={label} />
    </>
  );
}

/** Unit price per receipt over time. */
export function PriceLine({ points, label, valueFormatter, height = 200 }: { points: { date: string; price: number }[]; label: string; valueFormatter: (v: number) => string; height?: number }) {
  const series: ChartSeries[] = [{ key: 'price', label, color: 1 }];
  const data: ChartDatum[] = points.map((p) => ({ date: formatDayMonth(p.date), price: p.price }));
  return (
    <>
      <ChartContainer config={buildChartConfig(series)} className={CHART_PLOT_CLASS} style={{ height }} aria-label={label}>
        <LineChart data={data} margin={margin} accessibilityLayer>
          <CartesianGrid vertical={false} stroke='var(--border)' />
          <XAxis dataKey='date' tickLine={false} axisLine={{ stroke: 'var(--border)' }} tickMargin={8} />
          <YAxis tickLine={false} axisLine={false} width={52} tickMargin={4} domain={['auto', 'auto']} tickFormatter={(v: number) => formatNumber(v, { minimumFractionDigits: 2, maximumFractionDigits: 2 })} />
          <ChartTooltip cursor={{ stroke: 'var(--border)' }} content={<ChartTooltipContent className={CHART_TOOLTIP_CLASS} labelClassName={CHART_TOOLTIP_LABEL_CLASS} formatter={(v) => valueFormatter(Number(v))} />} />
          <Line dataKey='price' name={label} type='linear' stroke={chartColorVar(1)} strokeWidth={2} dot={{ r: 3 }} connectNulls={false} isAnimationActive={false} />
        </LineChart>
      </ChartContainer>
      <ChartDataTable data={data} categoryKey='date' series={series} caption={label} valueFormatter={valueFormatter} />
    </>
  );
}
