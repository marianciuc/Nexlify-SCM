import { useQuery } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { INITIAL_KPIS } from './fixtures';
import type { ScmAnalyticsKpi } from './types';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function normalizeKpis(res: any): ScmAnalyticsKpi {
    return {
        otifRate: Number(res.otifRate ?? 0),
        otifTarget: Number(res.otifTarget ?? 95),
        averageLeadTimeDays: Number(res.averageLeadTimeDays ?? 0),
        leadTimeTargetDays: Number(res.leadTimeTargetDays ?? 3),
        serviceLevelSla: Number(res.serviceLevelSla ?? 0),
        totalThroughputTons: Number(res.totalThroughputTons ?? 0),
        activeSuppliers: Number(res.activeSuppliers ?? 0),
        warehouseUtilizationRate: Number(res.warehouseUtilizationRate ?? 0),
        costSavingsTotal: Number(res.costSavingsTotal ?? 0),
        currency: res.currency ?? 'PLN',
        activeRoutesCount: Number(res.activeRoutesCount ?? 0),
        fleetEfficiencyScore: Number(res.fleetEfficiencyScore ?? 0),
    };
}

export function useAnalyticsKpiQuery() {
    const tenant = useTenantId();
    return useQuery<ScmAnalyticsKpi>({
        queryKey: queryKeys.analytics.kpis(tenant),
        queryFn: async () =>
            fixturesEnabled() ? fixtureResponse(INITIAL_KPIS) : normalizeKpis(await http('/api/v1/analytics/kpi')),
        refetchInterval: 30 * 1000,
    });
}
