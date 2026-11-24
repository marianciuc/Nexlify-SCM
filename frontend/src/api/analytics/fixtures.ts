import type { ScmAnalyticsKpi } from './types';

// TODO(api): legacy demo KPI snapshot.
export const INITIAL_KPIS: ScmAnalyticsKpi = {
    otifRate: 98.4,
    otifTarget: 95.0,
    averageLeadTimeDays: 2.3,
    leadTimeTargetDays: 3.0,
    serviceLevelSla: 99.2,
    totalThroughputTons: 1842.5,
    activeSuppliers: 48,
    warehouseUtilizationRate: 84.6,
    costSavingsTotal: 142500.0,
    currency: 'PLN',
    activeRoutesCount: 19,
    fleetEfficiencyScore: 94.8,
};
