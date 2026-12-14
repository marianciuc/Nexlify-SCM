import { Link } from '@tanstack/react-router';
import { Banknote, Building2, PackageCheck, Route as RouteIcon, TrendingUp } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useDisputeStatsQuery } from '@/api/disputes';
import { useRiskReviewsQuery } from '@/api/finance';
import { isKybCaseOpen, useKybCasesQuery, useModerationStatsQuery } from '@/api/platform';
import {
  ANALYTICS_PERIODS,
  useGmvTrendQuery,
  useNewCompaniesSeriesQuery,
  usePlatformKpisQuery,
} from '@/api/platform/admin-ops-queries';
import { BarChartCard } from '@/components/charts/BarChartCard';
import { LineChartCard } from '@/components/charts/LineChartCard';
import { KpiCard } from '@/components/data/KpiCard';
import { Notice } from '@/components/feedback/Notice';
import { Button } from '@/components/ui/button';
import { useAuth } from '@/hooks/useAuthContext';
import { can, useAccessSubject } from '@/lib/access';
import { formatDelta, formatMoney, formatMonthName, formatMonthShort, formatNumber, formatPercent } from '@/lib/format';
import { DashboardPage } from '@/patterns';

import { QueueCard } from './QueueCard';

type Queue = 'kyb' | 'moderation' | 'disputes' | 'risk';

/** Queue cards of SCR-700 ([A:SCR-700.01…04]) and the route whose role list (vault 82) gates each one. */
const QUEUES: { id: Queue; to: string; route: string }[] = [
  { id: 'kyb', to: '/admin/verification', route: '/admin/verification' },
  { id: 'moderation', to: '/admin/catalog/moderation', route: '/admin/catalog/moderation' },
  { id: 'disputes', to: '/admin/disputes', route: '/admin/disputes' },
  { id: 'risk', to: '/admin/risk/reviews', route: '/admin/risk/reviews' },
];

/** Screens without a sidebar item (Figma sidebar has 6 entries) — linked from the Pulpit per role. */
const ADMIN_LINKS = [
  { id: 'companies', to: '/admin/companies' },
  { id: 'audit', to: '/admin/audit' },
  { id: 'roles', to: '/admin/roles' },
  { id: 'settings', to: '/admin/settings' },
] as const;

/** SCR-700 Pulpit platformy — `/admin`, roles ADM VER CAT MOD FIN (vault 82, PF-13); S1: only the role's cards. */
export function PlatformDashboardScreen() {
  const { t } = useTranslation();
  const { user } = useAuth();
  const subject = useAccessSubject();
  const canSee = (route: string) => can(subject, `route:${route}`);
  const visible = QUEUES.filter((q) => canSee(q.route));
  const limited = visible.length < QUEUES.length;

  const period = ANALYTICS_PERIODS[0];
  const kyb = useKybCasesQuery({ enabled: canSee('/admin/verification') });
  const moderation = useModerationStatsQuery({ enabled: canSee('/admin/catalog/moderation') });
  const disputeStats = useDisputeStatsQuery({ enabled: canSee('/admin/disputes') });
  const risk = useRiskReviewsQuery({ enabled: canSee('/admin/risk/reviews') });
  const kpis = usePlatformKpisQuery(period);
  const gmvTrend = useGmvTrendQuery();
  const newCompanies = useNewCompaniesSeriesQuery();

  const now = Date.now();
  const kybOpen = (kyb.data ?? []).filter(isKybCaseOpen);
  const kybOverdue = kybOpen.filter((c) => new Date(c.slaDueAt).getTime() < now).length;
  const riskPending = (risk.data ?? []).filter((r) => r.status === 'PENDING');
  const riskHeld = riskPending.reduce((sum, r) => sum + Number(r.amountGross), 0);

  const roleNames = subject.roles
    .filter((r) => ['ADM', 'VER', 'CAT', 'MOD', 'FIN'].includes(r))
    .map((r) => t(`admin.roles.roleNames.${r}`))
    .join(', ');
  const userName = [user?.firstName, user?.lastName].filter(Boolean).join(' ');

  const cards: Record<Queue, React.ReactNode> = {
    kyb: (
      <QueueCard
        title={t('admin.dashboard.queues.kyb')}
        count={kyb.data ? kybOpen.length : null}
        note={t('admin.dashboard.queues.kybNote', { count: kybOverdue })}
        to='/admin/verification'
        linkLabel={t('admin.dashboard.queues.kyb')}
        loading={kyb.isLoading}
        error={kyb.isError}
        errorText={t('admin.dashboard.queueError')}
      />
    ),
    moderation: (
      <QueueCard
        title={t('admin.dashboard.queues.moderation')}
        count={moderation.data?.inQueue ?? null}
        note={t('admin.dashboard.queues.moderationNote', { count: moderation.data?.provisionalOnSale ?? 0 })}
        to='/admin/catalog/moderation'
        linkLabel={t('admin.dashboard.queues.moderation')}
        loading={moderation.isLoading}
        error={moderation.isError}
        errorText={t('admin.dashboard.queueError')}
      />
    ),
    disputes: (
      <QueueCard
        title={t('admin.dashboard.queues.disputes')}
        count={disputeStats.data?.open ?? null}
        note={t('admin.dashboard.queues.disputesNote', { count: disputeStats.data?.overdue ?? 0 })}
        to='/admin/disputes'
        linkLabel={t('admin.dashboard.queues.disputes')}
        loading={disputeStats.isLoading}
        error={disputeStats.isError}
        errorText={t('admin.dashboard.queueError')}
      />
    ),
    risk: (
      <QueueCard
        title={t('admin.dashboard.queues.risk')}
        count={risk.data ? riskPending.length : null}
        note={t('admin.dashboard.queues.riskNote', { amount: formatMoney(riskHeld, { trimZeros: true }) })}
        to='/admin/risk/reviews'
        linkLabel={t('admin.dashboard.queues.risk')}
        loading={risk.isLoading}
        error={risk.isError}
        errorText={t('admin.dashboard.queueError')}
      />
    ),
  };

  const k = kpis.data;
  const kpiState = { loading: kpis.isLoading, error: kpis.isError, onRetry: () => void kpis.refetch() };
  const gmvValue = k?.gmv ? t('admin.dashboard.mln', { value: formatNumber(Number(k.gmv) / 1_000_000, { maximumFractionDigits: 2 }) }) : null;
  const axisK = (v: number) => (v === 0 ? '0' : `${formatNumber(v / 1000)} k`);
  const trendData = (gmvTrend.data ?? []).map((p) => ({ month: formatMonthShort(p.month), current: p.current, previous: p.previous }));
  const newData = (newCompanies.data ?? []).map((p) => ({ month: formatMonthShort(p.month), count: p.count }));
  const year = Number(period.slice(0, 4));
  const today = new Date();
  const monthToDate = `1–${String(today.getDate()).padStart(2, '0')}.${period.slice(5, 7)}`;
  const adminLinks = ADMIN_LINKS.filter((l) => canSee(l.to));

  return (
    <DashboardPage
      header={{
        title: t('admin.dashboard.title'),
        subtitle: roleNames
          ? t('admin.dashboard.subtitle', { name: userName, roles: roleNames })
          : t('admin.dashboard.subtitleNoRoles'),
      }}
      above={
        <>
          {limited ? (
            <Notice align='center' tone='info' title={t('admin.dashboard.limitedTitle')} description={t('admin.dashboard.limitedText')} />
          ) : null}
          {visible.length > 0 ? (
            <div className='grid min-w-0 grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4' aria-label={t('admin.dashboard.queuesLabel')} role='group'>
              {visible.map((q) => (
                <React.Fragment key={q.id}>{cards[q.id]}</React.Fragment>
              ))}
            </div>
          ) : null}
        </>
      }
      kpiLabel={t('admin.dashboard.kpi.label')}
      kpis={
        <>
          <KpiCard
            {...kpiState}
            label={t('admin.dashboard.kpi.gmv', { month: formatMonthName(period) })}
            icon={Banknote}
            value={gmvValue}
            delta={k?.gmvDeltaPct != null ? { value: formatDelta(k.gmvDeltaPct, { maximumFractionDigits: 0 }), direction: k.gmvDeltaPct >= 0 ? 'up' : 'down' } : undefined}
            comparison={monthToDate}
          />
          <KpiCard
            {...kpiState}
            label={t('admin.dashboard.kpi.savings')}
            icon={RouteIcon}
            value={k?.buyerSavings ? formatMoney(k.buyerSavings, { trimZeros: true }) : null}
            delta={k?.buyerSavings ? { value: '', direction: 'up', positive: true } : undefined}
            comparison={t('admin.dashboard.kpi.savingsNote')}
          />
          <KpiCard
            {...kpiState}
            label={t('admin.dashboard.kpi.otif')}
            icon={PackageCheck}
            value={k?.otif != null ? formatPercent(k.otif) : null}
            delta={
              k?.otifDeltaPp != null
                ? { value: `${k.otifDeltaPp >= 0 ? '+' : '−'}${formatNumber(Math.abs(k.otifDeltaPp), { maximumFractionDigits: 1 })} pp`, direction: k.otifDeltaPp >= 0 ? 'up' : 'down' }
                : undefined
            }
            comparison={k ? t('admin.dashboard.kpi.otifNote', { count: k.deliveries, formatted: formatNumber(k.deliveries) }) : null}
          />
          <KpiCard
            {...kpiState}
            label={t('admin.dashboard.kpi.companies')}
            icon={Building2}
            value={k ? formatNumber(k.activeCompanies) : null}
            delta={k ? { value: '', direction: 'up', positive: true } : undefined}
            comparison={k ? t('admin.dashboard.kpi.companiesNote', { count: k.newCompanies }) : null}
          />
        </>
      }
      charts={
        <>
          <LineChartCard
            title={t('admin.dashboard.charts.gmvTitle')}
            description={t('admin.dashboard.charts.gmvDescription', { month: formatMonthName(period), year })}
            data={trendData}
            categoryKey='month'
            series={[
              { key: 'current', label: String(year), color: 1 },
              { key: 'previous', label: String(year - 1), color: 2 },
            ]}
            axisFormatter={axisK}
            valueFormatter={(v) => formatMoney(v, { trimZeros: true })}
            loading={gmvTrend.isLoading}
            error={gmvTrend.isError}
            onRetry={() => void gmvTrend.refetch()}
            empty={gmvTrend.isSuccess && trendData.length === 0}
          />
          <BarChartCard
            title={t('admin.dashboard.charts.newTitle')}
            description={t('admin.dashboard.charts.newDescription')}
            data={newData}
            categoryKey='month'
            series={[{ key: 'count', label: t('admin.dashboard.charts.newSeries'), color: 1 }]}
            axisFormatter={axisK}
            loading={newCompanies.isLoading}
            error={newCompanies.isError}
            onRetry={() => void newCompanies.refetch()}
            empty={newCompanies.isSuccess && newData.length === 0}
          />
        </>
      }
    >
      <div className='flex flex-wrap items-center gap-2'>
        {canSee('/admin/analytics') ? (
          <Button asChild variant='outline'>
            <Link to='/admin/analytics'>
              <TrendingUp aria-hidden />
              {t('admin.dashboard.analytics')}
            </Link>
          </Button>
        ) : null}
        {adminLinks.map((l) => (
          <Button key={l.id} asChild variant='ghost'>
            <Link to={l.to}>{t(`admin.dashboard.links.${l.id}`)}</Link>
          </Button>
        ))}
      </div>
    </DashboardPage>
  );
}
